const test = require('node:test');
const assert = require('node:assert/strict');
const { spawn } = require('node:child_process');
const http = require('node:http');
const net = require('node:net');
const path = require('node:path');

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function freePort() {
    return new Promise((resolve, reject) => {
        const srv = net.createServer();
        srv.on('error', reject);
        srv.listen(0, '127.0.0.1', () => { const { port } = srv.address(); srv.close(() => resolve(port)); });
    });
}

// Identity API that answers one request at a time, like a saturated API while
// every call/voice/live client reconnects. `status` lets a case answer with a
// real rejection instead. Records the most requests the server kept open.
function startSerialIdentityApi(serviceMs, status = 200) {
    const stats = { inFlight: 0, maxInFlight: 0 };
    let chain = Promise.resolve();
    const server = http.createServer((req, res) => {
        stats.inFlight += 1;
        stats.maxInFlight = Math.max(stats.maxInFlight, stats.inFlight);
        req.on('close', () => { stats.inFlight -= 1; });
        chain = chain.then(async () => {
            await sleep(serviceMs);
            if (res.destroyed) return;
            res.writeHead(status, { 'content-type': 'application/json' });
            res.end(JSON.stringify(status === 200 ? { user: { id: 'user-1' } } : { error: 'INVALID_TOKEN' }));
        });
    });
    return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve({ server, stats, port: server.address().port })));
}

async function startSignaling(apiPort, extraEnv) {
    const port = await freePort();
    const child = spawn(process.execPath, [path.join(__dirname, '..', 'index.js')], {
        cwd: path.join(__dirname, '..'),
        env: {
            ...process.env,
            NODE_ENV: 'test',
            PORT: String(port),
            SIGNALING_LISTEN_HOST: '127.0.0.1',
            FALLBACK_API_URL: `http://127.0.0.1:${apiPort}`,
            SIGNALING_REDIS_REQUIRED: 'false',
            SIGNALING_ALLOWED_ORIGINS: 'http://127.0.0.1',
            TURN_HOST: 'turn.example.test',
            TURN_SECRET: 'identity-admission-turn-secret-0123456789',
            ...extraEnv,
        },
        stdio: 'ignore',
    });
    for (let i = 0; i < 100; i++) {
        try { if ((await fetch(`http://127.0.0.1:${port}/health`)).ok) return { child, port }; } catch {}
        await sleep(100);
    }
    child.kill();
    throw new Error('signaling did not start');
}

async function turnCredentials(port) {
    const res = await fetch(`http://127.0.0.1:${port}/turn-credentials`, {
        headers: { Authorization: 'Bearer test-access-token-0123456789' },
        signal: AbortSignal.timeout(30_000),
    });
    const body = await res.json().catch(() => ({}));
    return `${res.status} ${body.error || 'ok'}`;
}

function tally(results) {
    return results.reduce((acc, key) => { acc[key] = (acc[key] || 0) + 1; return acc; }, {});
}

test('identity checks take turns, so a burst beyond the 5 s deadline still authenticates', async () => {
    const api = await startSerialIdentityApi(80);
    const signaling = await startSignaling(api.port, { SIGNALING_API_CHECK_CONCURRENCY: '4', SIGNALING_API_CHECK_QUEUE_MS: '15000' });
    try {
        // 80 checks x 80 ms each need ~6.4 s, beyond the 5 s per-check deadline
        // (and under the 90/min per-IP limit of this route).
        const counts = tally(await Promise.all(Array.from({ length: 80 }, () => turnCredentials(signaling.port))));
        assert.deepEqual(counts, { '200 ok': 80 });
        assert.ok(api.stats.maxInFlight <= 4, `signaling kept ${api.stats.maxInFlight} identity checks open`);
    } finally {
        signaling.child.kill();
        api.server.close();
    }
});

test('an API that cannot answer is reported as unavailable, never as an invalid token', async () => {
    const api = await startSerialIdentityApi(400);
    const signaling = await startSignaling(api.port, { SIGNALING_API_CHECK_CONCURRENCY: '1', SIGNALING_API_CHECK_QUEUE_MS: '300' });
    try {
        const counts = tally(await Promise.all(Array.from({ length: 6 }, () => turnCredentials(signaling.port))));
        assert.ok(counts['200 ok'] >= 1, JSON.stringify(counts));
        assert.ok((counts['503 IDENTITY_CHECK_UNAVAILABLE'] || 0) >= 1, JSON.stringify(counts));
        assert.equal(Object.keys(counts).some((key) => key.startsWith('401')), false, JSON.stringify(counts));
    } finally {
        signaling.child.kill();
        api.server.close();
    }
});

test('a token the API rejects is still a 401', async () => {
    const api = await startSerialIdentityApi(5, 401);
    const signaling = await startSignaling(api.port, {});
    try {
        assert.equal(await turnCredentials(signaling.port), '401 Invalid or expired bearer token');
    } finally {
        signaling.child.kill();
        api.server.close();
    }
});
