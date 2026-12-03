const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { spawnSync } = require('node:child_process')
const test = require('node:test')

const script = path.resolve(__dirname, '../../scripts/monitor-public-read-paths.sh')

test('the monitor checks public TLS independently of private host routing', () => {
  const source = fs.readFileSync(script, 'utf8')
  assert.match(source, /run_probe public-ingress verify-public-ingress\.js/)
  assert.match(source, /--entrypoint node/)
  assert.match(source, /"scripts\/\$script"/)
})

function bashPath(value) {
  if (process.platform !== 'win32') return value
  const normalized = value.replaceAll('\\', '/')
  const match = normalized.match(/^([a-zA-Z]):\/(.*)$/)
  return match ? `/mnt/${match[1].toLowerCase()}/${match[2]}` : normalized
}

function runMonitor(fixture, dockerExit, failedScript = '', tokenUnavailable = false, monitorEnv = {}) {
  const bashExecutable = process.platform === 'win32'
    ? path.join(process.env.WINDIR || 'C:\\Windows', 'System32', 'bash.exe')
    : 'bash'
  const environmentPath = process.platform === 'win32'
    ? `${bashPath(fixture.bin)}:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin`
    : `${fixture.bin}${path.delimiter}${process.env.PATH || ''}`
  return spawnSync(bashExecutable, [bashPath(script)], {
    cwd: path.resolve(__dirname, '../..'),
    encoding: 'utf8',
    env: {
      ...process.env,
      FAKE_DOCKER_EXIT: String(dockerExit),
      FAKE_DOCKER_FAIL_SCRIPT: failedScript,
      FAKE_TOKEN_UNAVAILABLE: tokenUnavailable ? '1' : '0',
      PATH: environmentPath,
      PUBLIC_MONITOR_FAILURE_THRESHOLD: '3',
      PUBLIC_MONITOR_LOCK: bashPath(path.join(fixture.root, 'monitor.lock')),
      PUBLIC_MONITOR_PROBE_TIMEOUT_SECONDS: '20',
      PUBLIC_MONITOR_STATE_DIR: bashPath(fixture.state),
      PUBLIC_URL_FILE: bashPath(fixture.url),
      ...monitorEnv,
    },
  })
}

test('public read-path monitor tolerates isolated failures and alerts on the third consecutive failure', {
  skip: process.platform === 'win32' ? 'validated on the Linux production target' : false,
}, () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'novvin-public-monitor-'))
  try {
    const bin = path.join(root, 'bin')
    const state = path.join(root, 'state')
    const url = path.join(root, 'public-url.txt')
    fs.mkdirSync(bin)
    fs.writeFileSync(url, 'https://probe.example.test\n')
    const docker = path.join(bin, 'docker')
    fs.writeFileSync(docker, `#!/bin/sh
case "$*" in
  *"revokeDiagnosticToken"*)
    [ "$(cat)" = 'header.payload.signature' ] || exit 1
    if [ -n "\${FAKE_MONITOR_TRACE:-}" ]; then echo revoked >> "$FAKE_MONITOR_TRACE"; fi
    exit "\${FAKE_REVOKE_EXIT:-0}" ;;
  *"compose exec"*)
    if [ -n "\${FAKE_MONITOR_TRACE:-}" ]; then
      case "$*" in
        *"-e SMOKE_USER_ID=$SMOKE_USER_ID api node"*) echo fixed-identity >> "$FAKE_MONITOR_TRACE" ;;
        *) exit 1 ;;
      esac
    fi
    if [ "\${FAKE_TOKEN_UNAVAILABLE:-0}" = 1 ]; then exit 1; fi
    printf 'header.payload.signature' ;;
  *"compose images"*) printf 'sha256:fake-api-image\\n' ;;
  run*)
    if [ -z "\${FAKE_DOCKER_FAIL_SCRIPT:-}" ]; then exit "\${FAKE_DOCKER_EXIT:-0}"; fi
    case "$*" in
      *"\${FAKE_DOCKER_FAIL_SCRIPT}"*) exit "\${FAKE_DOCKER_EXIT:-0}" ;;
      *) exit 0 ;;
    esac ;;
  *) exit 0 ;;
esac
`)
    fs.chmodSync(docker, 0o755)
    const fixture = { bin, root, state, url }

    const healthy = runMonitor(fixture, 0)
    assert.equal(healthy.status, 0, healthy.stderr)
    assert.match(healthy.stdout, /PUBLIC_READ_PATHS_OK=/)
    assert.equal((healthy.stdout.match(/PUBLIC_READ_PATHS_PROBE=/g) || []).length, 3)
    assert.match(fs.readFileSync(path.join(state, 'public-read-paths.status'), 'utf8'), /status=ok/)

    const trace = path.join(root, 'identity.log')
    const monitorEnv = { SMOKE_USER_ID: 'cc460eff-d535-44a0-ae69-cd366e6bf916', FAKE_MONITOR_TRACE: bashPath(trace) }
    const failedRead = runMonitor(fixture, 1, 'verify-messaging-read-paths.js', false, monitorEnv)
    assert.match(failedRead.stdout, /probes=messaging/)
    assert.deepEqual(fs.readFileSync(trace, 'utf8').trim().split('\n'), ['fixed-identity', 'revoked'])
    const failedCleanup = runMonitor(fixture, 0, '', false, { ...monitorEnv, FAKE_REVOKE_EXIT: '1' })
    assert.match(failedCleanup.stdout, /probes=diagnostic-session-revoke/)
    assert.equal(runMonitor(fixture, 0).status, 0)

    const first = runMonitor(fixture, 1)
    const second = runMonitor(fixture, 1)
    const third = runMonitor(fixture, 1)
    assert.equal(first.status, 0, first.stderr)
    assert.equal(second.status, 0, second.stderr)
    assert.equal(third.status, 1, JSON.stringify({ first: first.stdout, second: second.stdout, third: third.stdout, stderr: third.stderr }))
    assert.match(third.stdout, /consecutive_failures=3/)
    for (const run of [first, second, third]) assert.doesNotMatch(run.stdout, /SKIPPED=already_running/)
    assert.match(fs.readFileSync(path.join(state, 'public-read-paths.status'), 'utf8'), /status=degraded/)

    // Private application reads succeeding cannot hide failed public ingress.
    assert.equal(runMonitor(fixture, 0).status, 0)
    assert.equal(runMonitor(fixture, 1, 'verify-public-ingress.js').status, 0)
    assert.equal(runMonitor(fixture, 1, 'verify-public-ingress.js').status, 0)
    const publicFailure = runMonitor(fixture, 1, 'verify-public-ingress.js')
    assert.equal(publicFailure.status, 1, publicFailure.stdout)
    assert.match(publicFailure.stdout, /probes=public-ingress/)
    assert.match(publicFailure.stdout, /SKIPPED=application_reads_public_ingress_failed/)
    assert.equal((publicFailure.stdout.match(/PUBLIC_READ_PATHS_PROBE=/g) || []).length, 1)

    assert.equal(runMonitor(fixture, 0).status, 0)
    const tokenFailure = runMonitor(fixture, 0, '', true)
    assert.equal(tokenFailure.status, 0, tokenFailure.stderr)
    assert.match(tokenFailure.stdout, /diagnostic-token status=failed/)
    assert.match(fs.readFileSync(path.join(state, 'public-read-paths.status'), 'utf8'), /failed_probes=diagnostic-token/)
    assert.equal(runMonitor(fixture, 0, '', true).status, 0)
    assert.equal(runMonitor(fixture, 0, '', true).status, 1)
    assert.equal(runMonitor(fixture, 0).status, 0)
  } finally {
    fs.rmSync(root, { force: true, recursive: true })
  }
})
