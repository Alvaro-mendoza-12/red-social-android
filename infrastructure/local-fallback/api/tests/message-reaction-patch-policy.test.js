const test = require('node:test')
const assert = require('node:assert/strict')
const { _test } = require('../src/postgrest-compat-routes')

const actor = '11111111-1111-4111-8111-111111111111'
const peer = '22222222-2222-4222-8222-222222222222'
const identity = { ids: new Set([actor]), values: [actor], preferredUserId: actor }
// A member of the shared chat: the chat lookup finds it, compatibility rows are empty.
const memberPool = {
  async query(sql) {
    return String(sql).includes('fallback_compat_rows') ? { rows: [] } : { rows: [{ chat_id: 'shared' }] }
  },
}

test('a chat member cannot rewrite the reaction map of a message through generic PATCH', async () => {
  const forged = { reactions: { '👍': [peer] } }
  const peerMessage = { id: 'm1', chat_id: 'shared', sender_id: peer }
  const ownMessage = { id: 'm2', chat_id: 'shared', sender_id: actor }
  assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, peerMessage, forged, 'patch'), false)
  assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, peerMessage, { reactions: {} }, 'patch'), false)
  // Being the sender does not allow attributing reactions to other people either.
  assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, ownMessage, forged, 'patch'), false)
})

test('receipts on a peer message and edits of an own message are still allowed', async () => {
  const peerMessage = { id: 'm1', chat_id: 'shared', sender_id: peer }
  const ownMessage = { id: 'm2', chat_id: 'shared', sender_id: actor }
  assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, peerMessage, { read_at: new Date().toISOString() }, 'patch'), true)
  assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, ownMessage, { content: 'editado' }, 'patch'), true)
})
