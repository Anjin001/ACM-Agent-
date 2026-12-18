import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

const root = fileURLToPath(new URL('../../', import.meta.url))
const resources = 'backend/src/main/resources'
const read = (base, name) => JSON.parse(readFileSync(join(base, resources, name + '.json'), 'utf8'))

test('an offline catalog refresh retains all local exercises and reports actual counts', t => {
  const scratch = mkdtempSync(join(tmpdir(), 'xunlian-catalog-'))
  t.after(() => rmSync(scratch, { recursive:true, force:true }))
  mkdirSync(join(scratch, resources), { recursive:true })
  mkdirSync(join(scratch, 'scripts'))
  for (const file of ['topics.mjs','seed-catalog.mjs']) {
    copyFileSync(join(root, 'scripts', file), join(scratch, 'scripts', file))
  }
  const original = read(root, 'catalog')
  const problems = original.filter(p => p.platform === 'CF').map(p => {
    const [, contest, index] = p.id.split('-')
    return { contestId:Number(contest), index, name:p.title, tags:p.sourceTags, rating:p.rating }
  })
  writeFileSync(join(scratch, 'cf.json'), JSON.stringify({ status:'OK', result:{ problems } }))
  execFileSync(process.execPath, ['scripts/seed-catalog.mjs','cf.json'], { cwd:scratch })
  const updated = read(scratch, 'catalog')
  const luogu = items => items.filter(p => p.platform === 'LG')
  assert.deepEqual(luogu(updated), luogu(original))
  assert.deepEqual(updated.map(p => p.id), original.map(p => p.id))
  assert.equal(new Set(updated.map(p => p.id)).size, updated.length)
  assert.deepEqual(read(scratch, 'topics'), read(root, 'topics'))
  for (const base of [scratch, root]) {
    const info = read(base, 'catalog-info')
    assert.equal(info.cf, problems.length)
    assert.equal(info.luogu, luogu(original).length)
    assert.equal(info.topics, read(base, 'topics').length)
  }
})
