/**
 * Isolated loopback replica: an ephemeral PostgreSQL 17 cluster plus the realtime gateway, the API
 * and the signaling server, all bound to 127.0.0.1 on free ports with fresh random secrets.
 * Used by the contract and end-to-end checks. Never touches production or external services.
 */
import { spawn, spawnSync } from 'node:child_process'
import crypto from 'node:crypto'
import fs from 'node:fs'
import net from 'node:net'
import os from 'node:os'
import path from 'node:path'

export function resolvePgBin() {
  const ext = process.platform === 'win32' ? '.exe' : ''
  const candidates = [process.env.NOVVIN_PG_BIN, 'C:\\Program Files\\PostgreSQL\\17\\bin', '/usr/lib/postgresql/17/bin', '/usr/bin'].filter(Boolean)
  const dir = candidates.find((candidate) => fs.existsSync(path.join(candidate, `initdb${ext}`)))
  if (!dir) throw new Error('PostgreSQL binaries not found; set NOVVIN_PG_BIN')
  return { dir, ext }
}

export const freePort = () => new Promise((resolve, reject) => {
  const server = net.createServer()
  server.unref()
  server.on('error', reject)
  server.listen(0, '127.0.0.1', () => {
    const { port } = server.address()
    server.close(() => resolve(port))
  })
})

export async function waitFor(check, timeoutMs, label) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    try {
      if (await check()) return
    } catch {}
    await new Promise((resolve) => setTimeout(resolve, 250))
  }
  throw new Error(`${label} did not become ready`)
}

/**
 * Starts the replica. `apiEnv` adds or overrides API variables (rate limits, feature flags).
 * `productionRoles` (default) reproduces the production database layout and role; `databaseUrl`
 * is then the restricted runtime login and `adminUrl` the administrator of the same database.
 * Returns the URLs, secrets, a `pg` module bound to the API's dependencies, and `stop()`.
 */
export async function startIsolatedReplica({ repoRoot, apiEnv = {}, withSignaling = true, withAi = false, productionRoles = true, label = 'replica' }) {
  const { dir: pgBin, ext } = resolvePgBin()
  const workDir = fs.mkdtempSync(path.join(os.tmpdir(), `novvin-${label}-`))
  const pgData = path.join(workDir, 'pgdata')
  const storageRoot = path.join(workDir, 'storage')
  fs.mkdirSync(storageRoot, { recursive: true })
  const logFile = path.join(workDir, 'services.log')
  const logStream = fs.createWriteStream(logFile)
  const [pgPort, apiPort, realtimePort, signalingPort] = [await freePort(), await freePort(), await freePort(), await freePort()]
  const pgPass = crypto.randomBytes(12).toString('hex')
  const pwFile = path.join(workDir, 'pgpass.txt')
  fs.writeFileSync(pwFile, pgPass)
  const children = []
  let pgStarted = false
  const { default: pg } = await import(`file://${path.join(repoRoot, 'infrastructure/local-fallback/api/node_modules/pg/lib/index.js').replaceAll('\\', '/')}`)

  const stop = async () => {
    for (const child of children) child.kill()
    if (pgStarted) spawnSync(path.join(pgBin, `pg_ctl${ext}`), ['-D', pgData, 'stop', '-m', 'fast'], { stdio: 'ignore' })
    logStream.end()
  }

  try {
    const init = spawnSync(path.join(pgBin, `initdb${ext}`), ['-D', pgData, '-U', 'postgres', '--auth=scram-sha-256', `--pwfile=${pwFile}`, '-E', 'UTF8', '--no-locale'], { encoding: 'utf8' })
    if (init.status !== 0) throw new Error(`initdb failed: ${init.stderr}`)
    fs.appendFileSync(path.join(pgData, 'postgresql.conf'), `\nlisten_addresses = '127.0.0.1'\nport = ${pgPort}\nmax_connections = 120\n`)
    // stdio 'ignore' keeps the background postgres from holding this process's pipes on Windows.
    if (spawnSync(path.join(pgBin, `pg_ctl${ext}`), ['-D', pgData, '-l', path.join(workDir, 'postgres.log'), 'start'], { stdio: 'ignore' }).status !== 0) throw new Error('pg_ctl start failed')
    pgStarted = true
    const serverUrl = `postgresql://postgres:${pgPass}@127.0.0.1:${pgPort}/postgres`
    await waitFor(async () => { const pool = new pg.Pool({ connectionString: serverUrl }); try { await pool.query('SELECT 1'); return true } finally { await pool.end() } }, 20_000, 'PostgreSQL')
    const operationsDir = path.join(repoRoot, 'infrastructure/local-fallback/db/operations')
    const runAsAdmin = async (url, sql) => {
      const pool = new pg.Pool({ connectionString: url, max: 1 })
      try { await pool.query(sql) } finally { await pool.end() }
    }
    // Production layout (db/operations/README.md): dedicated `conectate_fallback` database, the API
    // logs in as the restricted `novvin_api` role, and the administrator installs operations 10 and
    // 15 before the API creates its tables, then 20, 22 and 16 (imported-row mutation capabilities
    // used by account deletion, post deletion and poll votes). Without them those paths fail.
    let adminUrl = serverUrl
    let databaseUrl = serverUrl
    let runtimePassword = null
    if (productionRoles) {
      await runAsAdmin(serverUrl, 'CREATE DATABASE conectate_fallback')
      adminUrl = `postgresql://postgres:${pgPass}@127.0.0.1:${pgPort}/conectate_fallback`
      runtimePassword = crypto.randomBytes(18).toString('hex')
      databaseUrl = `postgresql://novvin_api:${runtimePassword}@127.0.0.1:${pgPort}/conectate_fallback`
    }
    await runAsAdmin(adminUrl, fs.readFileSync(path.join(repoRoot, 'infrastructure/local-fallback/db/init/001_schema.sql'), 'utf8'))
    if (productionRoles) {
      await runAsAdmin(adminUrl, fs.readFileSync(path.join(operationsDir, '10-bootstrap-runtime-role.sql'), 'utf8'))
      await runAsAdmin(adminUrl, `ALTER ROLE novvin_api PASSWORD '${runtimePassword}'`)
      await runAsAdmin(adminUrl, fs.readFileSync(path.join(operationsDir, '15-runtime-import-read.sql'), 'utf8'))
    }

    const jwtSecret = crypto.randomBytes(32).toString('hex')
    const internalSecret = crypto.randomBytes(32).toString('hex')
    const adminSyncToken = crypto.randomBytes(32).toString('hex')
    const apiUrl = `http://127.0.0.1:${apiPort}`
    const realtimeUrl = `http://127.0.0.1:${realtimePort}`
    const signalingUrl = `http://127.0.0.1:${signalingPort}`
    const spawnService = (name, script, cwd, env) => {
      const child = spawn(process.execPath, [script], { cwd, env: { ...process.env, ...env }, stdio: ['ignore', 'pipe', 'pipe'] })
      child.stdout.on('data', (chunk) => logStream.write(`[${name}] ${chunk}`))
      child.stderr.on('data', (chunk) => logStream.write(`[${name}:err] ${chunk}`))
      children.push(child)
    }
    const realtimeDir = path.join(repoRoot, 'infrastructure/local-fallback/realtime-gateway')
    spawnService('realtime', path.join(realtimeDir, 'src/server.js'), realtimeDir, {
      NODE_ENV: 'test', PORT: String(realtimePort), REALTIME_LISTEN_HOST: '127.0.0.1', JWT_SECRET: jwtSecret,
      JWT_ISSUER: 'conectate-local-fallback', LOCAL_FALLBACK_API_URL: apiUrl, REALTIME_INTERNAL_SECRET: internalSecret,
    })
    await waitFor(async () => (await fetch(`${realtimeUrl}/health`)).ok, 15_000, 'realtime')
    // First-party AI service (semantic search ranking, thread summaries), as in production.
    let aiUrl = 'http://127.0.0.1:9'
    if (withAi) {
      const aiPort = await freePort()
      aiUrl = `http://127.0.0.1:${aiPort}`
      const aiDir = path.join(repoRoot, 'infrastructure/local-fallback/ai-chatbot')
      const aiData = path.join(workDir, 'ai-data')
      fs.mkdirSync(aiData, { recursive: true })
      spawnService('ai', path.join(aiDir, 'src/server.js'), aiDir, { NODE_ENV: 'test', PORT: String(aiPort), AI_DATA_DIR: aiData })
      await waitFor(async () => (await fetch(`${aiUrl}/health`)).ok, 180_000, 'AI service')
    }
    const apiDir = path.join(repoRoot, 'infrastructure/local-fallback/api')
    const fullApiEnv = {
      NODE_ENV: 'test', PORT: String(apiPort), DATABASE_URL: databaseUrl, DATABASE_POOL_MAX: '10', JWT_SECRET: jwtSecret,
      STORAGE_ROOT: storageRoot, STORAGE_SIGNING_SECRET: crypto.randomBytes(32).toString('hex'), PUBLIC_BASE_URL: apiUrl,
      REALTIME_INTERNAL_URL: realtimeUrl, REALTIME_INTERNAL_SECRET: internalSecret,
      SIGNALING_INTERNAL_URL: withSignaling ? signalingUrl : 'http://127.0.0.1:9', LIVE_INTERNAL_EVENTS_TOKEN: internalSecret,
      // The production web origin is trusted as in production, so web-session checks behave alike.
      ADMIN_SYNC_TOKEN: adminSyncToken, CORS_ORIGIN: 'http://127.0.0.1,https://novvinapp.com', AUTH_REGISTER_RATE_LIMIT_PER_HOUR: '100',
      PASSWORD_RESET_DELIVERY: 'disabled', AI_INTERNAL_URL: aiUrl,
      ...apiEnv,
    }
    spawnService('api', path.join(apiDir, 'src/server.js'), apiDir, fullApiEnv)
    await waitFor(async () => (await fetch(`${apiUrl}/ready`)).ok, 30_000, 'API')
    if (productionRoles) {
      for (const operation of ['20-storage-read-legacy.sql', '22-storage-import-trigger-guard.sql', '16-runtime-import-mutations.sql']) {
        await runAsAdmin(adminUrl, fs.readFileSync(path.join(operationsDir, operation), 'utf8'))
      }
    }
    if (withSignaling) {
      const signalingDir = path.join(repoRoot, 'signaling-server')
      spawnService('signaling', path.join(signalingDir, 'index.js'), signalingDir, {
        NODE_ENV: 'test', PORT: String(signalingPort), LOCAL_FALLBACK_API_URL: apiUrl, SIGNALING_ALLOWED_ORIGINS: 'http://127.0.0.1',
        SIGNALING_REDIS_REQUIRED: 'false', LIVE_INTERNAL_EVENTS_TOKEN: internalSecret, JWT_SECRET: jwtSecret,
      })
      await waitFor(async () => (await fetch(`${signalingUrl}/health`)).ok, 15_000, 'signaling')
    }
    return { pg, workDir, logFile, databaseUrl, adminUrl, apiUrl, realtimeUrl, signalingUrl, jwtSecret, internalSecret, adminSyncToken, storageRoot, apiEnv: fullApiEnv, stop }
  } catch (error) {
    await stop()
    error.message = `${error.message} (log: ${logFile})`
    throw error
  }
}
