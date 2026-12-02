const test = require('node:test')
const assert = require('node:assert/strict')
const jwt = require('jsonwebtoken')
const WebSocket = require('ws')

process.env.NODE_ENV = 'test'
process.env.JWT_SECRET = 'realtime-stale-auth-jwt-secret-at-least-32-chars'
process.env.JWT_ISSUER = 'conectate-local-fallback'
process.env.REALTIME_INTERNAL_SECRET = 'realtime-stale-auth-internal-secret-32-characters'
process.env.LOCAL_FALLBACK_API_URL = 'http://api.invalid'

global.fetch = async (url) => {
  if (String(url).endsWith('/v1/auth/me')) return { ok: true, status: 200, json: async () => ({ user: { id: 'user-stale' } }) }
  return { ok: true, status: 200, json: async () => ({}) }
}

const { broadcast, server, wss } = require('../src/server')

let wsUrl
test.before(async () => {
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  wsUrl = `ws://127.0.0.1:${server.address().port}`
})
test.after(async () => {
  for (const client of wss.clients) client.terminate()
  await new Promise((resolve) => server.close(resolve))
})

async function connectedPair() {
  const token = jwt.sign({ sub: 'user-stale', sid: `session-${Math.random()}` }, process.env.JWT_SECRET, {
    issuer: process.env.JWT_ISSUER, audience: 'conectate-clients', expiresIn: '1h',
  })
  const socket = new WebSocket(wsUrl, { headers: { Authorization: `Bearer ${token}` } })
  const received = []
  socket.on('message', (raw) => received.push(JSON.parse(raw.toString())))
  await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('not connected')), 4_000)
    socket.on('message', (raw) => { if (JSON.parse(raw.toString()).type === 'connected') { clearTimeout(timer); resolve() } })
  })
  const serverSocket = [...wss.clients].find((client) => client._authenticated && !client._claimedByTest)
  serverSocket._claimedByTest = true
  return { socket, serverSocket, received }
}

function closeOf(socket) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('socket did not close')), 4_000)
    socket.once('close', (code, reason) => { clearTimeout(timer); resolve({ code, reason: reason.toString() }) })
  })
}

test('a late re-check with a valid token closes as temporary, not as a rejected credential', async () => {
  const { socket, serverSocket } = await connectedPair()
  serverSocket._validatedUntil = Date.now() - 1 // the periodic re-check has not completed in time
  const closed = closeOf(socket)
  socket.send(JSON.stringify({ type: 'subscribe', channel: 'feed:live' }))
  // Android stops reconnecting on 4401 SESSION_EXPIRED; 1013 makes it retry with the same credential.
  assert.deepEqual(await closed, { code: 1013, reason: 'REVALIDATION_UNAVAILABLE' })
})

test('an expired token past the window is still a rejected credential', async () => {
  const { socket, serverSocket } = await connectedPair()
  serverSocket._validatedUntil = Date.now() - 1
  serverSocket._tokenExpiresAt = Date.now() - 1
  const closed = closeOf(socket)
  socket.send(JSON.stringify({ type: 'subscribe', channel: 'feed:live' }))
  assert.deepEqual(await closed, { code: 4401, reason: 'SESSION_EXPIRED' })
})

test('no event is delivered under stale authorization; the socket closes so the client resynchronises', async () => {
  const { socket, serverSocket, received } = await connectedPair()
  serverSocket._validatedUntil = Date.now() - 1
  const closed = closeOf(socket)
  broadcast('user:user-stale', { event: 'message', body: 'must-not-arrive' })
  assert.deepEqual(await closed, { code: 1013, reason: 'REVALIDATION_UNAVAILABLE' })
  assert.equal(received.some((message) => message.type === 'event'), false)
})
