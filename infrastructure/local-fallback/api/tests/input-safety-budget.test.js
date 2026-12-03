const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')

// server.js starts the API when required, so load exactly the deployed
// inspectInputSafety (and its budget constant) from the source text.
const source = fs.readFileSync(path.join(__dirname, '..', 'src', 'server.js'), 'utf8')
function extractInspector() {
  const start = source.indexOf('function inspectInputSafety(')
  assert.ok(start >= 0, 'inspectInputSafety must exist')
  let depth = 0
  // The default parameter `budget = { … }` has braces too; the body starts after `) {`.
  let end = source.indexOf(') {', start) + 2
  for (; end < source.length; end += 1) {
    if (source[end] === '{') depth += 1
    if (source[end] === '}') { depth -= 1; if (depth === 0) break }
  }
  const constant = /const INPUT_SAFETY_NODE_BUDGET = [0-9_]+/.exec(source)?.[0] || ''
  const context = {}
  vm.runInNewContext(`${constant}\n${source.slice(start, end + 1)}\nthis.inspect = inspectInputSafety`, context)
  return context.inspect
}
const inspect = extractInspector()

test('a NUL byte after more than 5,000 array items is still rejected', () => {
  const body = { padding: Array.from({ length: 5_001 }, () => 0), content: 'a\u0000b' }
  assert.equal(inspect(body), 'INVALID_NULL_BYTE')
})

test('a NUL byte in a key after many keys is still rejected', () => {
  const body = {}
  for (let i = 0; i < 6_000; i += 1) body[`k${i}`] = i
  body['bad\u0000key'] = 1
  assert.equal(inspect(body), 'INVALID_NULL_BYTE')
})

test('a large legitimate payload (any 1 MB JSON body) is accepted', () => {
  // 1 MB of `0,` is ~500,000 nodes: the most express.json({ limit: '1mb' }) can hold.
  const rows = Array.from({ length: 50_000 }, (_, i) => ({ id: `row-${i}`, value: i, read: true }))
  const started = process.hrtime.bigint()
  assert.equal(inspect({ rows }), null)
  assert.equal(inspect(Array.from({ length: 500_000 }, () => 0)), null)
  assert.ok(Number(process.hrtime.bigint() - started) / 1e6 < 2_000, 'inspection stays cheap')
})

test('exhausting the node budget rejects instead of approving unexamined input', () => {
  assert.equal(inspect(Array.from({ length: 1_000_001 }, () => 0)), 'PAYLOAD_TOO_COMPLEX')
})

test('nesting depth is still bounded', () => {
  // Depth is checked on entry to every value, the innermost primitive included:
  // 47 wrappers put `v` at depth 48 (allowed), one more puts it at 49 (rejected).
  let nested = { v: 1 }
  for (let i = 0; i < 47; i += 1) nested = { nested }
  assert.equal(inspect(nested), null)
  assert.equal(inspect({ nested }), 'PAYLOAD_TOO_DEEPLY_NESTED')
})
