#!/usr/bin/env node
// Reattach ungrouped, non-blank Sessions to the Workspace whose main directory
// matches the Session header's cwd. DSH 0.4.0-rc.2 has no UI/API for moving an
// existing Session between Workspace groups. Run with --apply to write; without
// it this only prints the planned changes.
//
// Usage (inside the DSH guest terminal):
//   node repair-workspace-membership.mjs
//   node repair-workspace-membership.mjs --apply
import fs from 'node:fs'
import path from 'node:path'
import zlib from 'node:zlib'

const apply = process.argv.includes('--apply')
const home = process.env.DSH_HOME || '/root/.dsh'
const file = path.join(home, 'storages', 'workspace.json')
const raw = fs.readFileSync(file, 'utf8')
const doc = JSON.parse(raw)
const state = doc.global ?? {}
const workspaces = doc.tables?.workspaces ?? {}
const environments = doc.tables?.environments ?? {}

const archived = new Set(state.archivedSessionIds ?? [])
const accounted = new Set()
for (const record of Object.values(workspaces)) {
  for (const id of record.sessionIds ?? []) accounted.add(id)
}

// The first Workspace in display order whose environment main directory is cwd.
const workspaceForCwd = (cwd) => {
  for (const workspaceId of state.workspaceIds ?? []) {
    const record = workspaces[workspaceId]
    const env = environments[record?.defaultEnvironmentId]
    if (env?.resources?.[0]?.path === cwd) return workspaceId
  }
  return undefined
}

const parseSession = (sessionDir, id) => {
  let log
  for (const candidate of ['session.v4.jsonl.zstd', 'session.v4.jsonl']) {
    const candidatePath = path.join(sessionDir, candidate)
    if (fs.existsSync(candidatePath)) {
      log = candidatePath
      break
    }
  }
  if (!log) return { error: 'no session log' }
  try {
    const bytes = fs.readFileSync(log)
    const text = log.endsWith('.zstd') ? zlib.zstdDecompressSync(bytes).toString('utf8') : bytes.toString('utf8')
    const lines = text.split('\n').filter((line) => line.length > 0)
    const header = JSON.parse(lines[0])
    return { id: header.id ?? id, cwd: header.cwd, lines: lines.length }
  } catch (error) {
    return { error: String(error?.message ?? error) }
  }
}

const planned = []
const skipped = []
const sessionsRoot = path.join(home, 'sessions')
for (const project of fs.readdirSync(sessionsRoot, { withFileTypes: true })) {
  if (!project.isDirectory()) continue
  const projectDir = path.join(sessionsRoot, project.name)
  for (const entry of fs.readdirSync(projectDir, { withFileTypes: true })) {
    if (!entry.isDirectory() || !entry.name.startsWith('session-')) continue
    const id = entry.name
    if (archived.has(id) || accounted.has(id)) continue
    const parsed = parseSession(path.join(projectDir, id), id)
    if (parsed.error) {
      skipped.push(`${id}: ${parsed.error}`)
      continue
    }
    if (parsed.lines <= 1) {
      skipped.push(`${id}: blank session`)
      continue
    }
    const workspaceId = workspaceForCwd(parsed.cwd)
    if (workspaceId === undefined) {
      skipped.push(`${id}: cwd not owned by a Workspace (${parsed.cwd})`)
      continue
    }
    planned.push({ workspaceId, id, cwd: parsed.cwd, lines: parsed.lines })
  }
}

if (planned.length === 0) {
  console.log('No ungrouped non-blank Sessions match a Workspace directory. Nothing to do.')
} else {
  console.log(`${apply ? 'Attaching' : 'Would attach (dry run)'} ${planned.length} Session(s):`)
  for (const item of planned) console.log(`  ${item.id} -> ${item.workspaceId} (${item.cwd})`)
}
if (skipped.length) {
  console.log('Skipped:')
  for (const reason of skipped) console.log(`  ${reason}`)
}

if (apply && planned.length > 0) {
  for (const item of planned) {
    const record = workspaces[item.workspaceId]
    if (!record.sessionIds.includes(item.id)) record.sessionIds.unshift(item.id)
    record.updatedAt = new Date().toISOString()
  }
  const stamp = new Date().toISOString().replace(/[:.]/g, '-')
  const backup = `${file}.bak-${stamp}`
  fs.copyFileSync(file, backup)
  const tmp = `${file}.tmp-${process.pid}`
  fs.writeFileSync(tmp, JSON.stringify(doc, null, 2) + '\n')
  fs.renameSync(tmp, file)
  console.log(`Wrote ${file} (backup: ${backup})`)
  console.log('Restart the DSH Lite engine now so the new Workspace membership is loaded.')
} else if (apply) {
  console.log('Nothing written.')
}
