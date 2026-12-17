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

test('C++ replays a repeated-value boundary failure, checks the fix, and preserves compiler errors', async (t) => {
  if (!(await detectToolchains()).cpp.available) return t.skip('Requires g++')
  const tests = [
    { input: '4\n2  3 3 5\n1\n3\n', expected: '3\n' },
    { input: '4\n2 3 3 5\n4\n1\n2\n4\n5\n', expected: '0\n1\n3\n4\n' },
  ]
  const incorrect = [
    '#include <algorithm>', '#include <iostream>',
    'int main() { int a[4], n, q, x; std::cin >> n;',
    'for (int i = 0; i < n; ++i) std::cin >> a[i];',
    'std::cin >> q; while (q--) { std::cin >> x;',
    'std::cout << std::lower_bound(a, a+n, x) - a << std::endl; } }',
  ].join('\n')
  const run = code => runSamples({ language: 'cpp', code, tests, timeLimitMs: 5000 })
  const broken = await run(incorrect)
  assert.equal(broken.stage, 'done', broken.compilerError || broken.message)
  assert.deepEqual(broken.results.map(v => v.verdict), ['WA', 'WA'])
  assert.equal(broken.results[0].actual.trim(), '1')
  const fixed = await run(incorrect.replace('lower_bound', 'upper_bound'))
  assert.equal(fixed.allPassed, true, fixed.compilerError || fixed.message)
  assert.equal(fixed.results[0].actual.trim(), '3')
  const syntax = await run('int main( {')
  assert.equal(syntax.stage, 'compile')
  assert.ok(syntax.compilerError)
  assert.deepEqual(syntax.results, [])
})
