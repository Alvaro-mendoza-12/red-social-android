#!/usr/bin/env node
/**
 * Android ↔ API route contract check (isolated loopback replica only).
 *
 * Extracts every `/v1/...` call written in the Android sources, boots the API on an ephemeral
 * PostgreSQL 17 cluster bound to 127.0.0.1, and sends each call with a valid session. A call
 * fails the contract when the API answers with its catch-all `{ error: 'NOT_FOUND', path }`,
 * which means no route exists for that method and path: the feature behind it cannot work.
 * Domain answers (400, 403, 404 with a specific code, 409...) prove the route exists.
 *
 * Calls whose method cannot be read from the source are tried with every method; the route
 * counts as served if any method reaches a handler. Path parameters become a fixed UUID.
 *
 * Environment: NOVVIN_REPO_ROOT (default: this checkout), NOVVIN_PG_BIN, NOVVIN_REPORT_FILE.
 * Never touches production, Ubuntu servers or external services.
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { startIsolatedReplica } from './isolated-replica.mjs'

const scriptDir = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(process.env.NOVVIN_REPO_ROOT || path.join(scriptDir, '../..'))
const androidRoot = path.join(repoRoot, 'app/src/main/java')
const PLACEHOLDER_ID = '00000000-0000-4000-8000-000000000001'
const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE']

export function extractAndroidCalls(sourceRoot) {
  const files = []
  const walk = (dir) => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name)
      if (entry.isDirectory()) walk(full)
      else if (entry.name.endsWith('.kt') || entry.name.endsWith('.java')) files.push(full)
    }
  }
  walk(sourceRoot)
  const calls = new Map()
  const literal = /"((?:[^"\\]|\\.|\$\{[^}]*\})*)"/g
  for (const file of files) {
    const text = fs.readFileSync(file, 'utf8')
    let match
    while ((match = literal.exec(text))) {
      // Keep the service prefix (`/rest/v1`, `/storage/v1`) in front of the version segment.
      const prefixed = /(?:\/(?:rest|storage|auth|functions|realtime))?\/v1\//.exec(match[1])
      if (!prefixed) continue
      let route = match[1].slice(prefixed.index).split('?')[0]
      route = route.replace(/\$\{[^}]*\}/g, ':p').replace(/\$[A-Za-z_][A-Za-z0-9_]*/g, ':p')
      // A trailing interpolation glued to a segment is a query or suffix helper, not a segment.
      if (route.endsWith(':p') && !route.endsWith('/:p')) route = route.slice(0, -2)
      route = route.replace(/\/+$/, '')
      // Storage object paths are generic (`/v1/<bucket>/<object>`) and served by the storage layer.
      if (/^\/v1(\/:p)*(\/:p\.[a-z]+)?$/.test(route)) continue
      // Regular expressions that recognise storage URLs are not calls.
      if (/[()|+*\\[]/.test(route)) continue
      const before = text.slice(Math.max(0, match.index - 160), match.index)
      const found = [...before.matchAll(/\.(get|post|put|patch|delete)\s*\(|HttpMethod\.(Get|Post|Put|Patch|Delete)\b|"(GET|POST|PUT|PATCH|DELETE)"/g)].at(-1)
      const method = found ? (found[1] || found[2] || found[3]).toUpperCase() : 'ANY'
      const key = `${method} ${route}`
      if (!calls.has(key)) {
        const line = text.slice(0, match.index).split('\n').length
        calls.set(key, { method, route, where: `${path.relative(sourceRoot, file).replaceAll('\\', '/')}:${line}` })
      }
    }
  }
  return [...calls.values()].sort((a, b) => a.route.localeCompare(b.route) || a.method.localeCompare(b.method))
}

async function request(url, { method = 'GET', token, body } = {}) {
  const headers = { Accept: 'application/json' }
  if (token) headers.Authorization = `Bearer ${token}`
  if (method !== 'GET' && method !== 'DELETE') headers['Content-Type'] = 'application/json'
  const response = await fetch(url, { method, headers, body: method === 'GET' || method === 'DELETE' ? undefined : JSON.stringify(body ?? {}) })
  const text = await response.text()
  let json = null
  try { json = JSON.parse(text) } catch {}
  return { status: response.status, json }
}

// No handler: the API catch-all, an unknown PostgREST-compatible function (PGRST202), or an unknown
// compatible table (a bare NOT_FOUND without the catch-all's `path`).
const isMissing = (route, result) => result.status === 404 && (
  (result.json?.error === 'NOT_FOUND' && (typeof result.json?.path === 'string' || /^\/rest\/v1\/[A-Za-z_]+$/.test(route))) ||
  result.json?.code === 'PGRST202')

/** Server route patterns written in the API sources, for calls whose path holds a fixed word. */
export function extractServerRoutes(apiSourceRoot) {
  const routes = []
  for (const name of fs.readdirSync(apiSourceRoot)) {
    if (!name.endsWith('.js')) continue
    const text = fs.readFileSync(path.join(apiSourceRoot, name), 'utf8')
    for (const m of text.matchAll(/\.(get|post|put|patch|delete|all)\(\s*\[?\s*['"`]((?:\/rest|\/storage)?\/v1\/[^'"`]*)['"`]/g)) {
      routes.push({ method: m[1].toUpperCase(), segments: m[2].split('?')[0].replace(/\/+$/, '').split('/') })
    }
  }
  return routes
}

const segmentsMatch = (client, server) => client.length === server.length &&
  client.every((segment, i) => segment === server[i] || segment === ':p' || server[i].startsWith(':') || server[i] === '*')

/**
 * Calls reviewed by hand that are expected to have no route: each entry says why. A new unmatched
 * call fails the check until it is fixed or reviewed and listed here.
 */
function loadReviewedExceptions() {
  const file = path.join(scriptDir, 'android-route-contract-exceptions.json')
  if (!fs.existsSync(file)) return new Map()
  return new Map(JSON.parse(fs.readFileSync(file, 'utf8')).exceptions.map((entry) => [`${entry.method} ${entry.route}`, entry.reason]))
}

async function main() {
  const calls = extractAndroidCalls(androidRoot)
  const serverRoutes = extractServerRoutes(path.join(repoRoot, 'infrastructure/local-fallback/api/src'))
  const reviewed = loadReviewedExceptions()
  const replica = await startIsolatedReplica({
    repoRoot,
    withSignaling: false,
    label: 'routes',
    apiEnv: { MESSAGE_WRITE_RATE_LIMIT_PER_MINUTE: '100000', SOCIAL_WRITE_RATE_LIMIT_PER_MINUTE: '100000' },
  })
  const { apiUrl } = replica
  try {
    let counter = 0
    const freshSession = async () => {
      counter += 1
      const stamp = `${Date.now().toString(36)}${counter}`
      const registered = await request(`${apiUrl}/v1/auth/register`, {
        method: 'POST',
        body: { email: `routes_${stamp}@novvin.test`, password: `RoutesPass!2026_${stamp}`, displayName: `Routes ${counter}`, username: `routes${stamp}` },
      })
      if (!registered.json?.accessToken) throw new Error(`register failed: ${registered.status} ${JSON.stringify(registered.json)}`)
      return registered.json.accessToken
    }
    // Registration is limited per IP (at most 100 per hour), so sessions are made up front and a
    // new one is taken only when a probed call ended the current one (logout, account deletion).
    const spare = []
    for (let i = 0; i < 40; i += 1) spare.push(await freshSession())
    const nextSession = () => {
      if (!spare.length) throw new Error('ran out of spare sessions')
      return spare.pop()
    }
    let token = nextSession()

    const rows = []
    for (const call of calls) {
      const url = apiUrl + call.route.replaceAll(':p', PLACEHOLDER_ID)
      const methods = call.method === 'ANY' ? METHODS : [call.method]
      const attempts = []
      let served = false
      for (const method of methods) {
        let result = await request(url, { method, token })
        if (result.status === 401) {
          token = nextSession()
          result = await request(url, { method, token })
        }
        attempts.push(`${method}:${result.status}${result.json?.error ? `:${result.json.error}` : ''}`)
        if (!isMissing(call.route, result)) { served = true; break }
      }
      // A placeholder may stand for a fixed word (`chats`, `groups`, `presentation`); then the
      // probe with a UUID misses even though a route exists. Those calls are matched against the
      // route patterns in the API sources instead, and reported as matched statically.
      let staticMatch = null
      if (!served && call.route.includes(':p')) {
        const segments = call.route.split('/')
        staticMatch = serverRoutes.find((route) => (call.method === 'ANY' || route.method === call.method || route.method === 'ALL') && segmentsMatch(segments, route.segments))
        if (staticMatch) served = true
      }
      rows.push({ ...call, served, attempts, staticMatch: staticMatch ? staticMatch.segments.join('/') : undefined })
    }
    const unmatched = rows.filter((row) => !row.served)
    const missing = unmatched.filter((row) => !reviewed.has(`${row.method} ${row.route}`))
    const report = {
      generatedAt: new Date().toISOString(), repoRoot, calls: rows.length, served: rows.length - unmatched.length,
      matchedStatically: rows.filter((row) => row.staticMatch).map(({ method, route, staticMatch }) => ({ method, route, staticMatch })),
      reviewedExceptions: unmatched.filter((row) => reviewed.has(`${row.method} ${row.route}`))
        .map(({ method, route, where }) => ({ method, route, where, reason: reviewed.get(`${method} ${route}`) })),
      staleExceptions: [...reviewed.keys()].filter((key) => !unmatched.some((row) => `${row.method} ${row.route}` === key)),
      missing,
    }
    const serialized = JSON.stringify(report, null, 2)
    if (process.env.NOVVIN_REPORT_FILE) fs.writeFileSync(process.env.NOVVIN_REPORT_FILE, serialized)
    console.log(serialized)
    process.exitCode = missing.length ? 1 : 0
  } finally {
    await replica.stop()
    console.error(`[routes] services log: ${replica.logFile}`)
  }
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().catch((error) => { console.error(error); process.exitCode = 2 })
}
