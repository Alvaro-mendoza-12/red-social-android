const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const http = require('node:http')
const os = require('node:os')
const path = require('node:path')

const storageRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'novvin-multipart-limit-'))
process.env.STORAGE_ROOT = storageRoot

const express = require('express')
const multer = require('multer')
const {
  allowedBuckets,
  createBucketAwareMultipartStorage,
  multipartFileByteLimit,
} = require('../src/storage-routes')

const MIB = 1024 * 1024

function startApp({ limit }) {
  const directory = fs.mkdtempSync(path.join(storageRoot, 'case-'))
  const calls = { directory: 0 }
  const storage = createBucketAwareMultipartStorage({
    directory: () => { calls.directory += 1; return directory },
    byteLimit: () => limit,
  })
  const app = express()
  app.post('/upload', multer({ storage, limits: { files: 1, fields: 4 } }).single('file'), (req, res) => {
    res.json({ size: req.file.size, path: req.file.path, bucket: req.body.bucket })
  })
  app.use((error, _req, res, _next) => res.status(error.status || 500).json({ error: error.message }))
  return new Promise((resolve) => {
    const server = app.listen(0, '127.0.0.1', () => resolve({ server, directory, calls, port: server.address().port }))
  })
}

function form(bytes) {
  const body = new FormData()
  body.set('bucket', 'group-audio')
  body.set('file', new Blob([Buffer.alloc(bytes, 0x41)], { type: 'audio/mpeg' }), 'clip.mp3')
  return body
}

// Sends a multipart body with chunked transfer encoding: no Content-Length,
// so the engine cannot decide from the headers and must cut the stream.
function postChunked(port, fileBytes) {
  const boundary = 'novvinlimit'
  return new Promise((resolve, reject) => {
    const req = http.request({
      host: '127.0.0.1', port, path: '/upload', method: 'POST',
      headers: { 'content-type': `multipart/form-data; boundary=${boundary}`, 'transfer-encoding': 'chunked' },
    }, (res) => {
      let text = ''
      res.setEncoding('utf8')
      res.on('data', (chunk) => { text += chunk })
      res.on('end', () => resolve({ status: res.statusCode, body: JSON.parse(text) }))
    })
    req.on('error', reject)
    req.write(`--${boundary}\r\nContent-Disposition: form-data; name="bucket"\r\n\r\ngroup-audio\r\n`)
    req.write(`--${boundary}\r\nContent-Disposition: form-data; name="file"; filename="clip.mp3"\r\nContent-Type: audio/mpeg\r\n\r\n`)
    const piece = Buffer.alloc(16 * 1024, 0x42)
    for (let sent = 0; sent < fileBytes; sent += piece.length) req.write(piece)
    req.end(`\r\n--${boundary}--\r\n`)
  })
}

test.after(() => fs.rmSync(storageRoot, { recursive: true, force: true }))

test('a declared length already over the bucket limit is rejected before any temp file is opened', async () => {
  const { server, directory, calls, port } = await startApp({ limit: 1024 })
  try {
    const res = await fetch(`http://127.0.0.1:${port}/upload`, { method: 'POST', body: form(256 * 1024) })
    assert.equal(res.status, 413)
    assert.deepEqual(await res.json(), { error: 'UPLOAD_TOO_LARGE' })
    assert.equal(calls.directory, 0, 'the engine must not resolve a temp destination')
    assert.deepEqual(fs.readdirSync(directory), [])
  } finally {
    server.close()
  }
})

test('an unknown length stops writing at the bucket limit and leaves no partial file', async () => {
  const { server, directory, calls, port } = await startApp({ limit: 64 * 1024 })
  try {
    const res = await postChunked(port, 2 * MIB)
    assert.equal(res.status, 413)
    assert.deepEqual(res.body, { error: 'UPLOAD_TOO_LARGE' })
    assert.equal(calls.directory, 1)
    assert.deepEqual(fs.readdirSync(directory), [])
  } finally {
    server.close()
  }
})

test('a file within the bucket limit is stored whole, as diskStorage did', async () => {
  const { server, directory, port } = await startApp({ limit: 512 * 1024 })
  try {
    const res = await fetch(`http://127.0.0.1:${port}/upload`, { method: 'POST', body: form(100 * 1024) })
    assert.equal(res.status, 200)
    const json = await res.json()
    assert.equal(json.size, 100 * 1024)
    assert.equal(json.bucket, 'group-audio')
    assert.equal(path.dirname(json.path), directory)
    assert.equal(fs.statSync(json.path).size, 100 * 1024)
  } finally {
    server.close()
  }
})

test('the file limit follows the bucket parsed before the file and falls back to the flat ceiling otherwise', () => {
  assert.ok(allowedBuckets.has('group-audio'))
  assert.ok(allowedBuckets.has('avatars'))
  const flat = multipartFileByteLimit({ body: {} })
  assert.equal(multipartFileByteLimit({ body: { bucket: 'group-audio' } }), Math.min(flat, 20 * MIB))
  assert.equal(multipartFileByteLimit({ body: { bucket: 'avatars' } }), Math.min(flat, 50 * MIB))
  assert.equal(multipartFileByteLimit({ body: { bucket: 'not-a-bucket' } }), flat)
  assert.equal(multipartFileByteLimit({}), flat)
})

test('removing a stored file tolerates one that is already gone', async () => {
  const storage = createBucketAwareMultipartStorage({ directory: () => storageRoot, byteLimit: () => 1024 })
  const missing = path.join(storageRoot, 'already-removed')
  await new Promise((resolve, reject) => storage._removeFile({}, { path: missing }, (error) => (error ? reject(error) : resolve())))
  await new Promise((resolve, reject) => storage._removeFile({}, {}, (error) => (error ? reject(error) : resolve())))
})
