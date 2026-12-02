#!/usr/bin/env node
/**
 * NOVVIN — Realtime Gateway capacity, fan-out, revalidation and reconnect-storm check.
 *
 * Runs the real realtime-gateway (infrastructure/local-fallback/realtime-gateway) on
 * 127.0.0.1 against a minimal identity/authorization stub that stands in for the API's
 * GET /v1/auth/me and HEAD /v1/data/messages/chats/:id. The stub counts every call per
 * second, which is exactly the load the gateway pushes onto the real API:
 *   - one /v1/auth/me per new socket, and
 *   - every AUTH_RECHECK_MS (60 s) one /v1/auth/me plus one check per subscribed chat
 *     channel, per socket.
 *
 * Safety: loopback only, synthetic JWTs signed with a per-run secret, nothing touches
 * production; stops when system free memory falls below NOVVIN_MIN_FREE_MB.
 *
 *   NOVVIN_WS_CLIENTS=3000 NOVVIN_WS_CHANNELS_PER_CLIENT=2 node tools/loadtest/run-realtime-gateway-capacity.mjs
 */
import { spawn } from 'node:child_process'
import crypto from 'node:crypto'
import fs from 'node:fs'
import http from 'node:http'
import net from 'node:net'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'

const require = createRequire(import.meta.url)
const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = process.env.NOVVIN_REPO_ROOT ? path.resolve(process.env.NOVVIN_REPO_ROOT) : path.resolve(__dirname, '../..')
const gatewayDir = path.join(repoRoot, 'infrastructure/local-fallback/realtime-gateway')
const WebSocket = require(path.join(gatewayDir, 'node_modules/ws'))
const jwt = require(path.join(gatewayDir, 'node_modules/jsonwebtoken'))

const clients = Math.max(10, Number(process.env.NOVVIN_WS_CLIENTS || 2000))
const channelsPerClient = Math.max(0, Math.min(8, Number(process.env.NOVVIN_WS_CHANNELS_PER_CLIENT || 2)))
const minFreeMb = Math.max(200, Number(process.env.NOVVIN_MIN_FREE_MB || 500))
const stubDelayMs = Math.max(0, Number(process.env.NOVVIN_STUB_DELAY_MS || 0))
const observeSeconds = Math.max(0, Number(process.env.NOVVIN_REVALIDATION_OBSERVE_SECONDS || 70))
const issuer = 'conectate-local-fallback'
const freeMemMb = () => Math.round(os.freemem() / (1024 * 1024))
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

function percentiles(samples) {
  if (!samples.length) return { count: 0 }
  const s = [...samples].sort((a, b) => a - b)
  const at = (q) => Number(s[Math.min(s.length - 1, Math.floor(s.length * q))].toFixed(2))
  return { count: s.length, p50Ms: at(0.5), p95Ms: at(0.95), p99Ms: at(0.99), maxMs: Number(s[s.length - 1].toFixed(2)) }
}

async function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer()
    srv.unref()
    srv.on('error', reject)
    srv.listen(0, '127.0.0.1', () => { const { port } = srv.address(); srv.close(() => resolve(port)) })
  })
}

// Identity/authorization stub with a per-second call timeline.
function startStub(secret) {
  const timeline = new Map()
  const totals = { authMe: 0, chatCheck: 0, other: 0 }
  const record = (kind) => {
    totals[kind] += 1
    const second = Math.floor(Date.now() / 1000)
    const bucket = timeline.get(second) || { authMe: 0, chatCheck: 0, other: 0 }
    bucket[kind] += 1
    timeline.set(second, bucket)
  }
  const server = http.createServer(async (req, res) => {
    const token = String(req.headers.authorization || '').replace(/^Bearer\s+/i, '')
    let payload = null
    try { payload = jwt.verify(token, secret, { issuer, audience: 'conectate-clients', algorithms: ['HS256'] }) } catch {}
    if (req.url === '/__timeline') {
      res.writeHead(200, { 'content-type': 'application/json' })
      return res.end(JSON.stringify({ timeline: [...timeline.entries()], totals }))
    }
    if (stubDelayMs) await sleep(stubDelayMs)
    if (!payload) { res.writeHead(401); return res.end() }
    if (req.url === '/v1/auth/me') {
      record('authMe')
      res.writeHead(200, { 'content-type': 'application/json' })
      return res.end(JSON.stringify({ user: { id: payload.sub } }))
    }
    if (req.url.startsWith('/v1/data/messages/chats/')) {
      record('chatCheck')
      res.writeHead(200)
      return res.end()
    }
    record('other')
    res.writeHead(404)
    res.end()
  })
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port, timeline, totals }))
  })
}

function timelineWindow(timeline, fromMs, toMs) {
  const rows = []
  for (const [second, bucket] of [...timeline.entries()].sort((a, b) => a[0] - b[0])) {
    // A bucket covers [second, second + 1); include partial first/last seconds.
    if ((second + 1) * 1000 > fromMs && second * 1000 <= toMs) rows.push({ second, total: bucket.authMe + bucket.chatCheck + bucket.other, ...bucket })
  }
  const peak = rows.reduce((max, row) => Math.max(max, row.total), 0)
  const total = rows.reduce((sum, row) => sum + row.total, 0)
  return { seconds: rows.length, total, peakPerSecond: peak, busySeconds: rows.filter((r) => r.total > 0).length }
}

async function fetchMetrics(url, secret) {
  try {
    const res = await fetch(`${url}/internal/metrics?format=json`, { headers: { Authorization: `Bearer ${secret}` }, signal: AbortSignal.timeout(5_000) })
    const json = await res.json()
    return json?.metrics || json
  } catch (error) { return { error: error.message } }
}

// Opens one authenticated socket, subscribes to its chat channels and resolves
// when every subscription is acknowledged (or the attempt fails).
function openClient({ wsUrl, token, channels, received }) {
  return new Promise((resolve) => {
    const started = performance.now()
    const ws = new WebSocket(wsUrl, { headers: { Authorization: `Bearer ${token}` } })
    let pending = channels.length
    let done = false
    const finish = (ok, reason) => {
      if (done) return
      done = true
      clearTimeout(timer)
      resolve({ ok, ws, ms: performance.now() - started, reason })
    }
    const timer = setTimeout(() => { try { ws.terminate() } catch {} ; finish(false, 'timeout') }, Math.max(1_000, Number(process.env.NOVVIN_CLIENT_TIMEOUT_MS || 20_000)))
    ws.on('message', (raw) => {
      let msg = null
      try { msg = JSON.parse(raw.toString('utf8')) } catch { return }
      if (msg.type === 'connected') {
        if (!channels.length) return finish(true)
        for (const channel of channels) ws.send(JSON.stringify({ type: 'subscribe', channel }))
      } else if (msg.type === 'subscribed') {
        if (--pending === 0) finish(true)
      } else if (msg.type === 'event') {
        const sentAt = msg.payload?.sentAt
        if (typeof sentAt === 'number') received.push(Date.now() - sentAt)
      } else if (msg.type === 'error') {
        finish(false, msg.error)
      }
    })
    ws.on('close', (code, reason) => finish(false, `close ${code} ${reason}`))
    ws.on('error', (error) => finish(false, error.message))
  })
}

async function connectAll({ wsUrl, plan, received, waveSize }) {
  const sockets = []
  const failures = {}
  const latencies = []
  const started = performance.now()
  for (let offset = 0; offset < plan.length; offset += waveSize) {
    if (freeMemMb() < minFreeMb) { failures.memoryFloor = (failures.memoryFloor || 0) + (plan.length - offset); break }
    const results = await Promise.all(plan.slice(offset, offset + waveSize).map((p) => openClient({ wsUrl, token: p.token, channels: p.channels, received })))
    for (const r of results) {
      if (r.ok) { sockets.push(r.ws); latencies.push(r.ms) }
      else failures[r.reason] = (failures[r.reason] || 0) + 1
    }
  }
  return { sockets, failures, latency: percentiles(latencies), totalMs: Math.round(performance.now() - started) }
}

async function main() {
  const secret = crypto.randomBytes(32).toString('hex')
  const internalSecret = crypto.randomBytes(32).toString('hex')
  // The stub runs in its own process so the 3,000 test clients cannot starve it.
  const stubChild = spawn(process.execPath, [fileURLToPath(import.meta.url)], {
    env: { ...process.env, NOVVIN_RT_STUB_ONLY: '1', NOVVIN_RT_SECRET: secret }, stdio: ['ignore', 'pipe', 'inherit'],
  })
  const stubPort = await new Promise((resolve, reject) => {
    let buffer = ''
    stubChild.stdout.on('data', (c) => { buffer += c; const m = /PORT=(\d+)/.exec(buffer); if (m) resolve(Number(m[1])) })
    stubChild.once('exit', () => reject(new Error('stub exited')))
  })
  const stub = { port: stubPort }
  const apiWindow = async (fromMs, toMs) => {
    const data = await (await fetch(`http://127.0.0.1:${stubPort}/__timeline`)).json()
    return timelineWindow(new Map(data.timeline), fromMs, toMs)
  }
  const port = await freePort()
  const gatewayUrl = `http://127.0.0.1:${port}`
  const wsUrl = `ws://127.0.0.1:${port}`
  const logPath = path.join(os.tmpdir(), `novvin-realtime-${process.pid}.log`)
  const log = fs.createWriteStream(logPath)
  const gateway = spawn(process.execPath, ['--max-old-space-size=384', path.join(gatewayDir, 'src/server.js')], {
    cwd: gatewayDir,
    env: {
      ...process.env,
      NODE_ENV: 'test',
      PORT: String(port),
      REALTIME_LISTEN_HOST: '127.0.0.1',
      JWT_SECRET: secret,
      JWT_ISSUER: issuer,
      LOCAL_FALLBACK_API_URL: `http://127.0.0.1:${stub.port}`,
      REALTIME_INTERNAL_SECRET: internalSecret,
      // Every lab socket shares 127.0.0.1; production limits per client IP (default 200).
      REALTIME_MAX_CONNECTIONS: '100000',
      REALTIME_MAX_CONNECTIONS_PER_IP: '10000',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  })
  gateway.stdout.on('data', (c) => log.write(c))
  gateway.stderr.on('data', (c) => log.write(c))
  const report = { startedAt: new Date().toISOString(), clients, channelsPerClient, stubDelayMs, minFreeMb, phases: {} }
  let sockets = []
  try {
    for (let i = 0; i < 60; i++) {
      try { if ((await fetch(`${gatewayUrl}/health`)).ok) break } catch {}
      await sleep(250)
    }
    console.error(`[rt] gateway up on ${port}; free mem ${freeMemMb()} MB; ${clients} clients x ${channelsPerClient} chat channels`)

    // Each pair of clients shares chat channels, like two participants of the same chats.
    const plan = Array.from({ length: clients }, (_, i) => {
      const userId = crypto.randomUUID()
      const pair = Math.floor(i / 2)
      return {
        token: jwt.sign({ sub: userId, sid: crypto.randomUUID() }, secret, { issuer, audience: 'conectate-clients', algorithm: 'HS256', expiresIn: '2h' }),
        channels: Array.from({ length: channelsPerClient }, (_, c) => `chat:${crypto.createHash('sha1').update(`${pair}:${c}`).digest('hex').slice(0, 8)}-0000-4000-8000-000000000000`),
      }
    })

    // Phase 1: connect in waves of 100, the way clients arrive over time.
    const received = []
    const connectStart = Date.now()
    const connected = await connectAll({ wsUrl, plan, received, waveSize: 100 })
    sockets = connected.sockets
    const connectEnd = Date.now()
    report.phases.connect = {
      connected: sockets.length, failures: connected.failures, perClient: connected.latency, totalMs: connected.totalMs,
      apiCalls: await apiWindow(connectStart, connectEnd + 1000),
      freeMemMb: freeMemMb(), gateway: await fetchMetrics(gatewayUrl, internalSecret),
    }
    console.error(`[rt] connect: ${sockets.length}/${clients} in ${connected.totalMs} ms, p95/client ${connected.latency.p95Ms} ms, failures ${JSON.stringify(connected.failures)}, API calls ${JSON.stringify(report.phases.connect.apiCalls)}`)

    // Phase 2: fan-out. 10 batches of up to 500 chat-channel events.
    const channels = [...new Set(plan.flatMap((p) => p.channels))]
    received.length = 0
    const publishLatencies = []
    let expected = 0
    for (let b = 0; b < 10; b++) {
      const events = channels.slice((b * 500) % Math.max(1, channels.length)).slice(0, 500)
        .map((channel) => ({ channel, payload: { event: 'load', sentAt: Date.now() } }))
      const t0 = performance.now()
      const res = await fetch(`${gatewayUrl}/internal/publish-batch`, {
        method: 'POST', headers: { Authorization: `Bearer ${internalSecret}`, 'Content-Type': 'application/json' }, body: JSON.stringify({ events }),
      })
      await res.text()
      publishLatencies.push(performance.now() - t0)
      expected += events.length * 2 // two participants per chat channel
    }
    await sleep(1500)
    report.phases.fanout = { batches: 10, expectedDeliveries: expected, received: received.length, deliveryLatency: percentiles(received), publishCall: percentiles(publishLatencies) }
    console.error(`[rt] fan-out: received ${received.length}/${expected}, delivery p95 ${report.phases.fanout.deliveryLatency.p95Ms} ms, publish p95 ${report.phases.fanout.publishCall.p95Ms} ms`)

    // Phase 3: revalidation load. Sockets re-check identity + channels every 60 s.
    if (observeSeconds) {
      const from = Date.now()
      console.error(`[rt] observing revalidation for ${observeSeconds} s...`)
      await sleep(observeSeconds * 1000)
      report.phases.revalidation = { observedSeconds: observeSeconds, apiCalls: await apiWindow(from, Date.now()), stillOpen: sockets.filter((s) => s.readyState === WebSocket.OPEN).length }
      console.error(`[rt] revalidation: ${JSON.stringify(report.phases.revalidation)}`)
    }

    // Phase 4: reconnect storm. Every socket drops and all reconnect at once.
    for (const ws of sockets) { try { ws.terminate() } catch {} }
    await sleep(1000)
    const stormStart = Date.now()
    const storm = await connectAll({ wsUrl, plan, received, waveSize: Math.max(1, Number(process.env.NOVVIN_STORM_WAVE || plan.length)) })
    sockets = storm.sockets
    const stormEnd = Date.now()
    report.phases.reconnectStorm = {
      connected: sockets.length, failures: storm.failures, perClient: storm.latency, totalMs: storm.totalMs,
      apiCalls: await apiWindow(stormStart, stormEnd + 1000), freeMemMb: freeMemMb(),
      gateway: await fetchMetrics(gatewayUrl, internalSecret),
    }
    console.error(`[rt] storm: ${sockets.length}/${clients} in ${storm.totalMs} ms, p95/client ${storm.latency.p95Ms} ms, failures ${JSON.stringify(storm.failures)}, API calls ${JSON.stringify(report.phases.reconnectStorm.apiCalls)}`)

    // Phase 5: the synchronized revalidation wave that follows a storm.
    if (observeSeconds) {
      const from = Date.now()
      await sleep(observeSeconds * 1000)
      report.phases.postStormRevalidation = { observedSeconds: observeSeconds, apiCalls: await apiWindow(from, Date.now()), stillOpen: sockets.filter((s) => s.readyState === WebSocket.OPEN).length }
      console.error(`[rt] post-storm revalidation: ${JSON.stringify(report.phases.postStormRevalidation)}`)
    }
    report.gatewayExited = gateway.exitCode !== null
  } catch (error) {
    report.error = error.message
    process.exitCode = 1
    console.error(`[rt] FAILED: ${error.message}`)
  } finally {
    for (const ws of sockets) { try { ws.terminate() } catch {} }
    gateway.kill('SIGTERM')
    await sleep(500)
    try { gateway.kill('SIGKILL') } catch {}
    stubChild.kill()
    log.end()
    report.finishedAt = new Date().toISOString()
    report.finalFreeMemMb = freeMemMb()
    if (process.env.NOVVIN_REPORT_FILE) fs.writeFileSync(process.env.NOVVIN_REPORT_FILE, JSON.stringify(report, null, 2))
    else console.log(JSON.stringify(report, null, 2))
    try { fs.rmSync(logPath, { force: true }) } catch {}
  }
}

if (process.env.NOVVIN_RT_STUB_ONLY === '1') {
  startStub(process.env.NOVVIN_RT_SECRET).then(({ port }) => process.stdout.write(`PORT=${port}\n`))
} else {
  main()
}
