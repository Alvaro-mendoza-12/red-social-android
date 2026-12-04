#!/usr/bin/env node
/**
 * Read-only public smoke check of the Novvin production surface.
 *
 * Sends a few unauthenticated requests (no load) and reports pass/fail per check:
 * health and readiness, Socket.IO entry points, protected routes (401), the
 * generic login denial (one request with an e-mail under example.invalid),
 * retired routes (404), internal paths not exposed, storage and REST denials,
 * CORS allow-list, security headers, the public web, legal pages, Digital Asset
 * Links and App Link browser fallbacks.
 *
 *   node tools/loadtest/public-production-smoke.mjs [--api https://…] [--web https://…]
 *   NOVVIN_EXPECT_CAPABILITIES=25  (optional exact capability count)
 *   NOVVIN_EXPECT_RELEASE=novvin-api-329  (optional release prefix)
 *
 * Exit code 0 only when every check passes. It never sends credentials.
 */
const args = Object.fromEntries(process.argv.slice(2).reduce((acc, value, index, list) => {
  if (value.startsWith('--')) acc.push([value.slice(2), list[index + 1]])
  return acc
}, []))
const API = String(args.api || process.env.NOVVIN_API_URL || 'https://conectate.tail9b267c.ts.net').replace(/\/+$/, '')
const WEB = String(args.web || process.env.NOVVIN_WEB_URL || 'https://novvinapp.com').replace(/\/+$/, '')
const ZERO = '00000000-0000-4000-8000-000000000000'
const results = []

async function request(url, options = {}) {
  const started = performance.now()
  try {
    const res = await fetch(url, { redirect: options.redirect || 'manual', signal: AbortSignal.timeout(20_000), ...options })
    const text = await res.text()
    let json = null
    try { json = JSON.parse(text) } catch {}
    return { status: res.status, headers: res.headers, text, json, ms: Math.round(performance.now() - started), url: res.url }
  } catch (error) {
    return { status: 0, headers: new Headers(), text: '', json: null, ms: Math.round(performance.now() - started), error: error.message }
  }
}

function check(name, pass, detail) {
  results.push({ name, pass: Boolean(pass), detail })
}

async function run() {
  const health = await request(`${API}/health`)
  check('api /health 200', health.status === 200 && health.json?.ok === true, { status: health.status, ms: health.ms })
  check('push notifications configured', health.json?.pushNotifications?.configured === true, health.json?.pushNotifications || null)

  const ready = await request(`${API}/ready`)
  const capabilities = ready.json?.capabilities || {}
  const capabilityNames = Array.isArray(capabilities) ? capabilities.map(String) : Object.keys(capabilities)
  const expectedCount = process.env.NOVVIN_EXPECT_CAPABILITIES ? Number(process.env.NOVVIN_EXPECT_CAPABILITIES) : null
  const expectedRelease = process.env.NOVVIN_EXPECT_RELEASE || null
  check('api /ready ok', ready.status === 200 && ready.json?.ok === true, { status: ready.status, release: ready.json?.release || null })
  check('readiness capabilities', expectedCount === null ? capabilityNames.length > 0 : capabilityNames.length === expectedCount,
    { count: capabilityNames.length, expected: expectedCount })
  check('no retired capability', !capabilityNames.some((name) => /capy/i.test(name)), { capy: capabilityNames.filter((name) => /capy/i.test(name)) })
  if (expectedRelease) check('release marker', String(ready.json?.release?.release || '').startsWith(expectedRelease), ready.json?.release || null)

  const realtime = await request(`${API}/realtime/health`)
  check('realtime gateway /realtime/health 200', realtime.status === 200, { status: realtime.status })
  for (const prefix of ['/socket.io/', '/call/socket.io/', '/live/socket.io/']) {
    const handshake = await request(`${API}${prefix}?EIO=4&transport=polling`)
    check(`socket.io handshake ${prefix}`, handshake.status === 200 && /"sid"/.test(handshake.text), { status: handshake.status })
  }

  for (const path of ['/turn-credentials', '/v1/data/feed', '/v1/data/messages/shared-content/capabilities',
    `/v1/data/messages/chats/${ZERO}/messages/${ZERO}/shared-content`, '/rest/v1/messages?select=*&limit=1',
    '/rest/v1/profiles?select=email&limit=1']) {
    const res = await request(`${API}${path}`)
    check(`protected ${path} → 401`, res.status === 401, { status: res.status })
  }

  const login = await request(`${API}/v1/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: `public-smoke-${Date.now()}@example.invalid`, password: 'Not-A-Real-Password-1' }),
  })
  check('login: unknown e-mail gets the generic denial', login.status === 401 && login.json?.error === 'INVALID_CREDENTIALS' &&
    !/Ã|Â/.test(login.json?.message || ''), { status: login.status, error: login.json?.error || null })

  for (const path of ['/v1/games/capy-battle/time', '/v1/games/capy-battle/profile', `/v1/auth/app-sso/status/${ZERO}`,
    '/v1/data/messages/agreements/capabilities', '/v1/experimental/purpose']) {
    const res = await request(`${API}${path}`)
    check(`retired ${path} → 404`, res.status === 404 && res.json?.error === 'NOT_FOUND', { status: res.status, error: res.json?.error || null })
  }

  for (const path of ['/internal/metrics', '/realtime/internal/publish', '/realtime/metrics', '/metrics', '/.env', '/.git/HEAD', '/package.json']) {
    const res = await request(`${API}${path}`, { headers: { Authorization: 'Bearer public-smoke' } })
    check(`not exposed ${path}`, res.status === 404, { status: res.status })
  }

  for (const path of [`/storage/v1/object/public/report-evidence/${ZERO}/x.png`, '/storage/v1/object/list/chat-media', '/storage/v1/bucket']) {
    const res = await request(`${API}${path}`)
    check(`storage denial ${path}`, res.status === 404 || res.status === 401, { status: res.status })
  }

  const allowed = await request(`${API}/health`, { headers: { Origin: WEB } })
  check('CORS allows the web origin', allowed.headers.get('access-control-allow-origin') === WEB, { origin: allowed.headers.get('access-control-allow-origin') })
  for (const origin of ['https://evil.example', 'null', `${WEB}.evil.example`]) {
    const res = await request(`${API}/health`, { headers: { Origin: origin } })
    check(`CORS rejects ${origin}`, !res.headers.get('access-control-allow-origin'), { origin: res.headers.get('access-control-allow-origin') })
  }

  for (const [label, base] of [['api', API], ['web', WEB]]) {
    const res = await request(`${base}/`)
    const headers = Object.fromEntries(['strict-transport-security', 'content-security-policy', 'x-content-type-options', 'x-frame-options', 'referrer-policy']
      .map((name) => [name, res.headers.get(name)]))
    check(`${label} security headers`, Object.values(headers).every(Boolean) && headers['x-content-type-options'] === 'nosniff', headers)
  }

  for (const path of ['/', '/privacidad', '/eliminar-cuenta', '/robots.txt', '/sitemap.xml']) {
    const res = await request(`${WEB}${path}`)
    check(`web ${path} 200`, res.status === 200, { status: res.status })
  }
  for (const host of [WEB, WEB.replace('://', '://www.')]) {
    const res = await request(`${host}/.well-known/assetlinks.json`)
    const statements = Array.isArray(res.json) ? res.json : []
    const ok = statements.some((entry) => entry?.target?.package_name === 'conectate.com' &&
      (entry?.relation || []).includes('delegate_permission/common.handle_all_urls') &&
      (entry?.target?.sha256_cert_fingerprints || []).length > 0)
    check(`assetlinks ${host}`, res.status === 200 && ok && !res.headers.get('location'), { status: res.status })
  }
  for (const path of ['/app/feed', '/u/public-smoke', `/post/${ZERO}`, '/voice/public-smoke', '/group/public-smoke',
    '/community/public-smoke', '/app/reels/public-smoke', '/app/live/public-smoke']) {
    const res = await request(`${WEB}${path}`, { redirect: 'follow' })
    check(`app link browser fallback ${path}`, res.status === 200 && /<title>[^<]*Novvin/i.test(res.text), { status: res.status, url: res.url })
  }

  const failed = results.filter((entry) => !entry.pass)
  console.log(JSON.stringify({ api: API, web: WEB, checkedAt: new Date().toISOString(), total: results.length,
    passed: results.length - failed.length, failed: failed.map(({ name, detail }) => ({ name, detail })) }, null, 2))
  if (process.env.NOVVIN_SMOKE_VERBOSE === '1') for (const entry of results) console.error(`${entry.pass ? 'ok  ' : 'FAIL'} ${entry.name}`)
  process.exitCode = failed.length ? 1 : 0
}

run().catch((error) => { console.error(error); process.exitCode = 2 })
