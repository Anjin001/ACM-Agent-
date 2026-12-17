import assert from 'node:assert/strict'
import { test } from 'node:test'
import { detectEdits, editSignal, sampleSignal, pairSignal } from '../../desktop/debug-trace.mjs'

const first = (a, b, l) => detectEdits(a, b, l)[0]?.kind
test('match the same expression and keep its real line number', () => {
  const a = 'int main(){\n// check\n  auto i = std::lower_bound(a, a+n, x);\n}'
  const b = '\n' + a.replace('lower','upper')
  assert.deepEqual(detectEdits(a, b), [{kind: 'BOUND_UP', before: 3, after: 4}])
  assert.equal(first(b, a), 'BOUND_DOWN')
  assert.equal(first('i = bisect_left(a,x)', 'i=bisect_right(a, x)', 'python'), 'BISECT_UP')
  assert.equal(first('while (l < r) {', 'while(l<=r){'), 'INCLUDE')
  assert.equal(first('if (a >= b):', 'if a > b:', 'python'), 'ALTERED')
  assert.equal(first('if (a >= b):', 'if (a > b):', 'python'), 'EXCLUDE')
})
test('comments, literals, cosmetic edits and unrelated lines cannot trigger a cause', () => {
  for (const [a,b,l] of [
    ['', 'auto x=upper_bound(a,b,c);'],
    ['/*\nlower_bound(a,b,c)\n*/', '/*\nupper_bound(a,b,c)\n*/'],
    ['cout << "lower_bound(a,b,c)";', 'cout<<"upper_bound(a,b,c)";'],
    ['i = 1 # bisect_left(a,b)', 'i=1 # bisect_right(a,b)', 'python'],
    ['x=lower_bound(a,b,v);', 'y=upper_bound(a,b,v);'],
    ['cout<<a;', 'cout<=a;'],
    ['int n;','int n; // long long n;'],
    ['int n;', 'x'.repeat(250000)]
  ]) assert.equal(editSignal(detectEdits(a,b,l)), null)
})
test('overflow, index, output, precision and loop repairs are distinguished', () => {
  for (const [a,b,key] of [
    ['int ans=0;', 'long long ans = 0;', 'WIDEN'],
    ['ans=a*b;', 'ans=1LL*a*b;', 'PRODUCT'],
    ['int mid=(l+r)/2;', 'int mid=l+(r-l)/2;', 'MIDPOINT'],
    ['a[i]+=1;', 'a[i-1]+=1;', 'INDEX'],
    ['x=a%m;', 'x=(a%m+m)%m;', 'MODULO'],
    ['cout<<n<<endl;', "cout<<n<<'\\n';", 'FLUSH'],
    ['if(x==y){','if(abs(x-y)<1e-9){','EPSILON'],
    ['while(t--){\nsolve();\n}', 'while(t--){\nv.clear();\nsolve();\n}', 'CLEAR']
  ]) assert.equal(first(a,b), key, b)
})
const tests = [{input: 'private-input', expected: '2 2 9'}]
const result = (verdict,actual) => ({
  ok: true, stage: 'done', results: [{ verdict, actual, expected: tests[0].expected, stderr: 'private-log' }]
})
test('a replay requires the same input, expected output and time budget without sending any of them', async () => {
  const wa = await sampleSignal(result('WA','2 1 9'), tests, [], 1000)
  assert.equal(wa.difference,'less')
  assert.equal(wa.first,2)
  assert.match(wa.suite,/^[0-9a-f]{64}$/)
  assert.doesNotMatch(JSON.stringify(wa), /private|2 2 9|2 1 9/)
  const ac = limit => sampleSignal(result('AC','2 2 9'), tests, [], limit)
  assert.equal((await ac(1000)).suite, wa.suite)
  assert.notEqual((await ac(2000)).suite, wa.suite)
  for (const changed of [{...tests[0], input:'private-input '}, {...tests[0], expected:'2 2 8'}]) {
    assert.notEqual((await sampleSignal(result('WA','2 1 9'), [changed], [], 1000)).suite, wa.suite)
  }
  assert.equal((await sampleSignal(result('WA','2 2'), tests, [], 1000)).difference,'short')
  assert.equal((await sampleSignal(result('WA','2 2 9 10'), tests, [], 1000)).difference,'long')
})
test('toolchain, unchecked output and failures of the oracle or generator are excluded', async () => {
  for (const stage of ['validate','toolchain','compile']) {
    assert.equal(await sampleSignal({...result('WA',''), stage}, tests, [], 1), null)
  }
  assert.equal(await sampleSignal(result('DONE','1'),tests,[],1),null)
  for (const stage of ['generator','brute','compile']) {
    assert.equal(pairSignal({ok:true, stage, executedRounds:5},[]),null)
  }
  const hack = pairSignal({ok:true, stage:'hacked', executedRounds:7,
    hackCase:{verdict:'WA',input:'SECRET',expected:'-3',actual:'5'}},[])
  assert.equal(hack.difference,'more')
  assert.equal(hack.suite,'')
  assert.doesNotMatch(JSON.stringify(hack), /SECRET/)
})

test('output signatures for overflow and off-by-one require exact integer witnesses', async () => {
  const probe = (actual,expected) => pairSignal({ok:true,stage:'hacked',executedRounds:1,
    hackCase:{ verdict:'WA',actual,expected }},[]).difference
  assert.equal(probe('-1794967296','2500000000'),'wrap32')
  assert.equal(probe('-1794967295','2500000000'),'less')
  assert.equal(probe('0 1 2','1 2 3'),'oneLess')
  assert.equal(probe('2 3 4','1 2 3'),'oneMore')
  assert.equal(probe('2 3','1 2'),'more')
  assert.equal(probe('2 3 3','1 2 3'),'more')
  assert.equal(probe('2 3 4','1 2 x'),'more')
})

test('only semantic deltas, never operands or source text, reach automatic AI diagnosis', () => {
  for (const [a,b,kind] of [
    ['dp[i] = min(previous, cost);','dp[i]=max(previous,cost);','MIN_TO_MAX'],
    ['ans=max(best,cnt);','ans=min(best,cnt);','MAX_TO_MIN'],
    ['if (secret && valid) return;','if (secret || valid) return;','AND_TO_OR'],
    ['if (secret || valid) return;','if (secret && valid) return;','OR_TO_AND'],
    ['while (i >= 0) {','while (i <= 0) {','COMPARE_FLIP'],
  ]) {
    const value=editSignal(detectEdits(a,b))
    assert.deepEqual(value.patches,[{kind,before:1,after:1}])
    assert.doesNotMatch(JSON.stringify(value),/secret|previous|cost|cnt|valid/)
  }
})
