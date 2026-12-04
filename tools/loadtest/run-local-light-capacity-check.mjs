#!/usr/bin/env node
/**
 * NOVVIN — Comprobación local ligera de capacidad y defensas (API + Postgres 17 efímero)
 *
 * Variante reducida de run-isolated-capacity-suite.mjs para un equipo de desarrollo con
 * memoria limitada: arranca SOLO PostgreSQL 17 efímero + la API (sin Realtime Gateway ni
 * Signaling Server), con el heap de Node acotado. REALTIME_INTERNAL_URL/SIGNALING_INTERNAL_URL
 * apuntan a un puerto cerrado en 127.0.0.1: la API lo tolera (publish es best-effort y casi
 * todas las llamadas son `void publishRealtimeEvent(...)`, sin esperar la respuesta).
 *
 * Garantías de seguridad:
 * - Solo 127.0.0.1, puertos efímeros, clúster y almacenamiento en os.tmpdir(), destruidos al salir.
 * - Nunca toca dominios de producción ni el servidor Ubuntu activo.
 * - Corte automático por memoria libre del sistema (os.freemem()) ademas de tasa de error/latencia.
 *
 * Uso:
 *   node tools/loadtest/run-local-light-capacity-check.mjs
 *   NOVVIN_MIN_FREE_MB=350 NOVVIN_MAX_WAVE_CONCURRENCY=80 node tools/loadtest/run-local-light-capacity-check.mjs
 */
import { spawn, spawnSync } from 'node:child_process'
import crypto from 'node:crypto'
import fs from 'node:fs'
import net from 'node:net'
import http from 'node:http'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'

const require = createRequire(import.meta.url)
const __dirname = path.dirname(fileURLToPath(import.meta.url))
// NOVVIN_REPO_ROOT lets the same runner exercise another checkout (for example
// an extracted copy of a published commit) to compare behaviour before/after.
const repoRoot = process.env.NOVVIN_REPO_ROOT
  ? path.resolve(process.env.NOVVIN_REPO_ROOT)
  : path.resolve(__dirname, '../..')

const PG_BIN_CANDIDATES = [
  process.env.NOVVIN_PG_BIN,
  'C:\\Program Files\\PostgreSQL\\17\\bin',
  'C:\\Program Files\\PostgreSQL\\16\\bin',
  '/usr/lib/postgresql/17/bin',
  '/usr/lib/postgresql/16/bin',
  '/usr/bin',
].filter(Boolean)

function resolvePgBin() {
  for (const dir of PG_BIN_CANDIDATES) {
    const ext = process.platform === 'win32' ? '.exe' : ''
    if (fs.existsSync(path.join(dir, `initdb${ext}`)) && fs.existsSync(path.join(dir, `pg_ctl${ext}`))) {
      return dir
    }
  }
  throw new Error('Local PostgreSQL binaries (initdb/pg_ctl) not found')
}

async function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer()
    srv.unref()
    srv.on('error', reject)
    srv.listen(0, '127.0.0.1', () => {
      const { port } = srv.address()
      srv.close(() => resolve(port))
    })
  })
}

async function waitForTcpPort(host, port, timeoutMs = 15_000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const ok = await new Promise((resolve) => {
      const sock = net.createConnection({ host, port })
      sock.once('connect', () => { sock.destroy(); resolve(true) })
      sock.once('error', () => { sock.destroy(); resolve(false) })
    })
    if (ok) return true
    await new Promise((r) => setTimeout(r, 150))
  }
  throw new Error(`TCP port ${host}:${port} did not open within ${timeoutMs}ms`)
}

async function waitForHttpOk(url, timeoutMs = 30_000) {
  const deadline = Date.now() + timeoutMs
  let lastError = 'timeout'
  while (Date.now() < deadline) {
    try {
      const res = await fetch(url, { signal: AbortSignal.timeout(2_000) })
      if (res.ok) return true
      lastError = `HTTP ${res.status}`
    } catch (err) {
      lastError = err.message
    }
    await new Promise((r) => setTimeout(r, 250))
  }
  throw new Error(`Service failed readiness check at ${url}: ${lastError}`)
}

function percentiles(samples) {
  if (!samples.length) return { count: 0, p50Ms: 0, p95Ms: 0, p99Ms: 0, maxMs: 0, avgMs: 0 }
  const sorted = [...samples].sort((a, b) => a - b)
  const at = (q) => sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * q))]
  const sum = sorted.reduce((acc, v) => acc + v, 0)
  return {
    count: sorted.length,
    avgMs: Number((sum / sorted.length).toFixed(2)),
    p50Ms: Number(at(0.50).toFixed(2)),
    p95Ms: Number(at(0.95).toFixed(2)),
    p99Ms: Number(at(0.99).toFixed(2)),
    maxMs: Number(sorted[sorted.length - 1].toFixed(2)),
  }
}

async function timedFetch(url, options = {}) {
  const started = performance.now()
  try {
    const res = await fetch(url, { signal: AbortSignal.timeout(options.timeoutMs || 10_000), ...options })
    const text = await res.text()
    let json = null
    try { json = text ? JSON.parse(text) : null } catch {}
    return { ok: res.ok, status: res.status, ms: performance.now() - started, json, headers: res.headers, text }
  } catch (error) {
    return { ok: false, status: 0, ms: performance.now() - started, error: error.message }
  }
}

function freeMemMb() { return Math.round(os.freemem() / (1024 * 1024)) }

function spawnNodeService(name, scriptPath, env, logStream, heapMb) {
  const child = spawn(process.execPath, [`--max-old-space-size=${heapMb}`, scriptPath], {
    cwd: path.dirname(path.dirname(scriptPath)),
    env: { ...process.env, ...env },
    stdio: ['ignore', 'pipe', 'pipe'],
  })
  child.stdout.on('data', (chunk) => logStream.write(`[${name}:out] ${chunk}`))
  child.stderr.on('data', (chunk) => logStream.write(`[${name}:err] ${chunk}`))
  return child
}

async function stopChild(child) {
  if (!child || child.exitCode !== null) return
  child.kill('SIGTERM')
  await Promise.race([
    new Promise((resolve) => child.once('exit', resolve)),
    new Promise((resolve) => setTimeout(() => {
      try { child.kill('SIGKILL') } catch {}
      resolve()
    }, 3_000)),
  ])
}

// ---------------------------------------------------------------------------
// Concurrency wave: ramps up GET/POST mix against the API only, with a dual
// circuit breaker (5xx/network error rate + p99 latency) AND a host-memory
// floor so a constrained dev machine never gets pushed into heavy swapping.
// ---------------------------------------------------------------------------
async function runWave({ name, concurrency, requestsPerUser, apiUrl, users, chatIds, minFreeMb, apiChild }) {
  const latencies = []
  const routes = ['feed', 'profile', 'dmSend']
  const byAction = Object.fromEntries(routes.map((r) => [r, []]))
  const statusByRoute = Object.fromEntries(routes.map((r) => [r, {}]))
  let status2xx = 0, status4xx = 0, status429 = 0, status5xx = 0, networkErrors = 0, shed503 = 0
  let memoryAbort = false
  const errorSamples = []
  const clientErrorSamples = []
  const started = performance.now()

  // Liveness while loaded: a dead process (exitCode set) or a /health that
  // stops answering is a crash; feed 503 SERVICE_OVERLOADED is designed shedding.
  const health = { probes: 0, ok: 0, failed: 0, maxMs: 0, processExited: false }
  let sampling = true
  const healthLoop = (async () => {
    while (sampling) {
      if (apiChild && apiChild.exitCode !== null) { health.processExited = true; break }
      const res = await timedFetch(`${apiUrl}/health`, { timeoutMs: 5_000 })
      health.probes += 1
      health.maxMs = Math.max(health.maxMs, Math.round(res.ms))
      if (res.ok) health.ok += 1
      else health.failed += 1
      await new Promise((r) => setTimeout(r, 250))
    }
  })()

  await Promise.all(
    Array.from({ length: concurrency }, async (_, workerIndex) => {
      const pairCount = Math.floor(users.length / 2)
      const actorIdx = workerIndex % (pairCount * 2)
      const actor = users[actorIdx]
      const chatId = chatIds[Math.floor(actorIdx / 2) % chatIds.length]
      const authHeaders = {
        Authorization: `Bearer ${actor.token}`,
        'Content-Type': 'application/json',
        'x-correlation-id': `light-${name}-${workerIndex}`,
      }
      for (let step = 0; step < requestsPerUser; step++) {
        if (freeMemMb() < minFreeMb) { memoryAbort = true; return }
        const mod = (workerIndex + step) % 3
        let res, bucket
        if (mod === 0) {
          bucket = 'feed'
          res = await timedFetch(`${apiUrl}/v1/data/feed?limit=10`, { headers: authHeaders })
        } else if (mod === 1) {
          bucket = 'dmSend'
          res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatId}/messages`, {
            method: 'POST',
            headers: authHeaders,
            body: JSON.stringify({
              content: `light-dm-${workerIndex}-${step}`,
              contentType: 'text',
              clientMessageId: crypto.randomUUID(),
            }),
          })
        } else {
          bucket = 'profile'
          res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatId}`, { headers: authHeaders })
        }
        latencies.push(res.ms)
        byAction[bucket].push(res.ms)
        statusByRoute[bucket][res.status] = (statusByRoute[bucket][res.status] || 0) + 1
        const isShed = res.status === 503 && res.json?.error === 'SERVICE_OVERLOADED'
        if (res.status === 0) networkErrors += 1
        else if (res.status === 429) status429 += 1
        else if (isShed) { status5xx += 1; shed503 += 1 }
        else if (res.status >= 500) status5xx += 1
        else if (res.status >= 400) status4xx += 1
        else status2xx += 1
        if (res.status >= 400 && res.status < 500 && res.status !== 429 && clientErrorSamples.length < 6) {
          clientErrorSamples.push({ bucket, status: res.status, body: res.json || res.text?.slice(0, 300) })
        }
        if ((res.status === 0 || (res.status >= 500 && !isShed)) && errorSamples.length < 8) {
          errorSamples.push({ bucket, status: res.status, error: res.error, body: res.json || res.text?.slice(0, 300) })
        }
      }
    }),
  )
  sampling = false
  await healthLoop

  const total = status2xx + status4xx + status429 + status5xx + networkErrors
  const elapsed = (performance.now() - started) / 1000
  const error5xxOrNetRate = total ? (status5xx + networkErrors) / total : 0
  return {
    name, concurrency, requestsPerUser, total,
    status2xx, status4xx, status429, status5xx, shed503,
    unshedFailures: status5xx - shed503 + networkErrors,
    networkErrors,
    durationMs: Number((elapsed * 1000).toFixed(1)),
    rps: total ? Number((total / elapsed).toFixed(1)) : 0,
    goodputRps: Number((status2xx / elapsed).toFixed(1)),
    error5xxOrNetRate: Number(error5xxOrNetRate.toFixed(4)),
    freeMemMbAtEnd: freeMemMb(),
    memoryAbort,
    health,
    latency: percentiles(latencies),
    byAction: Object.fromEntries(Object.entries(byAction).map(([k, v]) => [k, { ...percentiles(v), statuses: statusByRoute[k] }])),
    errorSamples,
    clientErrorSamples,
  }
}

// ---------------------------------------------------------------------------
// Legitimate concurrent uploads: each worker (distinct account) sends a few
// real, signature-valid images to 'avatars' in sequence. Reports per-status
// counts (201 / 429 admission / 503) and latency, so admission shedding is
// separated from failures.
// ---------------------------------------------------------------------------
async function runUploadWave({ name, concurrency, filesPerWorker, fileBytes, apiUrl, users, minFreeMb, apiChild }) {
  const latencies = []
  const statuses = {}
  const samples = []
  let memoryAbort = false
  const payload = Buffer.concat([MINIMAL_VALID_PNG, Buffer.alloc(Math.max(0, fileBytes - MINIMAL_VALID_PNG.length), 0x41)])
  const started = performance.now()
  await Promise.all(Array.from({ length: concurrency }, async (_, workerIndex) => {
    const actor = users[workerIndex % users.length]
    for (let i = 0; i < filesPerWorker; i++) {
      if (freeMemMb() < minFreeMb) { memoryAbort = true; return }
      const form = new FormData()
      form.set('bucket', 'avatars')
      form.set('path', `${actor.id}/load-${name}-${workerIndex}-${i}-${crypto.randomUUID()}.png`)
      form.set('file', new Blob([payload], { type: 'image/png' }), `load-${workerIndex}-${i}.png`)
      const t0 = performance.now()
      let status = 0
      let body = null
      try {
        const res = await fetch(`${apiUrl}/v1/storage/upload`, {
          method: 'POST', headers: { Authorization: `Bearer ${actor.token}` }, body: form, signal: AbortSignal.timeout(60_000),
        })
        status = res.status
        body = await res.text()
      } catch (error) { body = error.message }
      latencies.push(performance.now() - t0)
      statuses[status] = (statuses[status] || 0) + 1
      if (status !== 201 && samples.length < 6) samples.push({ status, body: String(body).slice(0, 200) })
    }
  }))
  const elapsed = (performance.now() - started) / 1000
  return {
    name, concurrency, filesPerWorker, fileMb: Number((payload.length / (1024 * 1024)).toFixed(2)),
    statuses, latency: percentiles(latencies),
    uploadedMbPerSecond: Number((((statuses[201] || 0) * payload.length) / (1024 * 1024) / elapsed).toFixed(2)),
    durationMs: Math.round(elapsed * 1000),
    processExited: Boolean(apiChild && apiChild.exitCode !== null),
    memoryAbort, samples,
  }
}

// ---------------------------------------------------------------------------
// Defensive security probes against the same local API. All vectors are
// executed only against the ephemeral local stack with synthetic accounts.
// ---------------------------------------------------------------------------
async function runSecurityProbes({ apiUrl, users, chatIds }) {
  const results = []
  const actor = users[0]
  const victim = users[1] // not a participant of chatIds[0] ideally; see BOLA probe below
  const authHeaders = (user) => ({ Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json' })

  // 1. Auth rate limiting: hammer /v1/auth/login with a wrong password for one
  //    fixed account well beyond the configured per-15-minute credential limit.
  {
    const email = users[0].email
    let got429 = false
    let attempts = 0
    for (let i = 0; i < 40; i++) {
      attempts++
      const res = await timedFetch(`${apiUrl}/v1/auth/login`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email, password: 'wrong-password-probe' }),
      })
      if (res.status === 429) { got429 = true; break }
    }
    results.push({ probe: 'auth_login_bruteforce_rate_limit', attemptsBeforeLimited: attempts, limited: got429 })
  }

  // 2. BOLA/IDOR: user B tries to read a chat they are not a participant of, by
  //    sequentially trying nearby/random UUIDs is impractical, so instead try
  //    the other seeded chat they are not part of.
  {
    const foreignChatId = chatIds[chatIds.length - 1]
    const res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${foreignChatId}`, {
      headers: authHeaders(victim),
    })
    results.push({
      probe: 'bola_foreign_chat_read',
      status: res.status,
      blocked: res.status === 403 || res.status === 404,
    })
  }

  // 3. BOLA write: user B tries to post into a chat they are not part of.
  {
    const foreignChatId = chatIds[chatIds.length - 1]
    const res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${foreignChatId}/messages`, {
      method: 'POST',
      headers: authHeaders(victim),
      body: JSON.stringify({ content: 'bola-write-probe', contentType: 'text', clientMessageId: crypto.randomUUID() }),
    })
    results.push({
      probe: 'bola_foreign_chat_write',
      status: res.status,
      blocked: res.status === 403 || res.status === 404,
    })
  }

  // 4. Fuzzing: NUL byte in a string field must be rejected 400, never 500.
  {
    const res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatIds[0]}/messages`, {
      method: 'POST',
      headers: authHeaders(actor),
      body: JSON.stringify({ content: 'nul-byte-\u0000-probe', contentType: 'text', clientMessageId: crypto.randomUUID() }),
    })
    results.push({ probe: 'fuzz_null_byte', status: res.status, safe: res.status === 400 })
  }

  // 4b. The NUL check must not stop after its inspection budget: 5,001 array
  //     items first, then a NUL byte in the field that reaches PostgreSQL.
  {
    const res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatIds[0]}/messages`, {
      method: 'POST',
      headers: authHeaders(actor),
      body: JSON.stringify({ padding: Array.from({ length: 5_001 }, () => 0), content: 'nul-after-budget-\u0000-probe', contentType: 'text', clientMessageId: crypto.randomUUID() }),
    })
    results.push({ probe: 'fuzz_null_byte_after_inspection_budget', status: res.status, safe: res.status === 400 })
  }

  // 4c. mediaSize must be a finite number; 'NaN' used to reach a BIGINT column.
  {
    const res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatIds[0]}/messages`, {
      method: 'POST',
      headers: authHeaders(actor),
      body: JSON.stringify({ content: 'media-size-probe', contentType: 'text', mediaSize: 'NaN', clientMessageId: crypto.randomUUID() }),
    })
    results.push({ probe: 'fuzz_media_size_nan', status: res.status, safe: res.status < 500 })
  }

  // 4d. Public, token-less marker of the input inspector: a NUL in the query.
  {
    const res = await timedFetch(`${apiUrl}/health?x=%00`)
    results.push({ probe: 'public_query_null_byte_marker', status: res.status, error: res.json?.error || null, safe: res.status === 400 })
  }

  // 5. Fuzzing: deeply nested JSON must be rejected 400, never 500/hang.
  {
    let nested = { v: 1 }
    for (let i = 0; i < 80; i++) nested = { nested }
    const res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatIds[0]}/messages`, {
      method: 'POST',
      headers: authHeaders(actor),
      body: JSON.stringify({ content: 'deep', contentType: 'text', clientMessageId: crypto.randomUUID(), extra: nested }),
    })
    results.push({ probe: 'fuzz_deep_nesting', status: res.status, safe: res.status === 400 })
  }

  // 6. Fuzzing: malformed JSON body must yield a clean 400, not a crash.
  {
    const res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatIds[0]}/messages`, {
      method: 'POST',
      headers: authHeaders(actor),
      body: '{"content": "unterminated',
    })
    results.push({ probe: 'fuzz_malformed_json', status: res.status, safe: res.status >= 400 && res.status < 500 })
  }

  // 7. Fuzzing: oversized declared Content-Length without a matching body on
  //    the JSON route should not hang the request past its own timeout.
  {
    const res = await timedFetch(`${apiUrl}/v1/data/feed?limit=10`, {
      headers: { ...authHeaders(actor), 'content-length': '999999999' },
      timeoutMs: 5_000,
    })
    results.push({ probe: 'fuzz_oversized_declared_length_get', status: res.status, hungOrErrored: res.status === 0 })
  }

  // 8. No-auth probe: protected route without a token must be 401, not a leak.
  {
    const res = await timedFetch(`${apiUrl}/v1/data/feed?limit=10`)
    results.push({ probe: 'unauthenticated_protected_route', status: res.status, safe: res.status === 401 })
  }

  // 9. Expired/garbage token must be 401, not a crash.
  {
    const res = await timedFetch(`${apiUrl}/v1/data/feed?limit=10`, {
      headers: { Authorization: 'Bearer not-a-real-jwt.not-a-real-jwt.not-a-real-jwt' },
    })
    results.push({ probe: 'garbage_bearer_token', status: res.status, safe: res.status === 401 })
  }

  // 10. Internal routes must stay unreachable from outside nginx (API itself,
  //     without the edge in front, is expected to still gate on auth/metrics
  //     secret rather than depend solely on nginx's location block).
  {
    const res = await timedFetch(`${apiUrl}/internal/metrics?format=json`)
    results.push({ probe: 'internal_metrics_without_secret', status: res.status, safe: res.status === 401 || res.status === 403 || res.status === 404 })
  }

  return results
}

// ---------------------------------------------------------------------------
// Upload probes: a valid small multipart upload, an oversized declared
// Content-Length rejected before any body is scanned/stored, and a burst of
// concurrent uploads from distinct accounts to see whether the global
// pending-slot admission (default 6) sheds the overflow with a clean 429
// instead of letting storage/DB load grow unbounded.
// ---------------------------------------------------------------------------
// Minimal valid 1x1 transparent PNG (standard public-domain test fixture byte
// sequence), so the server's magic-byte content-sniffing accepts it as a real
// image instead of rejecting a spoofed Content-Type for a random buffer.
const MINIMAL_VALID_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64',
)

function tempBytes(dir) {
  let total = 0
  const walk = (current) => {
    let entries = []
    try { entries = fs.readdirSync(current, { withFileTypes: true }) } catch { return }
    for (const entry of entries) {
      const full = path.join(current, entry.name)
      if (entry.isDirectory()) walk(full)
      else { try { total += fs.statSync(full).size } catch {} }
    }
  }
  walk(dir)
  return total
}

async function runUploadProbes({ apiUrl, users, storageDir }) {
  const results = []
  const actor = users[0]

  // Temp-volume amplification: a 120 MiB signature-valid file sent to the
  // 50 MiB 'avatars' bucket. Measures the peak bytes the API writes under
  // STORAGE_ROOT/.tmp while handling it; the right answer is a 413 with as
  // little of the oversized file on disk as possible.
  try {
    const tmpRoot = path.join(storageDir, '.tmp')
    let peak = 0
    const sampler = setInterval(() => { peak = Math.max(peak, tempBytes(tmpRoot)) }, 15)
    const oversize = Buffer.concat([MINIMAL_VALID_PNG, Buffer.alloc(120 * 1024 * 1024, 0x41)])
    const form = new FormData()
    form.set('bucket', 'avatars')
    form.set('file', new Blob([oversize], { type: 'image/png' }), 'amplification.png')
    const started = performance.now()
    const res = await fetch(`${apiUrl}/v1/storage/upload`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${actor.token}` },
      body: form,
      signal: AbortSignal.timeout(60_000),
    })
    const responseBody = await res.text()
    const elapsedMs = Math.round(performance.now() - started)
    await new Promise((r) => setTimeout(r, 100))
    clearInterval(sampler)
    peak = Math.max(peak, tempBytes(tmpRoot))
    results.push({
      probe: 'upload_temp_amplification_small_bucket',
      bucket: 'avatars',
      sentMb: Math.round(oversize.length / (1024 * 1024)),
      status: res.status,
      peakTempWrittenMb: Number((peak / (1024 * 1024)).toFixed(2)),
      leftoverTempMb: Number((tempBytes(tmpRoot) / (1024 * 1024)).toFixed(2)),
      elapsedMs,
      responseBody: responseBody.slice(0, 300),
      responseContentType: res.headers.get('content-type'),
    })
  } catch (error) {
    results.push({ probe: 'upload_temp_amplification_small_bucket', error: error.message })
  }

  try {
    const form = new FormData()
    form.set('bucket', 'avatars')
    form.set('file', new Blob([MINIMAL_VALID_PNG], { type: 'image/png' }), 'probe.png')
    const res = await fetch(`${apiUrl}/v1/storage/upload`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${actor.token}` },
      body: form,
      signal: AbortSignal.timeout(10_000),
    })
    results.push({ probe: 'upload_small_valid', status: res.status, ok: res.status === 201 })
  } catch (error) {
    results.push({ probe: 'upload_small_valid', error: error.message, ok: false })
  }

  try {
    // fetch()/undici validates Content-Length against the real body and
    // refuses to send a mismatched value, so a raw http.request is used here
    // to actually exercise the server's early, pre-multer rejection of a
    // declared size over the avatars bucket's 50 MiB limit.
    const http = await import('node:http')
    const url = new URL(`${apiUrl}/v1/storage/upload`)
    const status = await new Promise((resolve, reject) => {
      const started = performance.now()
      const req = http.request({
        hostname: url.hostname,
        port: url.port,
        path: url.pathname,
        method: 'POST',
        headers: {
          Authorization: `Bearer ${actor.token}`,
          'content-type': 'multipart/form-data; boundary=novvinprobe',
          // Over the flat multipart ceiling (512 MiB): the server must reject
          // this purely from the header, before reading any body bytes, so
          // a short-lived client that never sends 600 MiB should still get a
          // fast 413 rather than a hang.
          'content-length': String(600 * 1024 * 1024),
        },
        timeout: 8_000,
      }, (res) => { res.resume(); res.on('end', () => resolve(res.statusCode)) })
      req.on('error', reject)
      req.on('timeout', () => req.destroy(new Error('timeout')))
      req.write('--novvinprobe\r\nshort body, declared length intentionally does not match\r\n')
      req.end()
      void started
    })
    results.push({ probe: 'upload_declared_oversize_rejected_early', status, safe: status === 413 })
  } catch (error) {
    results.push({ probe: 'upload_declared_oversize_rejected_early', error: error.message, safe: false })
  }

  try {
    const concurrentCount = Math.min(10, users.length - 1)
    const outcomes = await Promise.all(
      Array.from({ length: concurrentCount }, (_, i) => {
        const form = new FormData()
        form.set('bucket', 'avatars')
        form.set('file', new Blob([MINIMAL_VALID_PNG], { type: 'image/png' }), `burst-${i}.png`)
        return fetch(`${apiUrl}/v1/storage/upload`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${users[(i + 1) % users.length].token}` },
          body: form,
          signal: AbortSignal.timeout(10_000),
        }).then((r) => r.status).catch(() => 0)
      }),
    )
    const statusCounts = outcomes.reduce((acc, s) => { acc[s] = (acc[s] || 0) + 1; return acc }, {})
    results.push({ probe: 'upload_burst_global_admission', concurrentCount, statusCounts, shed429: Boolean(statusCounts[429]) })
  } catch (error) {
    results.push({ probe: 'upload_burst_global_admission', error: error.message })
  }

  // Per-bucket quota check: the 'avatars' bucket is meant to cap at 50 MiB
  // (bucketUploadLimits), but that map is read only from uploadLimitForBucket,
  // which the multipart /v1/storage/upload route never calls (it always uses
  // the flat 512 MiB ceiling). Confirm empirically whether a real, signature-
  // valid "image" well over 50 MiB is still accepted into 'avatars'.
  try {
    const oversizeForBucket = Buffer.concat([MINIMAL_VALID_PNG, Buffer.alloc(60 * 1024 * 1024, 0x41)])
    const form = new FormData()
    form.set('bucket', 'avatars')
    form.set('file', new Blob([oversizeForBucket], { type: 'image/png' }), 'oversize-avatar.png')
    const res = await fetch(`${apiUrl}/v1/storage/upload`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${actor.token}` },
      body: form,
      signal: AbortSignal.timeout(30_000),
    })
    const json = await res.json().catch(() => null)
    results.push({
      probe: 'upload_per_bucket_quota_bypass_check',
      bucket: 'avatars',
      declaredBucketLimitMb: 50,
      sentSizeMb: Math.round(oversizeForBucket.length / (1024 * 1024)),
      status: res.status,
      accepted: res.status === 201,
      storedSizeBytes: json?.object?.sizeBytes ?? json?.object?.size_bytes ?? null,
    })
  } catch (error) {
    results.push({ probe: 'upload_per_bucket_quota_bypass_check', error: error.message })
  }

  return results
}

// ---------------------------------------------------------------------------
// One legitimate resumable (TUS 1.0.0) upload from one account, sent in many
// small chunks the way Android sends 6 MiB chunks. Records the HTTP status of
// the create request and of every PATCH so a limiter that counts chunks (and
// therefore cuts a single upload mid-way) is visible.
// ---------------------------------------------------------------------------
async function runTusChunkProbe({ apiUrl, user, chunks = 12, chunkBytes = 64 * 1024 }) {
  const b64 = (value) => Buffer.from(String(value)).toString('base64')
  const total = chunks * chunkBytes
  const body = Buffer.concat([MINIMAL_VALID_PNG, Buffer.alloc(total - MINIMAL_VALID_PNG.length, 0x41)])
  const headers = { Authorization: `Bearer ${user.token}`, 'Tus-Resumable': '1.0.0' }
  const create = await timedFetch(`${apiUrl}/storage/v1/upload/resumable`, {
    method: 'POST',
    headers: {
      ...headers,
      'Upload-Length': String(total),
      'Upload-Metadata': [
        `bucketName ${b64('avatars')}`,
        `objectName ${b64(`${user.id}/tus-probe-${crypto.randomUUID()}.png`)}`,
        `contentType ${b64('image/png')}`,
      ].join(','),
    },
  })
  const result = { probe: 'tus_single_upload_chunk_accounting', chunks, chunkKb: chunkBytes / 1024, createStatus: create.status, createBody: create.json, patchStatuses: [] }
  const location = create.headers?.get?.('location')
  if (!create.ok || !location) return result
  const itemUrl = new URL(location, apiUrl).toString()
  let offset = 0
  for (let i = 0; i < chunks; i++) {
    const res = await timedFetch(itemUrl, {
      method: 'PATCH',
      headers: { ...headers, 'Upload-Offset': String(offset), 'Content-Type': 'application/offset+octet-stream' },
      body: body.subarray(offset, offset + chunkBytes),
    })
    result.patchStatuses.push(res.status)
    if (res.status === 204 || res.status === 200) offset += chunkBytes
    else {
      result.firstFailure = { chunkIndex: i + 1, status: res.status, body: res.json || res.text?.slice(0, 200) }
      break
    }
  }
  result.bytesAccepted = offset
  result.completed = offset === total
  return result
}

// ---------------------------------------------------------------------------
// Identity-check storm against the real API: what the realtime gateway does
// after a reconnect storm, at a given number of checks in flight
// (REALTIME_API_CHECK_CONCURRENCY). Meanwhile a few workers keep sending
// direct messages, to see whether the identity burst degrades messaging.
// ---------------------------------------------------------------------------
async function runAuthMeStorm({ apiUrl, users, chatIds, inFlight, totalChecks, apiChild }) {
  const latencies = []
  const statuses = {}
  let next = 0
  const started = performance.now()
  let stormDone = false
  // Recipients answer once so each chat is accepted and sends are ordinary.
  for (let w = 0; w < 5; w++) {
    await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatIds[w % chatIds.length]}/messages`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${users[w * 2 + 1].token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ content: 'accept', contentType: 'text', clientMessageId: crypto.randomUUID() }),
    })
  }

  const messaging = { latencies: [], statuses: {} }
  const messagingLoop = Promise.all(Array.from({ length: 5 }, async (_, w) => {
    const actor = users[w * 2]
    const chatId = chatIds[w % chatIds.length]
    while (!stormDone) {
      const res = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatId}/messages`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${actor.token}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({ content: `authme-storm-${w}`, contentType: 'text', clientMessageId: crypto.randomUUID() }),
      })
      messaging.latencies.push(res.ms)
      messaging.statuses[res.status] = (messaging.statuses[res.status] || 0) + 1
    }
  }))

  if (inFlight === 0) await new Promise((r) => setTimeout(r, 5_000)) // messaging-only baseline
  await Promise.all(Array.from({ length: inFlight }, async () => {
    while (inFlight && next < totalChecks) {
      const i = next++
      const user = users[i % users.length]
      const res = await timedFetch(`${apiUrl}/v1/auth/me`, { headers: { Authorization: `Bearer ${user.token}` }, timeoutMs: 15_000 })
      latencies.push(res.ms)
      statuses[res.status] = (statuses[res.status] || 0) + 1
    }
  }))
  const elapsed = (performance.now() - started) / 1000
  stormDone = true
  await messagingLoop
  return {
    inFlight, totalChecks, statuses,
    checksPerSecond: inFlight ? Number((totalChecks / elapsed).toFixed(1)) : 0,
    durationMs: Math.round(elapsed * 1000),
    latency: percentiles(latencies),
    messagingDuringStorm: { ...percentiles(messaging.latencies), statuses: messaging.statuses },
    processExited: Boolean(apiChild && apiChild.exitCode !== null),
  }
}

// ---------------------------------------------------------------------------
// Call decline contract, end to end against the real API: a recipient declines
// a direct call. A: leave(decline) then the call_cancel alert (the order the
// Android fix uses). B: the alert alone (the 204 defect). C: the invitation was
// answered on another session of the recipient, then declined from this one.
// ---------------------------------------------------------------------------
async function runCallDeclineProbe({ apiUrl, users, chatIds }) {
  const caller = users[0]
  const recipient = users[1]
  const chatId = chatIds[0]
  const auth = (user) => ({ Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json' })
  const post = (user, path, body) => timedFetch(`${apiUrl}${path}`, { method: 'POST', headers: auth(user), body: JSON.stringify(body || {}) })
  const prepare = (callId) => post(caller, '/v1/data/calls/prepare', { callId, contextType: 'dm', contextId: chatId, inviteeIds: [recipient.id] })
  const cancelAlert = (user, callId) => post(user, '/v1/data/notifications', {
    recipientId: caller.id, type: 'call_cancel', targetId: callId,
    title: 'Llamada rechazada', body: 'Llamada rechazada',
    extraData: { call_id: callId, call_action: 'decline' },
  })
  const summary = (res) => ({ status: res.status, body: res.json || res.text?.slice(0, 160) })
  const results = {}

  // A: correct order.
  {
    const callId = crypto.randomUUID()
    const prepared = await prepare(callId)
    const leave = await post(recipient, `/v1/data/calls/${callId}/leave`, { action: 'decline' })
    const alert = await cancelAlert(recipient, callId)
    const callerAccess = await post(caller, `/v1/data/calls/${callId}/access`, {})
    results.correctOrder = {
      prepare: summary(prepared), leave: summary(leave), cancelAlert: summary(alert), callerAccessAfter: summary(callerAccess),
      pass: prepared.ok && leave.ok && alert.ok && !(callerAccess.ok && callerAccess.json?.allowed === true &&
        ['ringing', 'active'].includes(callerAccess.json?.state)),
    }
  }

  // B: the 204 defect, alert without leave.
  {
    const callId = crypto.randomUUID()
    const prepared = await prepare(callId)
    const alert = await cancelAlert(recipient, callId)
    const callerAccess = await post(caller, `/v1/data/calls/${callId}/access`, {})
    results.alertWithoutLeave = {
      prepare: summary(prepared), cancelAlert: summary(alert), callerAccessAfter: summary(callerAccess),
      alertRejected: alert.status === 403 || alert.status === 400 || alert.status === 404,
      callerStillRinging: callerAccess.ok && ['ringing', 'active'].includes(callerAccess.json?.state),
    }
    // One live call per account (CALL_ACCOUNT_BUSY): the caller ends this one before C.
    const ended = await post(caller, `/v1/data/calls/${callId}/leave`, { action: 'cancel' })
    results.alertWithoutLeave.callerCancelledAfterwards = ended.status
  }

  // C: answered on another session of the recipient, declined from this one.
  {
    const callId = crypto.randomUUID()
    const prepared = await prepare(callId)
    const login = await timedFetch(`${apiUrl}/v1/auth/login`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: recipient.email, password: recipient.password }),
    })
    const otherSession = { ...recipient, token: login.json?.accessToken }
    const accept = await post(otherSession, `/v1/data/calls/${callId}/accept`, {})
    const leave = await post(recipient, `/v1/data/calls/${callId}/leave`, { action: 'decline' })
    // Does a decline from this device end the call already answered on the other one?
    const callerAfter = await post(caller, `/v1/data/calls/${callId}/access`, {})
    const answeringDeviceAfter = await post(otherSession, `/v1/data/calls/${callId}/access`, {})
    results.answeredElsewhere = {
      callerAccessAfterDecline: summary(callerAfter), answeringDeviceAccessAfterDecline: summary(answeringDeviceAfter),
      prepare: summary(prepared), secondLogin: login.status, acceptOnOtherSession: summary(accept), declineHere: summary(leave),
      pass: accept.ok && leave.status === 409 && leave.json?.error === 'CALL_ANSWERED_ELSEWHERE',
    }
  }
  return results
}

// ---------------------------------------------------------------------------
// Typed post shares, exactly as Android 203+ sends them: POST to the chat
// messages route with {id, sharedNote, sharedContent:{kind:'post', id}} and no
// content/media, then the recipient resolves GET .../shared-content.
// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// Concurrent reactions: both members of a direct chat react to the same message
// at the same moment, one through the Android route and the other through the
// web RPC. Every message must keep both reactions (a lost update erases one).
// ---------------------------------------------------------------------------
async function runReactionRaceProbe({ apiUrl, users, chatIds }) {
  const pairIndex = Math.min(3, chatIds.length - 1)
  const chatId = chatIds[pairIndex]
  const a = users[pairIndex * 2]
  const b = users[pairIndex * 2 + 1]
  const auth = (user) => ({ Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json' })
  const post = (user, path, body) => timedFetch(`${apiUrl}${path}`, { method: 'POST', headers: auth(user), body: JSON.stringify(body) })
  await post(b, `/v1/data/messages/chats/${chatId}/messages`, { content: 'hola', contentType: 'text', clientMessageId: crypto.randomUUID() })
  const messageIds = []
  for (let i = 0; i < 30; i += 1) {
    const sent = await post(a, `/v1/data/messages/chats/${chatId}/messages`, { content: `reacciona ${i}`, contentType: 'text', clientMessageId: crypto.randomUUID() })
    const id = sent.json?.message?.id
    if (id) messageIds.push(String(id).toLowerCase())
  }
  const statuses = {}
  await Promise.all(messageIds.flatMap((id) => [
    post(a, `/v1/data/messages/chats/${chatId}/messages/${id}/reactions`, { emoji: '👍' }),
    post(b, '/rest/v1/rpc/secure_toggle_message_reaction', { p_message_id: id, p_emoji: '🔥' }),
  ]).map((request) => request.then((res) => { statuses[res.status] = (statuses[res.status] || 0) + 1 })))
  const read = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatId}`, { headers: auth(a) })
  const byId = new Map((read.json?.messages || []).map((m) => [String(m.id).toLowerCase(), m.reactions || {}]))
  let bothKept = 0
  for (const id of messageIds) {
    const r = byId.get(id) || {}
    if (Object.values(r).flat().length === 2 && (r['👍'] || []).length === 1 && (r['🔥'] || []).length === 1) bothKept += 1
  }
  // A member must not rewrite the whole map through the generic table PATCH (it
  // would attribute a reaction to the other member). Expect 403 and no change.
  const target = messageIds[0]
  const forged = await timedFetch(`${apiUrl}/rest/v1/messages?id=eq.${target}`, {
    method: 'PATCH', headers: { ...auth(b), Prefer: 'return=representation' }, body: JSON.stringify({ reactions: { '💩': [a.id] } }),
  })
  const after = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatId}`, { headers: auth(a) })
  const afterReactions = (after.json?.messages || []).find((m) => String(m.id).toLowerCase() === target)?.reactions || {}
  const compatRead = await timedFetch(`${apiUrl}/rest/v1/messages?id=eq.${target}&select=id,reactions`, { headers: auth(a) })
  const forgedPatch = { status: forged.status, dataRouteShowsForged: Boolean(afterReactions['💩']),
    restShowsForged: JSON.stringify(compatRead.json || '').includes('💩'), pass: forged.status === 403 && !afterReactions['💩'] }
  // Both members hide the same messages for themselves at the same moment: each
  // message must stay hidden for both (a rewrite of deleted_by drops one of them).
  const hideIds = messageIds.slice(1, 21)
  const hideStatuses = {}
  await Promise.all(hideIds.flatMap((id) => [a, b].map((user) =>
    post(user, `/v1/data/messages/chats/${chatId}/messages/${id}/delete`, { forEveryone: false })
      .then((res) => { hideStatuses[res.status] = (hideStatuses[res.status] || 0) + 1 }))))
  const visibleAgain = {}
  for (const [label, user] of [['a', a], ['b', b]]) {
    const view = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatId}`, { headers: auth(user) })
    const seen = new Set((view.json?.messages || []).map((m) => String(m.id).toLowerCase()))
    visibleAgain[label] = hideIds.filter((id) => seen.has(id)).length
  }
  const concurrentHide = { messages: hideIds.length, statuses: hideStatuses, visibleAgain,
    pass: hideIds.length > 0 && visibleAgain.a === 0 && visibleAgain.b === 0 }
  return { messages: messageIds.length, statuses, bothKept, lost: messageIds.length - bothKept, forgedPatch, concurrentHide,
    pass: messageIds.length > 0 && bothKept === messageIds.length && forgedPatch.pass && concurrentHide.pass }
}

// ---------------------------------------------------------------------------
// Sender PATCH of an own message through the generic table route: only the
// edit fields may change. Rewriting the author, the chat, the date or the media
// would let a sender impersonate the other member or bypass the send checks.
// ---------------------------------------------------------------------------
async function runSenderPatchProbe({ apiUrl, users, chatIds }) {
  const pairIndex = Math.min(4, chatIds.length - 1)
  const chatId = chatIds[pairIndex]
  const a = users[pairIndex * 2]
  const b = users[pairIndex * 2 + 1]
  const otherChat = chatIds[0]
  const auth = (user) => ({ Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json' })
  const post = (user, path, body) => timedFetch(`${apiUrl}${path}`, { method: 'POST', headers: auth(user), body: JSON.stringify(body) })
  await post(b, `/v1/data/messages/chats/${chatId}/messages`, { content: 'hola', contentType: 'text', clientMessageId: crypto.randomUUID() })
  const attempts = {
    edit: { content: 'editado', is_edited: true },
    author: { sender_id: b.id, content: 'mensaje atribuido al otro miembro' },
    chat: { chat_id: otherChat },
    date: { created_at: '2020-01-01T00:00:00.000Z' },
    media: { content_type: 'image', media_url: 'https://example.invalid/x.png' },
  }
  const result = {}
  for (const [name, patch] of Object.entries(attempts)) {
    const sent = await post(a, `/v1/data/messages/chats/${chatId}/messages`, { content: `original ${name}`, contentType: 'text', clientMessageId: crypto.randomUUID() })
    const id = String(sent.json?.message?.id || '').toLowerCase()
    const res = await timedFetch(`${apiUrl}/rest/v1/messages?id=eq.${id}`, {
      method: 'PATCH', headers: { ...auth(a), Prefer: 'return=representation' }, body: JSON.stringify(patch),
    })
    const restRead = await timedFetch(`${apiUrl}/rest/v1/messages?id=eq.${id}&select=*`, { headers: auth(b) })
    const row = Array.isArray(restRead.json) ? restRead.json[0] : null
    const changed = Object.fromEntries(Object.keys(patch).map((k) => [k, row ? JSON.stringify(row[k]) === JSON.stringify(patch[k]) : null]))
    result[name] = { status: res.status, restRowFound: Boolean(row), appliedInRestRead: changed }
  }
  return result
}

// ---------------------------------------------------------------------------
// Author PATCH of an own post through the generic table route. Content may be
// edited; the displayed author, the media and the dates were fixed by the
// create checks. Records the status and whether REST and the feed show it.
// ---------------------------------------------------------------------------
async function runAuthoredPatchProbe({ apiUrl, users }) {
  const owner = users[10] || users[0]
  const viewer = users[11] || users[1]
  const auth = (user) => ({ Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json' })
  const attempts = {
    content: { content: 'texto editado' },
    authorName: { user_name: 'Cuenta Oficial', user_profile_image: 'https://example.invalid/a.png' },
    media: { media_url: 'https://example.invalid/x.png', media_type: 'image' },
    date: { created_at: '2020-01-01T00:00:00.000Z' },
  }
  const result = {}
  for (const [name, patch] of Object.entries(attempts)) {
    const created = await timedFetch(`${apiUrl}/v1/data/feed/posts`, { method: 'POST', headers: auth(owner), body: JSON.stringify({ content: `original ${name}`, visibility: 'public' }) })
    const id = String(created.json?.post?.id || created.json?.id || '').toLowerCase()
    if (!id) { result[name] = { createStatus: created.status }; continue }
    const res = await timedFetch(`${apiUrl}/rest/v1/posts?id=eq.${id}`, { method: 'PATCH', headers: { ...auth(owner), Prefer: 'return=representation' }, body: JSON.stringify(patch) })
    const rest = await timedFetch(`${apiUrl}/rest/v1/posts?id=eq.${id}&select=*`, { headers: auth(viewer) })
    const row = Array.isArray(rest.json) ? rest.json[0] : null
    const detail = await timedFetch(`${apiUrl}/v1/data/feed/posts/${id}`, { headers: auth(viewer) })
    const post = detail.json?.post || detail.json || {}
    const key = Object.keys(patch)[0]
    result[name] = { status: res.status, restApplied: row ? JSON.stringify(row[key]) === JSON.stringify(patch[key]) : null,
      dataRouteStatus: detail.status, dataRouteApplied: JSON.stringify(post[key]) === JSON.stringify(patch[key]) }
  }
  return result
}

// ---------------------------------------------------------------------------
// Login account enumeration: an unknown e-mail and a wrong password must give
// the same status and body, in similar time; the right password still works.
// ---------------------------------------------------------------------------
async function runLoginEnumerationProbe({ apiUrl, users }) {
  const account = users[5] || users[0]
  const login = (email, password) => timedFetch(`${apiUrl}/v1/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password }),
  })
  const sample = async (email, password) => {
    const started = performance.now()
    const res = await login(email, password)
    return { status: res.status, error: res.json?.error || null, message: res.json?.message || null, ms: Math.round(performance.now() - started) }
  }
  const unknown = []
  const wrong = []
  for (let i = 0; i < 3; i += 1) {
    unknown.push(await sample(`nadie_${i}_${Date.now()}@novvin.test`, 'Incorrecta-123456'))
    wrong.push(await sample(account.email, 'Incorrecta-123456'))
  }
  const ok = await sample(account.email, account.password)
  const median = (list) => list.map((r) => r.ms).sort((a, b) => a - b)[1]
  const same = unknown.every((u) => u.status === wrong[0].status && u.error === wrong[0].error && u.message === wrong[0].message) &&
    wrong.every((w) => w.status === wrong[0].status && w.error === wrong[0].error)
  return { unknown: unknown[0], wrong: wrong[0], medianMs: { unknown: median(unknown), wrong: median(wrong) }, correctLoginStatus: ok.status,
    damagedText: [unknown[0].message, wrong[0].message].some((m) => /Ã|Â/.test(m || '')),
    pass: same && ok.status === 200 && ![unknown[0].message, wrong[0].message].some((m) => /Ã|Â/.test(m || '')) }
}

// ---------------------------------------------------------------------------
// Session revocation notice: changing the password revokes every session and
// must publish web_sessions_revoked to the realtime gateway at once, so open
// WebSockets close now and not at the next periodic revalidation. Needs
// NOVVIN_REALTIME_CAPTURE=1, which records the API's realtime publishes.
// ---------------------------------------------------------------------------
async function runRevocationNoticeProbe({ apiUrl, realtimeCaptured }) {
  // Its own account: revoking it must not touch the accounts other probes use.
  const email = `revocacion_${Date.now()}@novvin.test`
  const password = 'RevocaPass!2026'
  const reg = await timedFetch(`${apiUrl}/v1/auth/register`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password, displayName: 'Revocacion', username: `revoca${String(Date.now()).slice(-6)}` }),
  })
  if (!reg.ok || !reg.json?.accessToken) return { registerStatus: reg.status, pass: false }
  const account = { id: reg.json.user.id, email, password, token: reg.json.accessToken }
  const auth = { Authorization: `Bearer ${account.token}`, 'Content-Type': 'application/json' }
  const before = realtimeCaptured.length
  const newPassword = `${account.password}_nueva`
  const changed = await timedFetch(`${apiUrl}/v1/auth/change-password`, {
    method: 'POST', headers: auth, body: JSON.stringify({ currentPassword: account.password, newPassword }),
  })
  await new Promise((resolve) => setTimeout(resolve, 300))
  const notices = realtimeCaptured.slice(before).filter((entry) => entry.payload?.event === 'web_sessions_revoked')
  const oldTokenAfter = await timedFetch(`${apiUrl}/v1/auth/me`, { headers: auth })
  const ownerChannel = notices.find((entry) => String(entry.channel || '') === `user:${String(account.id).toLowerCase()}`)
  return { changeStatus: changed.status, notices: notices.length, sessionIds: ownerChannel?.payload?.sessionIds?.length || 0,
    oldTokenStatus: oldTokenAfter.status, pass: changed.ok && Boolean(ownerChannel) && (ownerChannel.payload.sessionIds || []).length > 0 && oldTokenAfter.status === 401 }
}

// ---------------------------------------------------------------------------
// Retired routes (Capy Battle, its app SSO and the experimental plan 105) must
// not exist: every one answers 404 NOT_FOUND, with and without a token.
// ---------------------------------------------------------------------------
const RETIRED_ROUTES = [
  ['GET', '/v1/games/capy-battle/time'], ['GET', '/v1/games/capy-battle/profile'], ['POST', '/v1/games/capy-battle/profile/link'],
  ['POST', '/v1/games/capy-battle/cloud-save'], ['POST', '/v1/games/capy-battle/purchases/verify'], ['POST', '/v1/games/capy-battle/session/refresh'],
  ['POST', '/v1/auth/app-sso/authorize'], ['POST', '/v1/auth/app-sso/approve'], ['POST', '/v1/auth/app-sso/token'],
  ['GET', '/v1/auth/app-sso/status/00000000-0000-4000-8000-000000000000'],
  ['GET', '/v1/data/messages/agreements/capabilities'], ['GET', '/v1/experimental/purpose'],
]
async function runRetiredRoutesProbe({ apiUrl, users }) {
  const results = []
  for (const [method, route] of RETIRED_ROUTES) {
    for (const token of [null, users[0].token]) {
      const headers = { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }
      const res = await timedFetch(`${apiUrl}${route}`, { method, headers, ...(method === 'GET' ? {} : { body: '{}' }) })
      results.push({ method, route, auth: Boolean(token), status: res.status, error: res.json?.error || null })
    }
  }
  const present = results.filter((r) => !(r.status === 404 && r.error === 'NOT_FOUND'))
  return { checked: results.length, present, pass: present.length === 0 }
}

async function runShareProbe({ apiUrl, users, chatIds }) {
  const owner = users[0]
  const recipient = users[1]
  const outsider = users[4]
  const chatId = chatIds[0]
  const auth = (user) => ({ Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json' })
  const post = (user, path, body) => timedFetch(`${apiUrl}${path}`, { method: 'POST', headers: auth(user), body: JSON.stringify(body) })
  const summary = (res) => ({ status: res.status, body: res.json || res.text?.slice(0, 200) })
  const result = {}

  // Android negotiates first: 404 NOT_FOUND on this exact path makes it send a text link instead.
  const caps = await timedFetch(`${apiUrl}/v1/data/messages/shared-content/capabilities`, { headers: auth(owner) })
  result.capabilities = {
    ...summary(caps),
    androidFallsBackToLink: caps.status === 404 && caps.json?.error === 'NOT_FOUND' && caps.json?.path === '/v1/data/messages/shared-content/capabilities',
    typedSharesSupported: caps.ok && caps.json?.version === 1 && Array.isArray(caps.json?.kinds) && caps.json.kinds.includes('post'),
  }

  // The recipient answers once so the direct chat is accepted.
  await post(recipient, `/v1/data/messages/chats/${chatId}/messages`, { content: 'hola', contentType: 'text', clientMessageId: crypto.randomUUID() })

  const created = await post(owner, '/v1/data/feed/posts', { content: 'publicación para compartir', visibility: 'public' })
  const postId = created.json?.post?.id || created.json?.id || created.json?.data?.id
  result.createPost = { status: created.status, postId: postId || null }
  if (!postId) return result

  const messageId = crypto.randomUUID()
  const shared = await post(owner, `/v1/data/messages/chats/${chatId}/messages`, {
    id: messageId, sharedNote: 'mira esto', sharedContent: { kind: 'post', id: postId },
  })
  result.share = {
    ...summary(shared),
    // Android reads content_type (@SerialName) and requires the id it sent.
    pass: shared.ok && (shared.json?.message?.content_type ?? shared.json?.message?.contentType) === 'shared_content' &&
      String(shared.json?.message?.id || '').toLowerCase() === messageId,
  }

  const preview = await timedFetch(`${apiUrl}/v1/data/messages/chats/${chatId}/messages/${messageId}/shared-content`, { headers: auth(recipient) })
  result.recipientPreview = { ...summary(preview), pass: preview.status === 200 }

  const intrusion = await post(outsider, `/v1/data/messages/chats/${chatId}/messages`, {
    id: crypto.randomUUID(), sharedNote: 'x', sharedContent: { kind: 'post', id: postId },
  })
  result.outsiderShare = { status: intrusion.status, pass: intrusion.status === 403 || intrusion.status === 404 }

  const text = await post(owner, `/v1/data/messages/chats/${chatId}/messages`, { content: 'texto normal', contentType: 'text', clientMessageId: crypto.randomUUID() })
  result.plainText = { status: text.status, pass: text.status === 201 || text.status === 200 }

  const malformed = await post(owner, `/v1/data/messages/chats/${chatId}/messages`, {
    id: crypto.randomUUID(), sharedNote: 'x', sharedContent: { kind: 'video; DROP', id: '../../etc' },
  })
  result.malformedShare = { status: malformed.status, pass: malformed.status >= 400 && malformed.status < 500 }

  result.allPass = [result.share, result.recipientPreview, result.outsiderShare, result.plainText, result.malformedShare].every((r) => r.pass)
  return result
}

// ---------------------------------------------------------------------------
// Write rate limits, one account per limiter, fired sequentially: records the
// index of the first 429 and its code. Run with NOVVIN_DEFAULT_WRITE_LIMITS=1 so
// the API keeps its production limits (messages 120/min, calls 30/min, social
// writes 120/min, reports 20/10 min).
// ---------------------------------------------------------------------------
async function runRateLimitProbe({ apiUrl, users, chatIds }) {
  const auth = (user) => ({ Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json' })
  const post = (user, path, body) => timedFetch(`${apiUrl}${path}`, { method: 'POST', headers: auth(user), body: JSON.stringify(body) })
  async function burst(label, count, send) {
    const statuses = {}
    let firstLimited = null
    let code = null
    for (let i = 1; i <= count; i += 1) {
      const res = await send(i)
      statuses[res.status] = (statuses[res.status] || 0) + 1
      if (res.status === 429 && firstLimited === null) { firstLimited = i; code = res.json?.error || null }
    }
    return { label, sent: count, firstLimitedAt: firstLimited, code, statuses }
  }
  const results = []
  // Messages: accept the chat first so every send is an ordinary message.
  const sender = users[2]
  const peer = users[3]
  const chatId = chatIds[1]
  await post(peer, `/v1/data/messages/chats/${chatId}/messages`, { content: 'hola', contentType: 'text', clientMessageId: crypto.randomUUID() })
  results.push(await burst('data:message-write (120/min)', 130, () =>
    post(sender, `/v1/data/messages/chats/${chatId}/messages`, { content: 'ráfaga', contentType: 'text', clientMessageId: crypto.randomUUID() })))
  results.push(await burst('data:call-initiate (30/min)', 35, () =>
    post(users[4], '/v1/data/calls/prepare', { callId: crypto.randomUUID(), contextType: 'dm', contextId: chatIds[2], inviteeIds: [users[5].id] })))
  results.push(await burst('data:social-write (120/min)', 125, (i) =>
    post(users[6], '/v1/data/feed/posts', { content: `ráfaga ${i}`, visibility: 'public' })))
  results.push(await burst('data:report-submit (20/10 min)', 25, () =>
    post(users[8], '/v1/data/reports/content', { contentType: 'post', contentId: crypto.randomUUID(), reason: 'spam' })))
  // Public share previews: 60/min per client IP, no token.
  const shared = await post(users[9], '/v1/data/feed/posts', { content: 'vista previa pública', visibility: 'public' })
  const sharedId = shared.json?.post?.id || shared.json?.id
  if (sharedId) {
    results.push(await burst('public:content-preview (60/min/IP)', 65, () => timedFetch(`${apiUrl}/v1/public/posts/${sharedId}/share`)))
  }
  // The limiter is per account: another account must still be able to write.
  const other = await post(users[0], `/v1/data/messages/chats/${chatIds[0]}/messages`, { content: 'otra cuenta', contentType: 'text', clientMessageId: crypto.randomUUID() })
  results.push({ label: 'other account still writes', status: other.status })
  return results
}

async function main() {
  const minFreeMb = Math.max(200, Number(process.env.NOVVIN_MIN_FREE_MB || 400))
  const apiHeapMb = Math.max(128, Number(process.env.NOVVIN_API_HEAP_MB || 256))
  const maxWaveConcurrency = Math.max(5, Number(process.env.NOVVIN_MAX_WAVE_CONCURRENCY || 60))
  const pgBin = resolvePgBin()
  const ext = process.platform === 'win32' ? '.exe' : ''
  const workDir = fs.mkdtempSync(path.join(os.tmpdir(), 'novvin-light-'))
  const pgData = path.join(workDir, 'pgdata')
  const storageDir = path.join(workDir, 'storage')
  fs.mkdirSync(storageDir, { recursive: true })
  const logStream = fs.createWriteStream(path.join(workDir, 'services.log'))

  console.error(`[light] Work dir: ${workDir}`)
  console.error(`[light] Safety floor: abort if system free memory < ${minFreeMb} MB (currently ${freeMemMb()} MB)`)

  const pgPort = await freePort()
  const apiPort = await freePort()
  const deadRealtimePort = await freePort() // nothing listens here: fast ECONNREFUSED for publish
  const deadSignalingPort = await freePort()
  // NOVVIN_REALTIME_CAPTURE=1 listens on the realtime port and records what the API publishes.
  const realtimeCaptured = []
  let realtimeCapture = null
  if (process.env.NOVVIN_REALTIME_CAPTURE === '1') {
    realtimeCapture = http.createServer((req, res) => {
      let body = ''
      req.on('data', (chunk) => { body += chunk })
      req.on('end', () => {
        try { realtimeCaptured.push(JSON.parse(body || '{}')) } catch {}
        res.writeHead(200, { 'Content-Type': 'application/json' }).end('{"ok":true}')
      })
    })
    await new Promise((resolve) => realtimeCapture.listen(deadRealtimePort, '127.0.0.1', resolve))
  }
  const jwtSecret = crypto.randomBytes(32).toString('hex')
  const adminToken = crypto.randomBytes(32).toString('hex')
  const pgPass = 'novvin_light_local_pw'
  const pwFile = path.join(workDir, 'pgpass.txt')
  fs.writeFileSync(pwFile, pgPass, 'utf8')

  let pgStarted = false
  let apiChild = null
  const report = { startedAt: new Date().toISOString(), workDir, minFreeMb, apiHeapMb, waves: [], securityProbes: [], aborted: false, abortReason: null }

  try {
    if (freeMemMb() < minFreeMb) {
      throw new Error(`Insufficient free memory before start: ${freeMemMb()} MB < floor ${minFreeMb} MB`)
    }

    console.error(`[light] Initializing ephemeral PostgreSQL 17 on 127.0.0.1:${pgPort}...`)
    const initRes = spawnSync(
      path.join(pgBin, `initdb${ext}`),
      ['-D', pgData, '-U', 'postgres', '--auth=scram-sha-256', `--pwfile=${pwFile}`, '-E', 'UTF8', '--no-locale'],
      { encoding: 'utf8' },
    )
    if (initRes.status !== 0) throw new Error(`initdb failed: ${initRes.stderr || initRes.stdout}`)
    fs.appendFileSync(
      path.join(pgData, 'postgresql.conf'),
      `\nlisten_addresses = '127.0.0.1'\nport = ${pgPort}\nmax_connections = 40\nshared_buffers = 48MB\n`,
    )
    const startRes = spawnSync(
      path.join(pgBin, `pg_ctl${ext}`),
      ['-D', pgData, '-l', path.join(workDir, 'postgres.log'), 'start'],
      { stdio: 'ignore' },
    )
    if (startRes.status !== 0) {
      const pgLog = fs.existsSync(path.join(workDir, 'postgres.log')) ? fs.readFileSync(path.join(workDir, 'postgres.log'), 'utf8') : ''
      throw new Error(`pg_ctl start failed (exit ${startRes.status}): ${pgLog}`)
    }
    await waitForTcpPort('127.0.0.1', pgPort, 15_000)
    pgStarted = true
    const databaseUrl = `postgresql://postgres:${pgPass}@127.0.0.1:${pgPort}/postgres`

    const initSqlPath = path.join(repoRoot, 'infrastructure/local-fallback/db/init/001_schema.sql')
    const { Pool } = require(path.join(repoRoot, 'infrastructure/local-fallback/api/node_modules/pg'))
    const bootstrapPool = new Pool({ connectionString: databaseUrl })
    try {
      await bootstrapPool.query(fs.readFileSync(initSqlPath, 'utf8'))
    } finally {
      await bootstrapPool.end()
    }
    console.error('[light] PostgreSQL ready. Starting API only (no realtime-gateway/signaling)...')

    const apiUrl = `http://127.0.0.1:${apiPort}`
    const apiEnv = {
      NODE_ENV: 'test',
      PORT: String(apiPort),
      DATABASE_URL: databaseUrl,
      DATABASE_POOL_MAX: String(Math.max(4, Number(process.env.NOVVIN_DB_POOL_MAX || 10))),
      JWT_SECRET: jwtSecret,
      STORAGE_ROOT: storageDir,
      STORAGE_SIGNING_SECRET: crypto.randomBytes(32).toString('hex'),
      REALTIME_INTERNAL_URL: `http://127.0.0.1:${deadRealtimePort}`,
      REALTIME_INTERNAL_SECRET: crypto.randomBytes(32).toString('hex'),
      SIGNALING_INTERNAL_URL: `http://127.0.0.1:${deadSignalingPort}`,
      ADMIN_SYNC_TOKEN: adminToken,
      CORS_ORIGIN: 'http://127.0.0.1',
      AUTH_REGISTER_RATE_LIMIT_PER_HOUR: '100',
      AUTH_LOGIN_RATE_LIMIT_PER_15_MINUTES: '5',
      // NOVVIN_DEFAULT_WRITE_LIMITS=1 keeps the production write limits.
      ...(process.env.NOVVIN_DEFAULT_WRITE_LIMITS === '1' ? {} : { MESSAGE_WRITE_RATE_LIMIT_PER_MINUTE: '2000', SOCIAL_WRITE_RATE_LIMIT_PER_MINUTE: '2000' }),
      CALL_INITIATE_RATE_LIMIT_PER_MINUTE: '30',
      PASSWORD_RESET_DELIVERY: 'disabled',
      ...(process.env.NOVVIN_STORAGE_UPLOAD_RATE_LIMIT ? { STORAGE_UPLOAD_RATE_LIMIT_PER_10_MINUTES: process.env.NOVVIN_STORAGE_UPLOAD_RATE_LIMIT } : {}),
      ...(process.env.NOVVIN_STORAGE_UPLOAD_CHUNK_RATE_LIMIT ? { STORAGE_UPLOAD_CHUNK_RATE_LIMIT_PER_10_MINUTES: process.env.NOVVIN_STORAGE_UPLOAD_CHUNK_RATE_LIMIT } : {}),
    }
    apiChild = spawnNodeService('api', path.join(repoRoot, 'infrastructure/local-fallback/api/src/server.js'), apiEnv, logStream, apiHeapMb)
    await waitForHttpOk(`${apiUrl}/ready`, 30_000)
    console.error(`[light] API healthy. Free mem: ${freeMemMb()} MB. Seeding synthetic users...`)

    const users = []
    for (let i = 0; i < 12; i++) {
      const email = `light_user_${i}_${Date.now()}@novvin.test`
      const password = `LightPass!2026_${i}`
      const reg = await timedFetch(`${apiUrl}/v1/auth/register`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email, password, displayName: `Light User ${i}`, username: `lightuser${i}_${String(Date.now()).slice(-4)}` }),
      })
      if (!reg.ok || !reg.json?.accessToken || !reg.json?.user?.id) {
        throw new Error(`User register ${i} failed: status=${reg.status} body=${JSON.stringify(reg.json)}`)
      }
      users.push({ id: reg.json.user.id, email, password, token: reg.json.accessToken })
    }

    const chatIds = []
    for (let i = 0; i < Math.floor(users.length / 2); i++) {
      const u1 = users[i * 2]
      const u2 = users[i * 2 + 1]
      const created = await timedFetch(`${apiUrl}/v1/data/messages/chats`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${u1.token}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({ participantId: u2.id }),
      })
      const cid = created.json?.chat?.id || created.json?.id
      if (!cid) throw new Error(`Chat creation failed: status=${created.status} body=${JSON.stringify(created.json)}`)
      chatIds.push(cid)
    }

    console.error(`[light] Seeded ${users.length} users / ${chatIds.length} chats. Free mem: ${freeMemMb()} MB. Running ramp waves...`)
    if (process.env.NOVVIN_RETIRED_ROUTES_PROBE === '1') {
      report.retiredRoutes = await runRetiredRoutesProbe({ apiUrl, users })
      console.error('[light] retired routes: ' + JSON.stringify(report.retiredRoutes))
    }
    if (process.env.NOVVIN_REVOCATION_PROBE === '1') {
      report.revocationNotice = await runRevocationNoticeProbe({ apiUrl, realtimeCaptured })
      console.error('[light] revocation notice: ' + JSON.stringify(report.revocationNotice))
    }
    if (process.env.NOVVIN_LOGIN_ENUM_PROBE === '1') {
      report.loginEnumeration = await runLoginEnumerationProbe({ apiUrl, users })
      console.error('[light] login enumeration: ' + JSON.stringify(report.loginEnumeration))
    }
    if (process.env.NOVVIN_RATE_LIMIT_PROBE === '1') {
      report.rateLimits = await runRateLimitProbe({ apiUrl, users, chatIds })
      for (const r of report.rateLimits) console.error('[light] rate limit: ' + JSON.stringify(r))
    }
    if (process.env.NOVVIN_REACTION_RACE_PROBE === '1') {
      report.reactionRace = await runReactionRaceProbe({ apiUrl, users, chatIds })
      console.error('[light] reaction race: ' + JSON.stringify(report.reactionRace))
    }
    if (process.env.NOVVIN_SENDER_PATCH_PROBE === '1') {
      report.senderPatch = await runSenderPatchProbe({ apiUrl, users, chatIds })
      console.error('[light] sender patch: ' + JSON.stringify(report.senderPatch))
    }
    if (process.env.NOVVIN_AUTHORED_PATCH_PROBE === '1') {
      report.authoredPatch = await runAuthoredPatchProbe({ apiUrl, users })
      console.error('[light] authored patch: ' + JSON.stringify(report.authoredPatch))
    }
    if (process.env.NOVVIN_SHARE_PROBE === '1') {
      report.share = await runShareProbe({ apiUrl, users, chatIds })
      console.error('[light] share: ' + JSON.stringify(report.share))
    }
    if (process.env.NOVVIN_CALL_DECLINE_PROBE === '1') {
      report.callDecline = await runCallDeclineProbe({ apiUrl, users, chatIds })
      console.error('[light] call decline: ' + JSON.stringify(report.callDecline))
    }
    if (process.env.NOVVIN_AUTHME_STEPS) {
      report.authMeStorms = []
      for (const inFlight of process.env.NOVVIN_AUTHME_STEPS.split(',').map(Number).filter((v) => Number.isInteger(v) && v >= 0)) {
        if (freeMemMb() < minFreeMb) break
        const storm = await runAuthMeStorm({ apiUrl, users, chatIds, inFlight, totalChecks: Number(process.env.NOVVIN_AUTHME_CHECKS || 6000), apiChild })
        report.authMeStorms.push(storm)
        console.error('[light] authme in-flight=' + inFlight + ': ' + JSON.stringify({ rps: storm.checksPerSecond, statuses: storm.statuses, p95: storm.latency.p95Ms, p99: storm.latency.p99Ms, msgP95: storm.messagingDuringStorm.p95Ms, msgP99: storm.messagingDuringStorm.p99Ms, msgStatuses: storm.messagingDuringStorm.statuses, exited: storm.processExited }))
      }
    }
    if (process.env.NOVVIN_TUS_CHUNK_PROBE === '1') {
      report.tusChunkProbe = await runTusChunkProbe({ apiUrl, user: users[0], chunks: Number(process.env.NOVVIN_TUS_CHUNKS || 12) })
      console.error('[light] tus probe: ' + JSON.stringify(report.tusChunkProbe))
    }
    // NOVVIN_WAVE_STEPS="5,10,80,96,..." fixes the ramp; NOVVIN_CONTINUE_PAST_BREAKPOINT=1
    // keeps stepping after the first wave over the error threshold so the whole
    // curve is visible. Memory floor and a dead API process always stop the ramp.
    const concurrencySteps = process.env.NOVVIN_WAVE_STEPS
      ? process.env.NOVVIN_WAVE_STEPS.split(',').map(Number).filter((v) => Number.isInteger(v) && v > 0)
      : (() => { const steps = []; for (let c = 5; c < maxWaveConcurrency; c *= 2) steps.push(c); steps.push(maxWaveConcurrency); return steps })()
    const continuePastBreakpoint = process.env.NOVVIN_CONTINUE_PAST_BREAKPOINT === '1'
    const requestsPerUser = Math.max(3, Number(process.env.NOVVIN_REQUESTS_PER_WORKER || 15))
    const logWave = (wave) => console.error(`[light] wave ${wave.name}: rps=${wave.rps} goodput=${wave.goodputRps} p95=${wave.latency.p95Ms}ms shed503=${wave.shed503} unshed=${wave.unshedFailures} health=${wave.health.ok}/${wave.health.probes} (max ${wave.health.maxMs}ms) exited=${wave.health.processExited} freeMem=${wave.freeMemMbAtEnd}MB`)
    for (const concurrency of concurrencySteps) {
      if (freeMemMb() < minFreeMb) { report.aborted = true; report.abortReason = `low memory before wave c=${concurrency}`; break }
      const wave = await runWave({ name: `c${concurrency}`, concurrency, requestsPerUser, apiUrl, users, chatIds, minFreeMb, apiChild })
      report.waves.push(wave)
      logWave(wave)
      if (wave.health.processExited) { report.aborted = true; report.abortReason = `API process exited during c=${concurrency}`; break }
      if (wave.memoryAbort) { report.aborted = true; report.abortReason = `low memory during wave c=${concurrency}`; break }
      if (!report.breakpoint && (wave.error5xxOrNetRate > 0.25 || wave.latency.p99Ms > 8_000)) {
        report.breakpoint = { concurrency, reason: wave.error5xxOrNetRate > 0.25 ? 'error_rate' : 'p99_latency' }
        console.error(`[light] breakpoint reached at concurrency=${concurrency} (${report.breakpoint.reason})`)
        if (!continuePastBreakpoint) break
      }
    }

    // Recovery after removing load: a low-concurrency pass immediately and
    // another after a pause, against the same API process.
    report.recovery = []
    if (!report.aborted) {
      for (const [label, pauseMs] of [['recovery-immediate', 0], ['recovery-after-5s', 5_000]]) {
        if (pauseMs) await new Promise((r) => setTimeout(r, pauseMs))
        const wave = await runWave({ name: label, concurrency: 5, requestsPerUser, apiUrl, users, chatIds, minFreeMb, apiChild })
        report.recovery.push(wave)
        logWave(wave)
      }
    }

    // Legitimate concurrent uploads (NOVVIN_UPLOAD_STEPS, default "3,6,12,24")
    // followed by a single-worker recovery pass.
    report.uploadWaves = []
    if (!report.aborted && process.env.NOVVIN_SKIP_UPLOAD_WAVES !== '1') {
      const uploadSteps = (process.env.NOVVIN_UPLOAD_STEPS || '3,6,12,24').split(',').map(Number).filter((v) => Number.isInteger(v) && v > 0)
      const fileBytes = Math.max(1024, Number(process.env.NOVVIN_UPLOAD_FILE_BYTES || 2 * 1024 * 1024))
      for (const concurrency of [...uploadSteps, 1]) {
        if (freeMemMb() < minFreeMb) { report.uploadAbort = `low memory before upload c=${concurrency}`; break }
        const name = concurrency === 1 ? 'upload-recovery' : `upload-c${concurrency}`
        const wave = await runUploadWave({ name, concurrency, filesPerWorker: concurrency === 1 ? 3 : 3, fileBytes, apiUrl, users, minFreeMb, apiChild })
        report.uploadWaves.push(wave)
        console.error(`[light] ${name}: statuses=${JSON.stringify(wave.statuses)} p50=${wave.latency.p50Ms}ms p95=${wave.latency.p95Ms}ms ${wave.uploadedMbPerSecond}MB/s exited=${wave.processExited}`)
        if (wave.processExited) { report.aborted = true; report.abortReason = `API process exited during ${name}`; break }
      }
    }

    if (freeMemMb() >= minFreeMb) {
      console.error('[light] Running defensive security probes...')
      report.securityProbes = await runSecurityProbes({ apiUrl, users, chatIds })
      for (const probe of report.securityProbes) {
        const label = probe.safe === false || probe.blocked === false ? 'FAIL' : 'ok'
        console.error(`[light] probe ${probe.probe}: ${JSON.stringify(probe)} [${label}]`)
      }
    } else {
      report.securityProbesSkipped = `low memory: ${freeMemMb()} MB < floor ${minFreeMb} MB`
    }

    if (freeMemMb() >= minFreeMb) {
      console.error('[light] Running upload probes...')
      report.uploadProbes = await runUploadProbes({ apiUrl, users, storageDir })
      for (const probe of report.uploadProbes) {
        console.error(`[light] upload probe: ${JSON.stringify(probe)}`)
      }
    } else {
      report.uploadProbesSkipped = `low memory: ${freeMemMb()} MB < floor ${minFreeMb} MB`
    }

    report.finalFreeMemMb = freeMemMb()
    report.finishedAt = new Date().toISOString()

    if (process.env.NOVVIN_REPORT_FILE) {
      fs.writeFileSync(process.env.NOVVIN_REPORT_FILE, JSON.stringify(report, null, 2), 'utf8')
      console.error(`[light] Report written to ${process.env.NOVVIN_REPORT_FILE}`)
    } else {
      console.log(JSON.stringify(report, null, 2))
    }
  } catch (error) {
    report.error = error.message
    report.finalFreeMemMb = freeMemMb()
    console.error(`[light] FAILED: ${error.message}`)
    if (process.env.NOVVIN_REPORT_FILE) {
      fs.writeFileSync(process.env.NOVVIN_REPORT_FILE, JSON.stringify(report, null, 2), 'utf8')
    }
    process.exitCode = 1
  } finally {
    console.error('[light] Tearing down...')
    await stopChild(apiChild)
    if (realtimeCapture) await new Promise((resolve) => realtimeCapture.close(resolve))
    if (pgStarted) {
      spawnSync(path.join(pgBin, `pg_ctl${ext}`), ['-D', pgData, '-m', 'immediate', 'stop'], { stdio: 'ignore' })
    }
    try {
      logStream.end()
      const logPath = path.join(workDir, 'services.log')
      if (process.env.NOVVIN_SERVICE_LOG_OUT && fs.existsSync(logPath)) {
        fs.copyFileSync(logPath, process.env.NOVVIN_SERVICE_LOG_OUT)
      }
    } catch {}
    try { fs.rmSync(workDir, { recursive: true, force: true }) } catch {}
    console.error(`[light] Done. Free mem now: ${freeMemMb()} MB`)
  }
}

main()
