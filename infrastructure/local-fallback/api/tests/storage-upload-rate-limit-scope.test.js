const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')

const source = fs.readFileSync(path.join(__dirname, '..', 'src', 'server.js'), 'utf8')

function limiterBlock(scope) {
  // Bound the block around this scope only: the nearest limiter call before it
  // and the first closing `}))` after it, never a span over several limiters.
  const at = source.indexOf(`scope: '${scope}',`)
  assert.ok(at >= 0, `limiter ${scope} must exist`)
  const start = source.lastIndexOf('createDistributedRateLimitMiddleware({', at)
  const end = source.indexOf('}))', at)
  assert.ok(start >= 0 && end > at, `limiter ${scope} must be a complete call`)
  return source.slice(start, end + 3)
}

function methodsOf(block) {
  const match = /methods:\s*\[([^\]]*)\]/.exec(block)
  assert.ok(match, 'limiter must declare its methods')
  return match[1].split(',').map((m) => m.trim().replace(/['"]/g, '')).filter(Boolean)
}

test('creating an upload is limited per IP, but TUS chunks are not counted as new uploads', () => {
  const methods = methodsOf(limiterBlock('storage:upload'))
  for (const method of ['POST', 'PUT', 'DELETE']) assert.ok(methods.includes(method), `${method} must stay limited`)
  // Android sends 6 MiB chunks: a 500 MB video is 84 PATCH requests of one upload.
  assert.ok(!methods.includes('PATCH'), 'PATCH chunks must not consume the per-upload budget')
})

test('TUS chunks keep their own, larger per-IP budget on the resumable route only', () => {
  const block = limiterBlock('storage:upload-chunk')
  assert.deepEqual(methodsOf(block), ['PATCH'])
  assert.match(source, /app\.use\('\/storage\/v1\/upload\/resumable',\s*createDistributedRateLimitMiddleware\(\{[\s\S]*?scope:\s*'storage:upload-chunk'/)
  assert.match(block, /STORAGE_UPLOAD_CHUNK_RATE_LIMIT_PER_10_MINUTES,\s*1200,\s*100,\s*20000/)
  // Same public code, so Android needs no change to recognise the limit.
  assert.match(block, /code:\s*'STORAGE_UPLOAD_RATE_LIMITED'/)
  assert.match(block, /key:\s*authIpKey/)
})
