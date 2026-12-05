#!/usr/bin/env node
/**
 * Direct-message send cost in a legacy conversation, on an isolated loopback replica.
 *
 * Builds an ephemeral PostgreSQL 17 cluster and the API on 127.0.0.1 only, never production.
 * It creates two synthetic accounts and one chat, and loads NOVVIN_LEGACY_MESSAGES older
 * messages from both people without a message-request row, as conversations imported or
 * created before the introduction policy have. It can also add NOVVIN_IMPORTED_MESSAGES rows
 * to supabase_import.messages for other chats. Then it times NOVVIN_SENDS consecutive sends
 * and reports the total and the server "persist" timing.
 *
 *   node tools/loadtest/run-legacy-chat-send-check.mjs
 *   NOVVIN_REPO_ROOT=<other checkout> NOVVIN_REPORT_FILE=out.json node tools/loadtest/run-legacy-chat-send-check.mjs
 */
import { spawn, spawnSync } from 'node:child_process'
import crypto from 'node:crypto'
import fs from 'node:fs'
import net from 'node:net'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'

const require = createRequire(import.meta.url)
const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(process.env.NOVVIN_REPO_ROOT || path.resolve(__dirname, '../..'))
const legacyMessages = Math.max(0, Math.min(Number(process.env.NOVVIN_LEGACY_MESSAGES || 20_000), 2_000_000))
const importedMessages = Math.max(0, Math.min(Number(process.env.NOVVIN_IMPORTED_MESSAGES || 200_000), 5_000_000))
const sends = Math.max(1, Math.min(Number(process.env.NOVVIN_SENDS || 30), 500))
// A pause between sends separates the request itself from the previous send's background fan-out.
const sendGapMs = Math.max(0, Math.min(Number(process.env.NOVVIN_SEND_GAP_MS || 0), 10_000))
const pgBinCandidates = [process.env.NOVVIN_PG_BIN, 'C:\\Program Files\\PostgreSQL\\17\\bin',
  '/usr/lib/postgresql/17/bin', '/usr/bin'].filter(Boolean)

function pgBin() {
  const ext = process.platform === 'win32' ? '.exe' : ''
  const dir = pgBinCandidates.find(candidate =>
    fs.existsSync(path.join(candidate, `initdb${ext}`)) && fs.existsSync(path.join(candidate, `pg_ctl${ext}`)))
  if (!dir) throw new Error('Local PostgreSQL binaries (initdb/pg_ctl) not found')
  return { dir, ext }
}

const freePort = () => new Promise((resolve, reject) => {
  const server = net.createServer()
  server.unref()
  server.on('error', reject)
  server.listen(0, '127.0.0.1', () => { const { port } = server.address(); server.close(() => resolve(port)) })
})

async function waitFor(check, label, timeoutMs = 30_000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    if (await check().catch(() => false)) return
    await new Promise(resolve => setTimeout(resolve, 200))
  }
  throw new Error(`${label} did not become ready`)
}

async function call(url, options = {}) {
  const started = performance.now()
  const res = await fetch(url, { ...options, signal: AbortSignal.timeout(30_000) })
  const text = await res.text()
  let json = null
  try { json = text ? JSON.parse(text) : null } catch {}
  return { status: res.status, json, ms: performance.now() - started, timing: res.headers.get('server-timing') || '' }
}

function stats(samples) {
  const sorted = [...samples].sort((a, b) => a - b)
  const at = q => sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * q))]
  return { count: sorted.length, p50Ms: +at(0.5).toFixed(1), p95Ms: +at(0.95).toFixed(1), maxMs: +sorted.at(-1).toFixed(1) }
}

async function main() {
  const { dir, ext } = pgBin()
  const workDir = fs.mkdtempSync(path.join(os.tmpdir(), 'novvin-legacy-chat-'))
  const pgData = path.join(workDir, 'pgdata')
  const pgPort = await freePort()
  const apiPort = await freePort()
  const password = crypto.randomBytes(12).toString('hex')
  fs.writeFileSync(path.join(workDir, 'pw'), password)
  const log = fs.createWriteStream(path.join(workDir, 'api.log'))
  let api = null
  let pgStarted = false
  try {
    const init = spawnSync(path.join(dir, `initdb${ext}`), ['-D', pgData, '-U', 'postgres', '--auth=scram-sha-256',
      `--pwfile=${path.join(workDir, 'pw')}`, '-E', 'UTF8', '--no-locale'], { encoding: 'utf8' })
    if (init.status !== 0) throw new Error(`initdb failed: ${init.stderr || init.stdout}`)
    fs.appendFileSync(path.join(pgData, 'postgresql.conf'),
      `\nlisten_addresses = '127.0.0.1'\nport = ${pgPort}\nmax_connections = 60\nshared_buffers = 128MB\n` +
      `shared_preload_libraries = 'pg_stat_statements'\npg_stat_statements.track = all\n`)
    const start = spawnSync(path.join(dir, `pg_ctl${ext}`), ['-D', pgData, '-l', path.join(workDir, 'pg.log'), 'start'], { stdio: 'ignore' })
    if (start.status !== 0) throw new Error('pg_ctl start failed')
    pgStarted = true
    const databaseUrl = `postgresql://postgres:${password}@127.0.0.1:${pgPort}/postgres`
    const { Pool } = require(path.join(repoRoot, 'infrastructure/local-fallback/api/node_modules/pg'))
    const db = new Pool({ connectionString: databaseUrl, max: 2 })
    await waitFor(() => db.query('SELECT 1').then(() => true), 'PostgreSQL')
    await db.query(fs.readFileSync(path.join(repoRoot, 'infrastructure/local-fallback/db/init/001_schema.sql'), 'utf8'))

    const storageDir = path.join(workDir, 'storage')
    fs.mkdirSync(storageDir)
    const apiScript = path.join(repoRoot, 'infrastructure/local-fallback/api/src/server.js')
    api = spawn(process.execPath, [apiScript], {
      cwd: path.dirname(path.dirname(apiScript)),
      env: {
        ...process.env, NODE_ENV: 'test', PORT: String(apiPort), DATABASE_URL: databaseUrl, DATABASE_POOL_MAX: '10',
        JWT_SECRET: crypto.randomBytes(32).toString('hex'), STORAGE_ROOT: storageDir,
        STORAGE_SIGNING_SECRET: crypto.randomBytes(32).toString('hex'), ADMIN_SYNC_TOKEN: crypto.randomBytes(32).toString('hex'),
        CORS_ORIGIN: 'http://127.0.0.1', AUTH_REGISTER_RATE_LIMIT_PER_HOUR: '100', MESSAGE_WRITE_RATE_LIMIT_PER_MINUTE: '5000',
        PASSWORD_RESET_DELIVERY: 'disabled',
      },
      stdio: ['ignore', 'pipe', 'pipe'],
    })
    api.stdout.on('data', chunk => log.write(chunk))
    api.stderr.on('data', chunk => log.write(chunk))
    const apiUrl = `http://127.0.0.1:${apiPort}`
    await waitFor(() => fetch(`${apiUrl}/ready`).then(res => res.ok), 'API', 60_000)

    const users = []
    for (const name of ['ana', 'beto']) {
      const stamp = Date.now()
      const reg = await call(`${apiUrl}/v1/auth/register`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email: `${name}_${stamp}@novvin.test`, password: `Legacy!2026_${name}`,
          displayName: name, username: `${name}${String(stamp).slice(-6)}` }),
      })
      if (!reg.json?.accessToken) throw new Error(`register ${name}: ${reg.status} ${JSON.stringify(reg.json)}`)
      users.push({ id: reg.json.user.id, token: reg.json.accessToken })
    }
    const [ana, beto] = users
    const created = await call(`${apiUrl}/v1/data/messages/chats`, {
      method: 'POST', headers: { Authorization: `Bearer ${ana.token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ participantId: beto.id }),
    })
    const chatId = created.json?.chat?.id || created.json?.id
    if (!chatId) throw new Error(`chat: ${created.status} ${JSON.stringify(created.json)}`)

    // A conversation from before the introduction policy: history from both people, no request row.
    await db.query('ALTER TABLE fallback_messages DISABLE TRIGGER trg_fallback_guard_introductory_message')
    await db.query(
      `INSERT INTO fallback_messages (id, chat_id, sender_id, content, content_type, created_at)
       SELECT gen_random_uuid(), $1, CASE WHEN g % 2 = 0 THEN $2 ELSE $3 END, 'histórico ' || g, 'text',
              NOW() - make_interval(secs => $4 - g)
       FROM generate_series(1, $4) g`,
      [chatId, ana.id, beto.id, legacyMessages],
    )
    await db.query('ALTER TABLE fallback_messages ENABLE TRIGGER trg_fallback_guard_introductory_message')
    await db.query('DELETE FROM fallback_message_requests WHERE chat_id = $1::uuid', [chatId])
    if (importedMessages > 0) {
      await db.query('CREATE SCHEMA IF NOT EXISTS supabase_import')
      await db.query('CREATE TABLE IF NOT EXISTS supabase_import.messages (id uuid, chat_id text, sender_id text, content text)')
      await db.query(
        `INSERT INTO supabase_import.messages
         SELECT gen_random_uuid(), gen_random_uuid()::text, gen_random_uuid()::text, 'importado ' || g
         FROM generate_series(1, $1) g`, [importedMessages])
    }
    await db.query('ANALYZE')
    await db.query('CREATE EXTENSION IF NOT EXISTS pg_stat_statements')
    await db.query('SELECT pg_stat_statements_reset()')

    const totals = []
    const persist = []
    const access = []
    const perSend = []
    const statuses = {}
    for (let i = 0; i < sends; i++) {
      if (i > 0 && sendGapMs > 0) await new Promise(resolve => setTimeout(resolve, sendGapMs))
      const sender = i % 2 === 0 ? ana : beto
      const res = await call(`${apiUrl}/v1/data/messages/chats/${chatId}/messages`, {
        method: 'POST', headers: { Authorization: `Bearer ${sender.token}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({ id: crypto.randomUUID(), content: `nuevo ${i}`, contentType: 'text' }),
      })
      statuses[res.status] = (statuses[res.status] || 0) + 1
      totals.push(res.ms)
      const match = /persist;dur=([\d.]+)/.exec(res.timing)
      if (match) persist.push(Number(match[1]))
      const accessMatch = /access;dur=([\d.]+)/.exec(res.timing)
      if (accessMatch) access.push(Number(accessMatch[1]))
      perSend.push({ sender: i % 2 === 0 ? 'ana' : 'beto', totalMs: +res.ms.toFixed(1), timing: res.timing })
    }
    // Let the last send's background fan-out finish before reading the statement profile.
    await new Promise(resolve => setTimeout(resolve, 3_000))
    const request = await db.query('SELECT status FROM fallback_message_requests WHERE chat_id = $1::uuid', [chatId])
    const hotspots = await db.query(
      `SELECT calls, round(total_exec_time::numeric, 1) AS total_ms, round(mean_exec_time::numeric, 2) AS mean_ms,
              left(regexp_replace(query, '\\s+', ' ', 'g'), 300) AS query
       FROM pg_stat_statements WHERE query NOT ILIKE '%pg_stat_statements%'
       ORDER BY total_exec_time DESC LIMIT 15`)
    await db.end()
    const report = {
      executedAt: new Date().toISOString(),
      repoRoot,
      legacyMessages,
      importedMessages,
      sends,
      statuses,
      firstSendMs: +totals[0].toFixed(1),
      total: stats(totals),
      persist: persist.length ? stats(persist) : null,
      access: access.length ? stats(access) : null,
      slowestSends: [...perSend].sort((a, b) => b.totalMs - a.totalMs).slice(0, 5),
      laterSendsTotal: totals.length > 1 ? stats(totals.slice(1)) : null,
      requestRowAfter: request.rows[0]?.status || null,
      databaseHotspots: hotspots.rows,
    }
    const serialized = JSON.stringify(report, null, 2)
    if (process.env.NOVVIN_REPORT_FILE) fs.writeFileSync(process.env.NOVVIN_REPORT_FILE, serialized)
    console.log(serialized)
  } finally {
    if (api) { api.kill('SIGTERM'); await new Promise(resolve => setTimeout(resolve, 500)) }
    log.end()
    if (pgStarted) spawnSync(path.join(dir, `pg_ctl${ext}`), ['-D', pgData, '-m', 'fast', 'stop'], { stdio: 'ignore' })
    try { fs.rmSync(workDir, { recursive: true, force: true }) } catch {}
  }
}

main().catch(error => { console.error('[legacy-chat] FAILED:', error); process.exit(1) })
