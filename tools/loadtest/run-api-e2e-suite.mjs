#!/usr/bin/env node
/**
 * Runs the API's end-to-end verification scripts (`infrastructure/local-fallback/api/scripts/verify-*`)
 * against one isolated loopback replica: ephemeral PostgreSQL 17, realtime gateway, API and
 * signaling on 127.0.0.1 with fresh secrets. Each script registers its own disposable accounts.
 *
 * Scripts that need production data, external providers (Google Play, SMTP, antivirus, Supabase)
 * or a public host are skipped and listed with the reason.
 *
 * Environment: NOVVIN_REPO_ROOT, NOVVIN_PG_BIN, NOVVIN_REPORT_FILE, NOVVIN_E2E_ONLY (comma list),
 * NOVVIN_E2E_TIMEOUT_MS (per script, default 180000). Never touches production.
 */
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { startIsolatedReplica } from './isolated-replica.mjs'

const scriptDir = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(process.env.NOVVIN_REPO_ROOT || path.join(scriptDir, '../..'))
const apiDir = path.join(repoRoot, 'infrastructure/local-fallback/api')
const timeoutMs = Number(process.env.NOVVIN_E2E_TIMEOUT_MS || 180_000)

export const SKIPPED = {
  'verify-billing-config.js': 'Needs the Google Play service account.',
  'verify-google-play-rtdn-config.js': 'Checks the production Google Play notification configuration.',
  'verify-live-production-config.js': 'Checks production LIVE and Google Play configuration.',
  'verify-public-ingress.js': 'Checks the public host through Nginx and the tunnel.',
  'verify-fixture-auth-cycle.js': 'Needs an SMTP mailbox.',
  'verify-username-guest-e2e.js': 'Needs the legacy Supabase import.',
  'verify-community-music-processing.js': 'Needs the antivirus command.',
  'verify-call-expansion-local.js': 'Needs a prepared QA account file.',
  'verify-bounded-read-load.js': 'Load test; capacity is measured by run-isolated-capacity-suite.mjs.',
  // These refuse to run unless their database or host has the name of the audit environment they
  // were written for; that guard protects real data, so it is not bypassed here.
  'verify-challenge-http-isolated.js': 'Bound to its own audit containers (host name guard).',
  'verify-challenge-lifecycle-postgres.js': 'Bound to its own audit database (host name guard).',
  'verify-collection-creation-http-isolated.js': 'Bound to its own audit containers (host name guard).',
  'verify-message-insert-local.js': 'Bound to the nowi_message_insert_test database (name guard).',
  'verify-message-send-routes-local.js': 'Bound to the nowi_message_insert_test database (name guard).',
  'verify-moment-music-placement-local.js': 'Bound to the novvin_surveys_test database (name guard).',
  'verify-live-invitation-local.js': 'Bound to the novvin_live_invitation_test database (name guard).',
  'verify-social-message-requests-private.js': 'Bound to a novvin_social_* database (name guard).',
  // Read-path smoke checks for a populated server: they need existing feed posts and chats.
  'verify-messaging-read-paths.js': 'Smoke check for a populated server (needs existing chats).',
  'verify-service-read-paths.js': 'Smoke check for a populated server (needs existing feed posts).',
  'verify-social-read-paths.js': 'Smoke check for a populated server (needs existing feed posts).',
  'verify-scheduled-message-read.js': 'Smoke check for a populated server (needs existing feed posts).',
  'verify-message-markers-local.js': 'Needs a prepared direct-message fixture.',
  'verify-sticker-catalog-read.js': 'Production read-only smoke with fixed origins (127.0.0.1:3001 and the HTTPS host).',
  'verify-moment-feed-timestamps.js': 'Production read-only smoke; it signs a token without a session, which the API now rejects.',
  'verify-messaging-media-privacy.js': 'Probes the storage routes without the read guard. Production sets STORAGE_READ_ENFORCE=true; the guard has its own tests (storage-read-access.test.js).',
  'verify-post-reactions-isolated.js': 'Bound to its own disposable database (name guard).',
  'verify-public-sharing-local.js': 'Bound to a dedicated QA database (name guard).',
  'verify-moment-music-offset.js': 'Needs ffmpeg on this machine (the production API image has it).',
  'verify-moment-music-e2e.js': 'Needs ffmpeg to render moment music (MOMENT_MUSIC_RENDER_UNAVAILABLE without it).',
  'verify-moment-music-references.js': 'Production smoke: requires the HTTPS root origin.',
  'verify-live-collaboration-e2e.js': 'Needs the LiveKit SFU (capabilities report sfuAvailable=false without it).',
  'verify-gift-transaction-e2e.js': 'Sets wallet balances directly; the API also requires matching coin lots and answers COIN_LEDGER_INCONSISTENT. Gift rules are covered by tests/gift-transaction-flow.test.js.',
  'verify-birthday-notifications-e2e.js': 'The API completes the day\'s birthday run at startup, before the fixture exists; the run is once per day by design.',
  'verify-poll-votes-local.js': 'Its synthetic mini-schema predates the collection membership policy; vote rules are covered by tests/poll-vote-transaction.test.js.',
}

/** Three disposable administrators, as the admin checks expect configured administrators. */
async function seedAdministrators(apiUrl, pool) {
  for (let i = 0; i < 3; i += 1) {
    const stamp = `${Date.now().toString(36)}${i}`
    const response = await fetch(`${apiUrl}/v1/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: `e2e_admin_${stamp}@novvin.test`, password: `E2eAdmin!2026_${stamp}`, displayName: `Admin ${i}`, username: `e2eadmin${stamp}` }),
    })
    const body = await response.json()
    if (!body?.user?.id) throw new Error(`admin registration failed: ${response.status} ${JSON.stringify(body)}`)
    await pool.query(
      `INSERT INTO fallback_profile_moderation(user_id, is_admin, admin_access_level, admin_is_owner, updated_at)
       VALUES ($1, TRUE, 'full', $2, NOW())
       ON CONFLICT (user_id) DO UPDATE SET is_admin = TRUE, admin_access_level = 'full', admin_is_owner = $2, updated_at = NOW()`,
      [body.user.id, i === 2], // the last one updated is the owner the hard-delete check picks
    )
  }
}

/** Explicit opt-in flags some scripts require before they touch their fixtures. */
const SCRIPT_ARGS = {
  'verify-message-insert-store.js': ['--temporary-tables'],
  'verify-moment-music-offset.js': ['--isolated-fixtures'],
}

function runScript(file, env) {
  return new Promise((resolve) => {
    const started = Date.now()
    const child = spawn(process.execPath, [path.join(apiDir, 'scripts', file), ...(SCRIPT_ARGS[file] || [])], { cwd: apiDir, env: { ...process.env, ...env }, stdio: ['ignore', 'pipe', 'pipe'] })
    let output = ''
    child.stdout.on('data', (chunk) => { output += chunk })
    child.stderr.on('data', (chunk) => { output += chunk })
    const timer = setTimeout(() => { output += `\n[e2e] timed out after ${timeoutMs} ms`; child.kill() }, timeoutMs)
    child.on('close', (code) => {
      clearTimeout(timer)
      resolve({ script: file, passed: code === 0, exitCode: code, ms: Date.now() - started, tail: output.trim().split('\n').slice(-30).join('\n') })
    })
  })
}

async function main() {
  const only = (process.env.NOVVIN_E2E_ONLY || '').split(',').map((s) => s.trim()).filter(Boolean)
  const scripts = fs.readdirSync(path.join(apiDir, 'scripts'))
    .filter((name) => /^verify-.*\.js$/.test(name))
    .filter((name) => !only.length || only.includes(name))
  const replica = await startIsolatedReplica({
    repoRoot,
    label: 'e2e',
    withAi: true,
    apiEnv: { MESSAGE_WRITE_RATE_LIMIT_PER_MINUTE: '5000', SOCIAL_WRITE_RATE_LIMIT_PER_MINUTE: '5000', LIVE_GIFTS_ENABLED: 'true', PASSWORD_RESET_DELIVERY: 'response' },
  })
  const { apiUrl } = replica
  // The scripts prepare fixtures directly in the database, so they get the administrator login;
  // the API itself runs with the restricted runtime role, as in production.
  const databaseUrl = replica.adminUrl
  // Every input name the scripts read, pointed at the replica.
  const env = {
    DATABASE_URL: databaseUrl, E2E_API_URL: apiUrl, E2E_SIGNALING_URL: replica.signalingUrl, API_URL: apiUrl,
    SMOKE_API_BASE_URL: apiUrl, SMOKE_FORCE_RUN: '1',
    PUBLIC_BASE_URL: apiUrl, JWT_SECRET: replica.jwtSecret, ADMIN_SYNC_TOKEN: replica.adminSyncToken,
    REALTIME_INTERNAL_URL: replica.realtimeUrl, CORS_ORIGIN: 'http://127.0.0.1', STORAGE_ROOT: replica.storageRoot, NODE_ENV: 'test',
    CHALLENGE_TEST_API_URL: apiUrl, CHALLENGE_TEST_DATABASE_URL: databaseUrl,
    COLLECTION_TEST_API_URL: apiUrl, COLLECTION_TEST_DATABASE_URL: databaseUrl,
    GROUP_VOICE_QA_API_URL: apiUrl, GROUP_VOICE_QA_DATABASE_URL: databaseUrl, GROUP_VOICE_QA_DISPOSABLE: 'true',
    LIVE_INVITATION_QA_API_URL: apiUrl, LIVE_INVITATION_QA_DATABASE_URL: databaseUrl,
    MESSAGE_INSERT_TEST_DATABASE_URL: databaseUrl, MESSAGE_MARKERS_TEST_DATABASE_URL: databaseUrl,
    MOMENT_TEST_DATABASE_URL: databaseUrl, POST_REACTIONS_TEST_DATABASE_URL: databaseUrl,
    VERIFY_POLL_TEST_DATABASE_URL: databaseUrl, VERIFY_POLL_TEST_ALLOW_TEMP_SCHEMA: '1',
    VIDEO_COLLECTION_TEST_DATABASE_URL: databaseUrl, VIDEO_HISTORY_TEST_DATABASE_URL: databaseUrl,
    VIDEO_WATCH_LATER_TEST_DATABASE_URL: databaseUrl, QA_API_URL: apiUrl, QA_DATABASE_URL: databaseUrl,
  }
  const pool = new replica.pg.Pool({ connectionString: databaseUrl, max: 1 })
  const results = []
  try {
    await seedAdministrators(apiUrl, pool)
    for (const script of scripts) {
      if (SKIPPED[script]) { results.push({ script, skipped: SKIPPED[script] }); continue }
      // Registration is limited per IP; each script starts with a clean window.
      await pool.query('DELETE FROM fallback_rate_limit_windows').catch(() => {})
      const result = await runScript(script, env)
      results.push(result)
      console.error(`[e2e] ${result.passed ? 'PASS' : 'FAIL'} ${script} (${result.ms} ms)`)
    }
  } finally {
    await pool.end()
    await replica.stop()
  }
  const ran = results.filter((r) => !r.skipped)
  const report = {
    generatedAt: new Date().toISOString(), repoRoot, servicesLog: replica.logFile,
    ran: ran.length, passed: ran.filter((r) => r.passed).length,
    failed: ran.filter((r) => !r.passed), skipped: results.filter((r) => r.skipped),
    passedScripts: ran.filter((r) => r.passed).map((r) => r.script),
  }
  const serialized = JSON.stringify(report, null, 2)
  if (process.env.NOVVIN_REPORT_FILE) fs.writeFileSync(process.env.NOVVIN_REPORT_FILE, serialized)
  console.log(serialized)
  process.exitCode = report.failed.length ? 1 : 0
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().catch((error) => { console.error(error); process.exitCode = 2 })
}
