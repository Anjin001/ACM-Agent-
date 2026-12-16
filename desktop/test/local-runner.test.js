const { test } = require('node:test')
const assert = require('node:assert/strict')
const { detectToolchains, runSamples } = require('../local-runner')

test('only checked and matching samples count as passed', async (t) => {
  if (!(await detectToolchains()).python.available) return t.skip('Requires Python 3')
  const run = (...outputs) => runSamples({
    language: 'python', code: 'print("actual")', tests: outputs.map(expected => ({ expected })),
  })
  const unchecked = await run('   ')
  assert.equal(unchecked.results[0].verdict, 'DONE')
  assert.equal(unchecked.allPassed, false)
  assert.equal(unchecked.passedCount, 0)
  assert.match(unchecked.message, /未核对/)

  const mixed = await run('actual', '', 'different')
  assert.deepEqual(mixed.results.map(r => r.verdict), ['AC', 'DONE', 'WA'])
  assert.equal(mixed.passedCount, 1)
  assert.equal(mixed.uncheckedCount, 1)
  assert.equal(mixed.allPassed, false)
  assert.equal((await run('actual', 'actual')).allPassed, true)
})

test('a batch with a mismatch after the limit is rejected before execution', async () => {
  const tests = Array.from({ length: 17 }, (_, i) => ({ expected: i === 16 ? 'different' : 'actual' }))
  const result = await runSamples({ language: 'python', code: 'print("actual")', tests })
  assert.equal(result.stage, 'validate')
  assert.equal(result.ok, false)
  assert.match(result.message, /16/)
  assert.deepEqual(result.results, [])
})
