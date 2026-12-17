// Shared by the browser editor, desktop runner and IDE pre-submit check. Only structured
// summaries leave the current process. No raw source, sample I/O or paths in a trace.
// Keep line numbers but remove comments, literals and insignificant space. Work is bounded
// even for pasted generated programs. This is a conservative recognizer, not a parser.
function cleanLines(code, python) {
  const result = []
  let block = ''
  const lines = code.split(/\r?\n/, 10000)
  for (let j = 0; j < lines.length; j++) {
    const row = lines[j]
    let text = ''
    for (let i = 0; i < row.length; i++) {
      const c = row[i]
      if (block) {
        const end = row.indexOf(block, i)
        if (end < 0) break
        i = end + block.length - 1
        block = ''
      } else if (python ? c === '#' : row.startsWith('//', i)) break
      else if (!python && row.startsWith('/*', i)) {
        block = '*/'
        i++
      } else if (c === '"' || c === "'") {
        if (python && row.startsWith(c.repeat(3), i)) {
          block = c.repeat(3)
          i += 2
        } else {
          text += row.startsWith(c + '\\n' + c, i) ? '@NL' : '@'
          while (++i < row.length && row[i] !== c) {
            if (row[i] === '\\') i++
          }
        }
      } else text += c
    }
    text = text.trim().replace(/\s+/g, ' ').replace(/ *([^a-zA-Z0-9_ ]) */g, '$1')
    if (text && text.length <= 1800 && !text.startsWith('#include')) result.push({ n: j + 1, text })
  }
  return result
}

export function detectEdits(before, after, language = '') {
  if (!before.trim() || !after.trim() || before === after || Math.max(before.length, after.length) > 240000) return []
  const python = language.toLowerCase().includes('py') || (!language && /(^|\n)\s*(from bisect|import |def |print\(|# )/.test(after))
  const a = cleanLines(before, python), b = cleanLines(after, python)
  if (!a.length || !b.length) return []
  const old = new Set(a.map(l => l.text)), now = new Set(b.map(l => l.text))
  const removed = a.filter(row => !now.has(row.text))
  const added = b.filter(row => !old.has(row.text))
  if (!removed.length && !added.length) return []
  const patches = []
  const add = (kind, line, prior) => {
    if (patches.length < 3 && !patches.some(p => p.kind === kind))
      patches.push({ kind, before: prior?.n ?? 0, after: line.n })
  }
  const index = new Map(removed.map(l => [l.text, l]))
  for (const line of added.slice(0, 350)) {
    const s = line.text
    // Match the unchanged part of the *same* expression instead of comparing keyword counts.
    const match = (kind, original) => {
      const prior = index.get(original)
      if (prior && s !== original) add(kind, line, prior)
    }
    match('BOUND_UP', s.replace(/\bupper_bound\(/g, 'lower_bound('))
    match('BOUND_DOWN', s.replace(/\blower_bound\(/g, 'upper_bound('))
    match('BISECT_UP', s.replace(/\bbisect_right\(/g, 'bisect_left('))
    match('BISECT_DOWN', s.replace(/\bbisect_left\(/g, 'bisect_right('))
    // Facts without a local diagnosis template. Never send identifier names or expression text.
    match('MIN_TO_MAX', s.replace(/\bmax\(/g, 'min('))
    match('MAX_TO_MIN', s.replace(/\bmin\(/g, 'max('))
    if (/\b(if|while|for|return)\b|\?/.test(s)) {
      match('AND_TO_OR', s.replace(/\|\|/g, '&&'))
      match('OR_TO_AND', s.replace(/&&/g, '||'))
      match('COMPARE_FLIP', s.replace(/(?<![<>-])[<>](?![<>])/g, ch => ch === '<' ? '>' : '<'))
      match('INCLUDE', s.replace(/(?<![<>])([<>])=/g, '$1'))
      match('EXCLUDE', s.replace(/(?<![<>])([<>])(?![<>=])/g, '$1='))
    }
    if (s.includes('*')) match('PRODUCT', s.replace(/(?:\b1(?:LL|ll|L|l)\*|\((?:long long|long|int64_t|__int128)\))/, ''))
    match('WIDEN', s.replace(/\b(long long|int64_t|long|__int128)\b/g, 'int'))
    match('INDEX', s.replace(/\[(\w+)[+-]1\]/g, '[$1]'))
    for (const delta of ['+1','-1']) match('INDEX', s.replace(/\[(\w+)\]/g, '[$1'+delta+']'))
    match('FLUSH', s.replace('@NL', 'endl'))
    match('FLUSH', s.replace('@NL', 'std::endl'))
    match('MIDPOINT', s.replace(/\b(\w+)\+\((\w+)-\1\)\/2/, '($1+$2)/2'))
    match('MODULO', s.replace(/\((\w+)%(\w+)\+\2\)%\2/, '$1%$2'))
    match('EPSILON', s.replace(/(?:std::)?f?abs\((\w+)-(\w+)\)<(?:=)?(?:eps|1[eE]-\d+)/i, '$1==$2'))
    if (patches.length >= 3) break
  }
  // New statements need supporting context from the old version.
  const priorText = a.map(row => row.text).join('\n')
  const context = a.some(row => row.text.length > 6 && now.has(row.text))
  if (context) for (const line of added.slice(0,350)) {
    const s = line.text
    if (/\.clear\(\)/.test(s) && /\b(for|while)\b/.test(priorText)) add('CLEAR', line)
    if (/\bsort\(/.test(s) && /\b(lower_bound|upper_bound|binary_search|bisect_left|bisect_right)\(/.test(priorText)) add('SORT', line)
    if (/\bsync_with_stdio\((?:false|0)\)/.test(s) && /\bcin\b/.test(priorText)) add('FAST_IO', line)
    if (/\bif\(\w+(?:!=|>)\w+\[\w+\]\)continue/.test(s) && /priority_queue/.test(priorText)) add('STALE_QUEUE', line)
  }
  if (!patches.length) patches.push({ kind: 'ALTERED', before: removed[0]?.n ?? 0, after: added[0]?.n ?? 0 })
  return patches
}

function event(source, result, patches) {
  const id = globalThis.crypto.randomUUID?.() ?? 'xxxxxxxx-xxxx-4xxx-8xxx-xxxxxxxxxxxx'.replace(/x/g,
    () => (globalThis.crypto.getRandomValues(new Uint8Array(1))[0] & 15).toString(16))
  return { id, source, result, patches, total: 0, first: 0, difference: '', suite: '' }
}

export function editSignal(patches) {
  return patches.some(p => p.kind !== 'ALTERED') ? event('editor', 'edit', patches) : null
}

function difference(e, actual, expected) {
  if (actual.length + expected.length > 600000) return
  const a = actual.trim().match(/\S+/g) ?? [], b = expected.trim().match(/\S+/g) ?? []
  for (let i = 0; i < Math.max(a.length,b.length); i++) {
    if (a[i] === b[i]) continue
    e.first = i + 1
    const x = Number(a[i]), y = Number(b[i])
    e.difference = i >= a.length ? 'short' : i >= b.length ? 'long'
      : !Number.isFinite(x) || !Number.isFinite(y) || x === y ? 'unequal' : x < y ? 'less' : 'more'
    if (a.length === b.length && a.length <= 2048 && (e.difference === 'less' || e.difference === 'more')) {
      const integer = /^-?\d{1,18}$/
      if (integer.test(a[i]) && integer.test(b[i]) && BigInt.asIntN(32, BigInt(b[i])) === BigInt(a[i])
          && BigInt(a[i]) !== BigInt(b[i])) {
        e.difference = 'wrap32'
      } else if (a.length >= 3 && a.every((v, j) => integer.test(v) && integer.test(b[j]))) {
        const offset = BigInt(a[i]) - BigInt(b[i])
        if ((offset === 1n || offset === -1n) && a.every((v, j) => BigInt(v)-BigInt(b[j]) === offset))
          e.difference = offset < 0 ? 'oneLess' : 'oneMore'
      }
    }
    break
  }
}

// A per-window salt prevents small example inputs from being recovered by a dictionary
// lookup. We only claim a replay within this window with identical inputs, oracles and limit.
let salt = ''
export async function sampleSignal(res, tests, patches, limit) {
  if (res.stage !== 'done' || !res.ok || !tests.length || res.results.length !== tests.length) return null
  const fail = res.results.find(row => ['WA','TLE','RE'].includes(row.verdict))
  if (!fail && !res.results.every(row => row.verdict === 'AC')) return null
  const e = event('samples', !fail ? 'pass' : fail.verdict === 'WA' ? 'wa' : fail.verdict === 'TLE' ? 'tle' : 're', patches)
  e.total = tests.length
  if (e.result === 'wa' && fail) difference(e, fail.actual, fail.expected)
  if (crypto.subtle && tests.every(t => t.expected.trim()) && tests.reduce((n, t) => n + t.input.length + t.expected.length, 0) < 1000000) {
    salt ||= e.id + crypto.getRandomValues(new Uint32Array(4)).join(':')
    const data = JSON.stringify([salt, limit, tests.map(t => [t.input,t.expected])])
    const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(data))
    e.suite = Array.from(new Uint8Array(bytes), b => b.toString(16).padStart(2, '0')).join('')
  }
  return e
}

export function pairSignal(res, patches) {
  if (!res.ok || !res.executedRounds) return null
  const hack = res.stage === 'hacked' && res.hackCase
  if (!hack && (res.stage !== 'done' || !res.allPassed)) return null
  const e = event('pair', !hack ? 'pass' : hack.verdict === 'WA' ? 'wa' : hack.verdict === 'TLE' ? 'tle' : 're', patches)
  e.total = res.executedRounds
  if (hack && hack.verdict === 'WA') difference(e, hack.actual, hack.expected)
  return e
}
