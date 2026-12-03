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

test('a sender cannot rewrite the media, date or origin of a sent message', async () => {
  const ownMessage = { id: 'm2', chat_id: 'shared', sender_id: actor, deleted_by: [] }
  for (const patch of [
    { content_type: 'image', media_url: 'https://example.invalid/x.png' },
    { media_url: '/storage/v1/object/public/chat-media/other/unscanned.bin' },
    { created_at: '2020-01-01T00:00:00.000Z' },
    { reply_to_id: 'm9' },
    { is_forwarded: true, forwarded_from_user_id: peer },
    { content: 'editado', media_url: 'https://example.invalid/x.png' },
  ]) assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, ownMessage, patch, 'patch'), false, JSON.stringify(patch))
})

test('a sender can still edit, recall for everyone, hide for themselves and delete', async () => {
  const ownMessage = { id: 'm2', chat_id: 'shared', sender_id: actor, deleted_by: [] }
  const now = new Date().toISOString()
  for (const patch of [
    { content: 'editado', is_edited: true, updated_at: now },
    { deleted_for_all: true },
    { deleted_for_all: true, content: '', media_url: null, updated_at: now },
    { deleted_by: [actor], updated_at: now },
  ]) assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, ownMessage, patch, 'patch'), true, JSON.stringify(patch))
  assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, ownMessage, {}, 'delete'), true)
  // Hiding for someone else is not hiding for oneself.
  assert.equal(await _test.authorizeMutation(memberPool, 'messages', identity, ownMessage, { deleted_by: [peer] }, 'patch'), false)
})
