'use strict'

const test = require('node:test')
const assert = require('node:assert/strict')
const { _test } = require('../src/postgrest-compat-routes')

const momentRows = [
  // Expired a day ago: highlights keep it.
  { id: 'aaaaaaaa-0000-4000-8000-000000000001', user_id: 'owner', visibility: 'all', visibility_type: 'public', audience_ids: [], excluded_ids: [] },
  // Deleted by its author: never shown again.
  { id: 'aaaaaaaa-0000-4000-8000-000000000002', user_id: 'owner', visibility: 'all', visibility_type: 'public', audience_ids: [], excluded_ids: [] },
  // Shared only with someone else: a public highlight must not widen that audience.
  { id: 'aaaaaaaa-0000-4000-8000-000000000003', user_id: 'owner', visibility: 'only_selected', visibility_type: 'public', audience_ids: ['friend'], excluded_ids: [] },
  // For followers: the viewer follows the owner.
  { id: 'aaaaaaaa-0000-4000-8000-000000000004', user_id: 'owner', visibility: 'followers', visibility_type: 'public', audience_ids: [], excluded_ids: [] },
]

function fakePool() {
  return {
    async query(sql) {
      if (/FROM fallback_moments/.test(sql)) return { rows: momentRows }
      if (/fallback_moment_deletions/.test(sql)) return { rows: [{ moment_id: 'aaaaaaaa-0000-4000-8000-000000000002' }] }
      if (/to_regclass/.test(sql)) return { rows: [{ oid: null }] }
      if (/FROM fallback_chats/.test(sql)) return { rows: [] }
      throw new Error(`unexpected query: ${sql}`)
    },
  }
}

const item = (n, momentNumber = n) => ({
  id: `item-${n}`, highlight_id: 'highlight-1',
  moment_id: `aaaaaaaa-0000-4000-8000-00000000000${momentNumber}`, media_url: `https://media/${n}.jpg`,
})

test('a highlight keeps expired moments but drops deleted ones and respects the original audience', async () => {
  const viewer = { ids: new Set(['viewer']), values: ['viewer'] }
  const visible = await _test.highlightItemsWithReadableMoments(fakePool(), viewer, {}, [item(1), item(2), item(3), item(4), item(5, 9)], {
    readRelations: async (_pool, table) => table === 'follows' ? [{ follower_id: 'viewer', following_id: 'owner' }] : [],
  })
  assert.deepEqual(visible.map((row) => row.id), ['item-1', 'item-4'])
})

test('the owner sees every non-deleted item of their highlight', async () => {
  const owner = { ids: new Set(['owner']), values: ['owner'] }
  const visible = await _test.highlightItemsWithReadableMoments(fakePool(), owner, {}, [item(1), item(2), item(3), item(4)], {
    readRelations: async () => [],
  })
  assert.deepEqual(visible.map((row) => row.id), ['item-1', 'item-3', 'item-4'])
})
