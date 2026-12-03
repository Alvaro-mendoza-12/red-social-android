'use strict'
const test = require('node:test')
const assert = require('node:assert/strict')
const path = require('node:path')
const { Pool } = require('pg')

const url = process.env.NOVVIN_REACTION_CONCURRENCY_DATABASE_URL

// Reaction notifications are outside this contract; keep them from touching the database.
const notificationsPath = path.join(__dirname, '..', 'src', 'message-reaction-notifications.js')
require.cache[notificationsPath] = {
  id: notificationsPath, filename: notificationsPath, loaded: true,
  exports: { notifyMessageReaction: async () => {} },
}
const { _test: { toggleMessageReaction } } = require('../src/postgrest-compat-routes')

const CHAT = '11111111-1111-4111-8111-111111111111'
const USERS = ['a-local', 'b-local']

// Opt-in only: this fixture destroys its dedicated disposable database schema.
test('concurrent reactions to one message from two members are both kept', { skip: !url, timeout: 60_000 }, async t => {
  const parsed = new URL(url)
  assert.ok(['127.0.0.1', 'localhost', '[::1]'].includes(parsed.hostname))
  assert.equal(parsed.pathname, '/novvin_reaction_concurrency_test')
  const pool = new Pool({ connectionString: url, max: 6 })
  t.after(() => pool.end())
  await pool.query(`DROP SCHEMA IF EXISTS supabase_import CASCADE; DROP SCHEMA public CASCADE; CREATE SCHEMA public;
    CREATE TABLE fallback_users(id text PRIMARY KEY, supabase_user_id text UNIQUE, email text, display_name text, avatar_url text);
    INSERT INTO fallback_users(id, supabase_user_id) VALUES ('a-local', 'a'), ('b-local', 'b');
    CREATE TABLE fallback_chats(id uuid PRIMARY KEY, participants text[]);
    INSERT INTO fallback_chats VALUES ('${CHAT}', ARRAY['a', 'b']);
    CREATE TABLE fallback_chat_participants(chat_id uuid, user_id text);
    CREATE TABLE fallback_compat_rows(table_name text, row_id text, row jsonb, updated_at timestamptz DEFAULT now(), PRIMARY KEY(table_name, row_id));
    CREATE TABLE fallback_room_messages(id uuid PRIMARY KEY, room_kind text, room_id text, reactions jsonb DEFAULT '{}', created_at timestamptz DEFAULT now(),
      content_type text, sender_id text, deleted_for_all boolean DEFAULT false, deleted_by jsonb DEFAULT '[]', channel_id text);
    CREATE TABLE fallback_messages(id uuid PRIMARY KEY DEFAULT gen_random_uuid(), chat_id text, sender_id text, reactions jsonb DEFAULT '{}',
      deleted_for_all boolean DEFAULT false, deleted_by jsonb DEFAULT '[]', updated_at timestamptz DEFAULT now());`)

  const react = (db, user, messageId, emoji) => toggleMessageReaction(db, { sub: user }, { message_id: messageId, emoji })

  // Deterministic: hold the first toggle inside its lock and confirm the second
  // PostgreSQL session is waiting on it, instead of relying on timing.
  {
    const { rows: [{ id }] } = await pool.query(`INSERT INTO fallback_messages(chat_id, sender_id) VALUES ($1, 'a') RETURNING id::text`, [CHAT])
    let release, entered
    const gate = new Promise(resolve => { release = resolve })
    const locked = new Promise(resolve => { entered = resolve })
    const held = {
      connect: async () => {
        const client = await pool.connect()
        return {
          release: () => client.release(),
          query: async (sql, params) => {
            const result = await client.query(sql, params)
            if (String(sql).includes('pg_advisory_xact_lock')) { entered(); await gate }
            return result
          },
        }
      },
      query: (...args) => pool.query(...args),
    }
    const first = react(held, 'a-local', id, '👍')
    await Promise.race([locked, new Promise((_, reject) => setTimeout(() => reject(new Error('the reaction toggle must take the per-message lock')), 5_000))])
    const second = react(pool, 'b-local', id, '❤️')
    try {
      const deadline = Date.now() + 5_000
      let waiting = false
      while (Date.now() < deadline) {
        const { rows } = await pool.query("SELECT count(DISTINCT pid)::int AS n FROM pg_locks WHERE locktype = 'advisory' AND NOT granted")
        if (rows[0].n > 0) { waiting = true; break }
        await new Promise(resolve => setTimeout(resolve, 10))
      }
      assert.ok(waiting, 'the second reaction must wait for the first one on the message lock')
    } finally { release() }
    await Promise.all([first, second])
    const { rows: [stored] } = await pool.query('SELECT reactions FROM fallback_messages WHERE id = $1::uuid', [id])
    assert.deepEqual(stored.reactions, { '👍': ['a'], '❤️': ['b'] })
  }

  // Free-running: many messages, both members react to each at the same time.
  const ids = []
  for (let i = 0; i < 40; i += 1) {
    ids.push((await pool.query(`INSERT INTO fallback_messages(chat_id, sender_id) VALUES ($1, 'a') RETURNING id::text`, [CHAT])).rows[0].id)
  }
  await Promise.all(ids.flatMap(id => [react(pool, USERS[0], id, '👍'), react(pool, USERS[1], id, '🔥')]))
  const { rows } = await pool.query('SELECT reactions FROM fallback_messages WHERE id = ANY($1::uuid[])', [ids])
  const lost = rows.filter(row => !(row.reactions['👍']?.includes('a') && row.reactions['🔥']?.includes('b'))).length
  assert.equal(lost, 0, `${lost} of ${ids.length} messages lost a concurrent reaction`)

  // Toggling the same reaction again still removes it.
  await react(pool, 'a-local', ids[0], '👍')
  const { rows: [after] } = await pool.query('SELECT reactions FROM fallback_messages WHERE id = $1::uuid', [ids[0]])
  assert.deepEqual(after.reactions, { '🔥': ['b'] })

  // The Android route (data-routes.js) and the RPC take the same per-message lock.
  {
    const { withMessageReactionLock } = require('../src/data-routes')
    let release
    const gate = new Promise(resolve => { release = resolve })
    let entered
    const holding = new Promise(resolve => { entered = resolve })
    const rpcHold = withMessageReactionLock(pool, ids[1], async () => { entered(); await gate })
    await holding
    let routeRan = false
    const route = withMessageReactionLock(pool, ids[1], async () => { routeRan = true })
    try {
      const deadline = Date.now() + 5_000
      let waiting = false
      while (Date.now() < deadline) {
        const { rows } = await pool.query("SELECT count(DISTINCT pid)::int AS n FROM pg_locks WHERE locktype = 'advisory' AND NOT granted")
        if (rows[0].n > 0) { waiting = true; break }
        await new Promise(resolve => setTimeout(resolve, 10))
      }
      assert.ok(waiting && !routeRan, 'a second toggle on the same message must wait for the first')
    } finally { release() }
    await Promise.all([rpcHold, route])
    assert.ok(routeRan)
  }
})
