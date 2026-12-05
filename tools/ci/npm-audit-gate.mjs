#!/usr/bin/env node
// npm audit gate with reviewed, expiring exceptions.
//
//   node tools/ci/npm-audit-gate.mjs --level=moderate [--omit-dev]
//
// Runs `npm audit --json` in the current directory and fails on every advisory at or
// above --level, exactly like `npm audit --audit-level=<level>`, except advisories
// listed in tools/ci/npm-audit-exceptions.json. An exception only applies while it has
// not expired and only when every package that pulls the advisory in is one the
// exception names; a new path to the same advisory, a new advisory or an expired
// exception fails the gate again.
import { execSync } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const LEVELS = ['info', 'low', 'moderate', 'high', 'critical']
const arg = (name) => process.argv.find((value) => value.startsWith(`--${name}=`))?.slice(name.length + 3)
const level = arg('level') || 'moderate'
const omitDev = process.argv.includes('--omit-dev')
if (!LEVELS.includes(level)) throw new Error(`Unknown --level ${level}`)
const threshold = LEVELS.indexOf(level)

const exceptionsFile = path.join(path.dirname(fileURLToPath(import.meta.url)), 'npm-audit-exceptions.json')
const exceptions = JSON.parse(fs.readFileSync(exceptionsFile, 'utf8')).exceptions || []
const today = new Date().toISOString().slice(0, 10)

let raw
try {
  // Fixed command line (no external input), so it can run through the shell on every platform.
  raw = execSync(omitDev ? 'npm audit --json --omit=dev' : 'npm audit --json', {
    encoding: 'utf8', maxBuffer: 64 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'],
  })
} catch (error) {
  // npm audit exits non-zero when it finds vulnerabilities; the JSON is still on stdout.
  raw = error.stdout
  if (!raw) throw error
}
const report = JSON.parse(raw)
if (report.error) throw new Error(`npm audit failed: ${JSON.stringify(report.error).slice(0, 300)}`)
const vulnerabilities = report.vulnerabilities || {}

// Advisory id (GHSA) of an advisory object from npm audit.
const advisoryId = (via) => String(via.url || '').match(/GHSA-[\w-]+/)?.[0] || String(via.source || via.title || 'unknown')

// Root advisories that reach `name`, with the packages that carry them there.
function rootAdvisories(name, seen = new Set()) {
  if (seen.has(name)) return []
  seen.add(name)
  const entry = vulnerabilities[name]
  if (!entry) return []
  const found = []
  for (const via of entry.via || []) {
    if (typeof via === 'object') found.push({ id: advisoryId(via), severity: via.severity, package: entry.name || name })
    else for (const root of rootAdvisories(via, seen)) found.push(root)
  }
  return found
}

const failures = []
const accepted = []
for (const [name, entry] of Object.entries(vulnerabilities)) {
  if (LEVELS.indexOf(entry.severity) < threshold) continue
  for (const root of rootAdvisories(name)) {
    if (LEVELS.indexOf(root.severity) < threshold) continue
    const exception = exceptions.find((candidate) => candidate.id === root.id)
    const why = !exception ? 'no reviewed exception'
      : exception.expires < today ? `exception expired on ${exception.expires}`
      : !(exception.allowedPackages || []).includes(name) ? `not reviewed for the path through ${name}`
      : null
    ;(why ? failures : accepted).push({ package: name, advisory: root.id, severity: root.severity, ...(why ? { why } : {}) })
  }
}

const summary = { directory: process.cwd(), level, omitDev, accepted: accepted.length, failures }
console.log(JSON.stringify(summary, null, 2))
if (failures.length) {
  console.error(`npm audit gate: ${failures.length} finding(s) at or above ${level} without a valid reviewed exception.`)
  process.exitCode = 1
}
