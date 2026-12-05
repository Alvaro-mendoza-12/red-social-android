// Static check of the output of prepare-firebase-hosting.mjs before an operator deploys it.
// Applies the same expectations as check-production-seo.mjs to the generated files and config.
//   node scripts/check-firebase-hosting.mjs [--out=firebase-hosting]
import fs from 'node:fs'; import path from 'node:path'; import { createHash } from 'node:crypto'
const out = path.resolve(import.meta.dirname, '..', process.argv.find(v => v.startsWith('--out='))?.slice(6) || 'firebase-hosting'); const { publicRoutes } = await import('./public-seo.mjs')
const cfg = JSON.parse(fs.readFileSync(path.join(out, 'firebase.json'), 'utf8')).hosting; const pub = path.join(out, 'public')
const fails = []; const ok = (c, m) => { if (!c) fails.push(m) }
const csp = cfg.headers.find(h => h.source === '**').headers.find(h => h.key === 'Content-Security-Policy').value
for (const [route, file, label] of publicRoutes) {
  const html = fs.readFileSync(path.join(pub, file), 'utf8')
  const raw = /<script type="application\/ld\+json">(.*?)<\/script>/.exec(html)?.[1]
  ok(raw && csp.includes("'sha256-" + createHash('sha256').update(raw).digest('base64') + "'"), 'CSP hash ' + route)
  ok(!/script-src[^;]*'unsafe-inline'/.test(csp), 'unsafe-inline')
  ok(cfg.rewrites.some(r => r.source === route && r.destination === '/' + file), 'rewrite ' + route)
  ok(cfg.redirects.some(r => r.source === '/' + file && r.destination === route && r.type === 301), 'html redirect ' + route)
  if (route !== '/') ok(cfg.redirects.some(r => r.source === route + '/' && r.destination === route && r.type === 301), 'slash redirect ' + route)
  const css = /<link rel="stylesheet" href="([^"]+)"/.exec(html)?.[1]; ok(css && fs.existsSync(path.join(pub, css)) && fs.statSync(path.join(pub, css)).size < 15000, 'css ' + route)
  for (const [, ref] of html.matchAll(/(?:href|src)="(\/[^"?#:]+\.(?:png|webp|ico|css|json|svg))"/g)) ok(fs.existsSync(path.join(pub, ref)), 'missing ref ' + ref + ' in ' + route)
}
const png = (p, w, h) => { const d = fs.readFileSync(path.join(pub, p)); return d.toString('hex', 0, 8) === '89504e470d0a1a0a' && d.readUInt32BE(16) === w && d.readUInt32BE(20) === h }
for (const [p, w, h] of [['novvin-share.png', 1200, 630], ['novvin-logo.png', 512, 512], ...[48, 96, 180, 192, 512].map(s => ['icons/novvin-' + s + '.png', s, s])]) ok(fs.existsSync(path.join(pub, p)) && png(p, w, h), 'brand ' + p)
for (const n of ['chats', 'grupos', 'comunidades', 'videos', 'social', 'momentos']) { const p = 'images/novvin-' + n + '.png', wp = p.replace('.png', '.webp')
  ok(fs.existsSync(path.join(pub, p)) && fs.existsSync(path.join(pub, wp)) && fs.statSync(path.join(pub, wp)).size < fs.statSync(path.join(pub, p)).size, 'brand image ' + p) }
for (const f of ['.well-known/assetlinks.json', 'robots.txt', 'sitemap.xml', 'manifest.json', 'favicon.ico', 'indexnow-key.txt', '404.html']) ok(fs.existsSync(path.join(pub, f)), 'file ' + f)
const al = JSON.parse(fs.readFileSync(path.join(pub, '.well-known/assetlinks.json'), 'utf8')); ok(al[0]?.target?.package_name === 'conectate.com' && al[0].target.sha256_cert_fingerprints.length === 2, 'assetlinks content')
const sm = [...fs.readFileSync(path.join(pub, 'sitemap.xml'), 'utf8').matchAll(/<loc>(.*?)<\/loc>/g)].map(m => m[1]); ok(JSON.stringify(sm) === JSON.stringify(publicRoutes.map(([r]) => 'https://novvinapp.com' + r)), 'sitemap urls')
ok(fs.readFileSync(path.join(pub, 'robots.txt'), 'utf8').includes('Sitemap: https://novvinapp.com/sitemap.xml'), 'robots sitemap')
const app = cfg.redirects.find(r => r.regex); const re = new RegExp(app.regex.replace('(?P<route>', '(?<route>') + '$')
for (const p of ['/login', '/register', '/forgot-password', '/app/messages', '/app/videos', '/explore/videos', '/u/example', '/post/x', '/voice/x', '/group/x', '/community/x', '/app/reels/x', '/app/live/x']) ok(re.test(p), 'app redirect ' + p)
for (const [r] of publicRoutes) ok(!re.test(r), 'public route caught by app redirect ' + r)
const nore = new RegExp(cfg.headers.find(h => h.regex).regex); ok(['/login', '/app/messages', '/u/example'].every(p => nore.test(p)) && !publicRoutes.some(([r]) => nore.test(r)), 'noindex scope')
ok(!fs.readdirSync(pub, { recursive: true }).some(f => /capy/i.test(String(f))), 'capy files')
console.log(JSON.stringify({ checks: 'static', failed: fails }))
process.exitCode = fails.length ? 1 : 0
