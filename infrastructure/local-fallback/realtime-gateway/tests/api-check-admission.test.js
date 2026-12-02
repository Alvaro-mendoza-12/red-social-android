const test = require('node:test')
const assert = require('node:assert/strict')
const { spawn } = require('node:child_process')
const http = require('node:http')
const net = require('node:net')
const path = require('node:path')
const jwt = require('jsonwebtoken')
const WebSocket = require('ws')

const secret = 'realtime-admission-jwt-secret-at-least-32-chars'
const issuer = 'conectate-local-fallback'
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer()
    srv.on('error', reject)
    srv.listen(0, '127.0.0.1', () => { const { port } = srv.address(); srv.close(() => resolve(port)) })
  })
}

// An identity API that answers one request at a time, like a saturated API
// after every client of a restarted gateway reconnects together. It records
// the highest number of requests the gateway kept open against it.
function startSerialIdentityApi(serviceMs) {
  const stats = { inFlight: 0, maxInFlight: 0, served: 0 }
  let chain = Promise.resolve()
  const server = http.createServer((req, res) => {
    stats.inFlight += 1
    stats.maxInFlight = Math.max(stats.maxInFlight, stats.inFlight)
    req.on('close', () => { stats.inFlight -= 1 })
    chain = chain.then(async () => {
      await sleep(serviceMs)
      if (res.destroyed) return
      const token = String(req.headers.authorization || '').replace(/^Bearer\s+/i, '')
      const payload = jwt.decode(token)
      stats.served += 1
      res.writeHead(200, { 'content-type': 'application/json' })
      res.end(JSON.stringify({ user: { id: payload.sub } }))
    })
  })
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve({ server, stats, port: server.address().port })))
}

async function startGateway(apiPort, extraEnv) {
  const port = await freePort()
  const child = spawn(process.execPath, [path.join(__dirname, '../src/server.js')], {
    env: {
      ...process.env,
      NODE_ENV: 'test',
      PORT: String(port),
      REALTIME_LISTEN_HOST: '127.0.0.1',
      JWT_SECRET: secret,
      JWT_ISSUER: issuer,
      REALTIME_INTERNAL_SECRET: 'realtime-admission-internal-secret-32-characters',
      LOCAL_FALLBACK_API_URL: `http://127.0.0.1:${apiPort}`,
      REALTIME_MAX_CONNECTIONS_PER_IP: '10000',
      ...extraEnv,
    },
    stdio: 'ignore',
  })
  for (let i = 0; i < 80; i++) {
    try { if ((await fetch(`http://127.0.0.1:${port}/health`)).ok) return { child, port } } catch {}
    await sleep(100)
  }
  child.kill()
  throw new Error('gateway did not start')
}

function connect(port) {
  return new Promise((resolve) => {
    const token = jwt.sign({ sub: `user-${Math.random().toString(36).slice(2)}` }, secret, {
      issuer, audience: 'conectate-clients', algorithm: 'HS256', expiresIn: '1h',
    })
    const ws = new WebSocket(`ws://127.0.0.1:${port}`, { headers: { Authorization: `Bearer ${token}` } })
    const timer = setTimeout(() => { ws.terminate(); resolve('client-timeout') }, 30_000)
    ws.on('message', (raw) => {
      if (JSON.parse(raw.toString()).type === 'connected') { clearTimeout(timer); resolve({ ws }) }
    })
    ws.on('close', (code, reason) => { clearTimeout(timer); resolve(`close ${code} ${reason}`) })
    ws.on('error', () => {})
  })
}

function tally(results) {
  const counts = {}
  for (const result of results) {
    const key = typeof result === 'string' ? result : 'connected'
    counts[key] = (counts[key] || 0) + 1
    if (result.ws) result.ws.terminate()
  }
  return counts
}

test('a reconnect storm waits for its turn instead of failing the identity deadline', async () => {
  const api = await startSerialIdentityApi(40)
  const gateway = await startGateway(api.port, { REALTIME_API_CHECK_CONCURRENCY: '4', REALTIME_API_CHECK_QUEUE_MS: '15000' })
  try {
    // 160 identity checks x 40 ms each need ~6.4 s, beyond the 5 s per-check deadline.
    const counts = tally(await Promise.all(Array.from({ length: 160 }, () => connect(gateway.port))))
    assert.deepEqual(counts, { connected: 160 })
    assert.ok(api.stats.maxInFlight <= 4, `the gateway kept ${api.stats.maxInFlight} identity checks open at once`)
  } finally {
    gateway.child.kill()
    api.server.close()
  }
})

test('a check that cannot get a turn in time is a temporary failure, as before', async () => {
  const api = await startSerialIdentityApi(400)
  const gateway = await startGateway(api.port, { REALTIME_API_CHECK_CONCURRENCY: '1', REALTIME_API_CHECK_QUEUE_MS: '300' })
  try {
    const started = Date.now()
    const counts = tally(await Promise.all(Array.from({ length: 6 }, () => connect(gateway.port))))
    assert.ok(counts.connected >= 1, JSON.stringify(counts))
    assert.ok((counts['close 1013 IDENTITY_CHECK_UNAVAILABLE'] || 0) >= 1, JSON.stringify(counts))
    assert.equal(counts['client-timeout'], undefined)
    assert.ok(Date.now() - started < 10_000)
    assert.ok(api.stats.maxInFlight <= 1)
  } finally {
    gateway.child.kill()
    api.server.close()
  }
})
