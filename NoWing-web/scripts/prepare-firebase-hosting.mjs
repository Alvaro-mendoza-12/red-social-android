// Prepare the public Novvin entrance on Firebase Hosting from a finished `npm run build`.
//
//   node scripts/prepare-firebase-hosting.mjs [--dist=dist] [--out=firebase-hosting]
//        [--site=novvin-entrada-web] [--app-origin=https://conectate.tail9b267c.ts.net]
//
// Writes <out>/firebase.json and <out>/public. Nothing is deployed: an operator
// reviews the output and runs `firebase deploy --only hosting` from <out>.
//
// The entrance serves only the 22 public pages, their stylesheet, brand images,
// install manifest, crawl files, the search engine verification files and the
// Android Digital Asset Links. Application routes keep the behavior of the
// 27 November deployment: a temporary redirect to the Ubuntu web application,
// so App Links still open the app and a browser without it reaches the web app.
import fs from 'node:fs'
import path from 'node:path'
import { createHash } from 'node:crypto'
import { publicRoutes } from './public-seo.mjs'

const arg = (name, fallback) => process.argv.find(value => value.startsWith('--' + name + '='))?.slice(name.length + 3) || fallback
const root = path.resolve(import.meta.dirname, '..')
const dist = path.resolve(root, arg('dist', 'dist'))
const out = path.resolve(root, arg('out', 'firebase-hosting'))
const site = arg('site', 'novvin-entrada-web')
const appOrigin = new URL(arg('app-origin', 'https://conectate.tail9b267c.ts.net')).origin
if (!fs.existsSync(path.join(dist, 'index.html')) || !fs.existsSync(path.join(dist, 'seo-build.json'))) {
  throw new Error('Run npm run build first: the public pages and the SEO build report are missing in ' + dist)
}
// `npm run build` ends with check-built-seo, which writes this manifest of the public pages.
const builtPages = JSON.parse(fs.readFileSync(path.join(dist, 'seo-build.json'), 'utf8')).publicPages || []
if (builtPages.length !== publicRoutes.length) throw new Error('The build manifest does not list every public page')

// Routes that belong to the web application on Ubuntu, never to the entrance.
const APP_PREFIXES = ['login', 'register', 'forgot-password', 'app', 'explore', 'u', 'p', 'profile', 'chat', 'group',
  'community', 'voice', 'post', 'board-games']
const PRIVATE_NOINDEX = 'noindex, nofollow, noarchive'

const files = new Set(['.well-known/assetlinks.json', '404.html', 'favicon.ico', 'manifest.json', 'robots.txt', 'sitemap.xml',
  'indexnow-key.txt', 'novvin-logo.png', 'novvin-share.png'])
for (const [, file] of publicRoutes) files.add(file)
for (const name of fs.readdirSync(dist)) if (/^google[0-9a-f]+\.html$/.test(name)) files.add(name)
for (const name of fs.readdirSync(path.join(dist, 'icons'))) if (/^novvin-\d+\.png$/.test(name)) files.add('icons/' + name)

// Every stylesheet and image a public page references, plus the brand images the
// public pages and structured data describe (PNG and its WebP alternative).
const scriptHashes = []
for (const [route, file] of publicRoutes) {
  const html = fs.readFileSync(path.join(dist, file), 'utf8')
  if (/<script[^>]*(?:type="module"|src=)/.test(html)) throw new Error('Public page loads application JavaScript: ' + route)
  for (const [, ref] of html.matchAll(/(?:href|src|content)="(\/(?:css|images|icons)\/[^"?#]+)"/g)) files.add(ref.slice(1))
  const blocks = [...html.matchAll(/<script type="application\/ld\+json">([\s\S]*?)<\/script>/g)].map(match => match[1])
  if (blocks.length !== 1) throw new Error('Expected one structured data block on ' + route)
  const hash = createHash('sha256').update(blocks[0]).digest('base64')
  if (builtPages.find(page => page.route === route)?.schemaHash !== hash) throw new Error('Structured data differs from the build manifest: ' + route)
  scriptHashes.push("'sha256-" + hash + "'")
}
for (const name of ['chats', 'grupos', 'comunidades', 'videos', 'social', 'momentos']) {
  for (const extension of ['png', 'webp']) files.add(`images/novvin-${name}.${extension}`)
}
for (const name of [...files]) if (/^images\/.+\.png$/.test(name) && fs.existsSync(path.join(dist, name.replace(/\.png$/, '.webp')))) files.add(name.replace(/\.png$/, '.webp'))

const missing = [...files].filter(name => !fs.existsSync(path.join(dist, name)))
if (missing.length) throw new Error('Files referenced by the entrance are missing from the build: ' + missing.join(', '))

const csp = ["default-src 'none'", "img-src 'self' data:", "style-src 'self'", "script-src " + [...new Set(scriptHashes)].join(' '),
  "manifest-src 'self'", "base-uri 'none'", "frame-ancestors 'none'", "form-action 'none'"].join('; ')
// Firebase Hosting already sends its own Strict-Transport-Security for the custom domain.
const security = [
  { key: 'X-Content-Type-Options', value: 'nosniff' },
  { key: 'Referrer-Policy', value: 'strict-origin-when-cross-origin' },
  { key: 'X-Frame-Options', value: 'DENY' },
  { key: 'Content-Security-Policy', value: csp },
]
const appPattern = `/(?P<route>(?:${APP_PREFIXES.join('|')})(?:/.*)?)`
const config = {
  hosting: {
    site,
    public: 'public',
    ignore: [],
    cleanUrls: false,
    trailingSlash: false,
    redirects: [
      ...publicRoutes.map(([route, file]) => ({ source: '/' + file, destination: route, type: 301 })),
      ...publicRoutes.filter(([route]) => route !== '/').map(([route]) => ({ source: route + '/', destination: route, type: 301 })),
      { regex: appPattern, destination: appOrigin + '/:route', type: 302 },
    ],
    rewrites: publicRoutes.map(([route, file]) => ({ source: route, destination: '/' + file })),
    headers: [
      { source: '**', headers: [...security, { key: 'Cache-Control', value: 'public, max-age=0, must-revalidate' }] },
      { source: '/css/public-*.css', headers: [{ key: 'Cache-Control', value: 'public, max-age=31536000, immutable' }] },
      { regex: `^/(?:${APP_PREFIXES.join('|')})(?:/.*)?$`, headers: [{ key: 'X-Robots-Tag', value: PRIVATE_NOINDEX }] },
      { source: '/novvin-logo.png', headers: [{ key: 'Cross-Origin-Resource-Policy', value: 'cross-origin' }] },
      { source: '/novvin-share.png', headers: [{ key: 'Cross-Origin-Resource-Policy', value: 'cross-origin' }] },
    ],
  },
}

fs.rmSync(out, { recursive: true, force: true })
for (const name of [...files].sort()) {
  const target = path.join(out, 'public', name)
  fs.mkdirSync(path.dirname(target), { recursive: true })
  fs.copyFileSync(path.join(dist, name), target)
}
fs.writeFileSync(path.join(out, 'firebase.json'), JSON.stringify(config, null, 2) + '\n')
const manifest = [...files].sort().map(name => createHash('sha256').update(fs.readFileSync(path.join(dist, name))).digest('hex') + '  ' + name)
fs.writeFileSync(path.join(out, 'public-sha256.txt'), manifest.join('\n') + '\n')
console.log(JSON.stringify({ out, site, appOrigin, files: files.size, publicPages: publicRoutes.length,
  structuredDataHashes: new Set(scriptHashes).size, redirects: config.hosting.redirects.length, rewrites: config.hosting.rewrites.length }))
