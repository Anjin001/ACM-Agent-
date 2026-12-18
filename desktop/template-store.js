const fs = require('fs')
const path = require('path')
const { randomUUID } = require('node:crypto')

const OFFICIAL_TEMPLATES = [
  {
    id: 'official-starter-clean',
    name: '官方 · 竞赛简洁 C++20',
    kind: 'starter',
    category: '初始化模板',
    builtin: true,
    description: '标准单测 C++20 缺省源，含快速输入输出，适合大多数 CF / 洛谷题目。',
    code: [
      '// @xunlian problemId:{{PROBLEM_ID}} platform:{{PLATFORM}} code:{{CODE}} taskId:{{TASK_ID}}',
      '// 题目: {{PLATFORM}} {{CODE}} · {{TITLE}}',
      '// 链接: {{URL}}',
      '',
      '#include <bits/stdc++.h>',
      'using namespace std;',
      '',
      'int main() {',
      '    ios::sync_with_stdio(false);',
      '    cin.tie(nullptr);',
      '',
      '    ',
      '    return 0;',
      '}',
      '',
    ].join('\n'),
  },
  {
    id: 'official-starter-multitest',
    name: '官方 · 多测 solve() + i64 防溢出',
    kind: 'starter',
    category: '初始化模板',
    builtin: true,
    description: '适合 Codeforces Div.2/3 多组数据题，预置 i64 / INF 与独立 solve() 函数。',
    code: [
      '// @xunlian problemId:{{PROBLEM_ID}} platform:{{PLATFORM}} code:{{CODE}} taskId:{{TASK_ID}}',
      '// 题目: {{PLATFORM}} {{CODE}} · {{TITLE}}',
      '// 链接: {{URL}}',
      '',
      '#include <bits/stdc++.h>',
      'using namespace std;',
      '',
      'using i64 = long long;',
      'constexpr i64 INF = 4e18;',
      '',
      'void solve() {',
      '    int n;',
      '    if (!(cin >> n)) return;',
      '    ',
      '}',
      '',
      'int main() {',
      '    ios::sync_with_stdio(false);',
      '    cin.tie(nullptr);',
      '    int T = 1;',
      '    cin >> T;',
      '    while (T--) solve();',
      '    return 0;',
      '}',
      '',
    ].join('\n'),
  },
  {
    id: 'official-starter-icpc',
    name: '官方 · ICPC 常用宏与本地调试模板',
    kind: 'starter',
    category: '初始化模板',
    builtin: true,
    description: '预置 all(x)、chmin/chmax、长整型别名，兼顾代码速度与可读性。',
    code: [
      '// @xunlian problemId:{{PROBLEM_ID}} platform:{{PLATFORM}} code:{{CODE}} taskId:{{TASK_ID}}',
      '// 题目: {{PLATFORM}} {{CODE}} · {{TITLE}}',
      '// 链接: {{URL}}',
      '',
      '#include <bits/stdc++.h>',
      'using namespace std;',
      '',
      'using ll = long long;',
      'using pii = pair<int, int>;',
      '#define all(x) (x).begin(), (x).end()',
      'template <class T> bool chmin(T& a, const T& b) { return b < a ? (a = b, true) : false; }',
      'template <class T> bool chmax(T& a, const T& b) { return a < b ? (a = b, true) : false; }',
      '',
      'int main() {',
      '    ios::sync_with_stdio(false);',
      '    cin.tie(nullptr);',
      '',
      '    ',
      '    return 0;',
      '}',
      '',
    ].join('\n'),
  },
  {
    id: 'official-snippet-bsearch',
    name: '官方 · 整数二分（防溢出中点）',
    kind: 'snippet',
    category: '二分',
    builtin: true,
    description: '防 (l+r)/2 溢出的整数二分答案模板（最小满足 check 的位置）。',
    code: [
      'auto check = [&](long long mid) -> bool {',
      '    // TODO: 判断 mid 是否可行',
      '    return true;',
      '};',
      'long long l = 0, r = 1e9;',
      'while (l < r) {',
      '    long long mid = l + (r - l) / 2;',
      '    if (check(mid)) r = mid;',
      '    else l = mid + 1;',
      '}',
      '// 此时 l 即为最小可行解',
      '',
    ].join('\n'),
  },
  {
    id: 'official-snippet-grid-bfs',
    name: '官方 · 网格四方向 BFS',
    kind: 'snippet',
    category: '搜索',
    builtin: true,
    description: '适用于连通块、迷宫最短路、闭合圈染色（如洛谷 P1162）。',
    code: [
      'const int dx[4] = {-1, 1, 0, 0};',
      'const int dy[4] = {0, 0, -1, 1};',
      'queue<pair<int, int>> q;',
      'q.push({sx, sy});',
      'vis[sx][sy] = 1;',
      'while (!q.empty()) {',
      '    auto [x, y] = q.front();',
      '    q.pop();',
      '    for (int d = 0; d < 4; ++d) {',
      '        int nx = x + dx[d], ny = y + dy[d];',
      '        if (nx < 0 || nx >= n || ny < 0 || ny >= m) continue;',
      '        if (vis[nx][ny]) continue;',
      '        vis[nx][ny] = 1;',
      '        q.push({nx, ny});',
      '    }',
      '}',
      '',
    ].join('\n'),
  },
  {
    id: 'official-snippet-dsu',
    name: '官方 · 并查集 DSU',
    kind: 'snippet',
    category: '数据结构',
    builtin: true,
    description: '路径压缩 + 按集合大小合并的通用并查集结构体。',
    code: [
      'struct DSU {',
      '    vector<int> p, sz;',
      '    explicit DSU(int n) : p(n + 1), sz(n + 1, 1) {',
      '        iota(p.begin(), p.end(), 0);',
      '    }',
      '    int find(int x) { return p[x] == x ? x : p[x] = find(p[x]); }',
      '    bool unite(int a, int b) {',
      '        a = find(a); b = find(b);',
      '        if (a == b) return false;',
      '        if (sz[a] < sz[b]) swap(a, b);',
      '        p[b] = a; sz[a] += sz[b];',
      '        return true;',
      '    }',
      '};',
      '',
    ].join('\n'),
  },
  {
    id: 'official-snippet-fenwick',
    name: '官方 · 树状数组 Fenwick Tree',
    kind: 'snippet',
    category: '数据结构',
    builtin: true,
    description: '1-indexed 单点加、前缀和与区间和查询，O(log n)。',
    code: [
      'struct Fenwick {',
      '    int n;',
      '    vector<long long> bit;',
      '    explicit Fenwick(int n) : n(n), bit(n + 1, 0) {}',
      '    void add(int i, long long v) {',
      '        for (; i <= n; i += i & -i) bit[i] += v;',
      '    }',
      '    long long sum(int i) const {',
      '        long long s = 0;',
      '        for (; i > 0; i -= i & -i) s += bit[i];',
      '        return s;',
      '    }',
      '    long long rangeSum(int l, int r) const {',
      '        return sum(r) - sum(l - 1);',
      '    }',
      '};',
      '',
    ].join('\n'),
  },
  {
    id: 'official-snippet-dijkstra',
    name: '官方 · 堆优化 Dijkstra 最短路',
    kind: 'snippet',
    category: '图论',
    builtin: true,
    description: '非负权有向/无向图单源最短路，O((n+m) log n)。',
    code: [
      'const long long INF = 4e18;',
      'vector<long long> dist(n + 1, INF);',
      'using Node = pair<long long, int>;',
      'priority_queue<Node, vector<Node>, greater<Node>> pq;',
      'dist[src] = 0;',
      'pq.push({0, src});',
      'while (!pq.empty()) {',
      '    auto [d, u] = pq.top(); pq.pop();',
      '    if (d != dist[u]) continue;',
      '    for (auto [v, w] : adj[u]) {',
      '        if (d + w < dist[v]) {',
      '            dist[v] = d + w;',
      '            pq.push({dist[v], v});',
      '        }',
      '    }',
      '}',
      '',
    ].join('\n'),
  },
  {
    id: 'official-snippet-qpow',
    name: '官方 · 快速幂与模逆元',
    kind: 'snippet',
    category: '数学',
    builtin: true,
    description: 'O(log e) 快速幂，适用于素数模数下的逆元计算。',
    code: [
      'long long qpow(long long a, long long e, long long mod) {',
      '    long long res = 1 % mod;',
      '    a %= mod;',
      '    while (e > 0) {',
      '        if (e & 1) res = (__int128)res * a % mod;',
      '        a = (__int128)a * a % mod;',
      '        e >>= 1;',
      '    }',
      '    return res;',
      '}',
      '',
    ].join('\n'),
  },
]

function createTemplateStore({ filePath }) {
  const storePath = filePath

  function defaultState() {
    return {
      activeStarterId: 'official-starter-clean',
      officialOverrides: {},
      customTemplates: [],
    }
  }

  function loadRaw({ forWrite = false } = {}) {
    try {
      const parsed = JSON.parse(fs.readFileSync(storePath, 'utf8'))
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed) ||
          (parsed.customTemplates !== undefined &&
            (!Array.isArray(parsed.customTemplates) || parsed.customTemplates.some(t => !t?.id))) ||
          (parsed.officialOverrides !== undefined && (!parsed.officialOverrides ||
            typeof parsed.officialOverrides !== 'object' || Array.isArray(parsed.officialOverrides)))) {
        throw new Error('Invalid template store')
      }
      return { ...defaultState(), ...parsed }
    } catch (err) {
      // An unreadable store must never be replaced with an empty collection.
      if (err.code !== 'ENOENT' && forWrite) {
        throw new Error('模板库读取失败，已保留原文件。请检查文件权限或恢复备份后重试。')
      }
      return defaultState()
    }
  }

  function saveRaw(state) {
    fs.mkdirSync(path.dirname(storePath), { recursive: true })
    const temp = storePath + '.' + randomUUID() + '.tmp'
    try {
      fs.writeFileSync(temp, JSON.stringify(state, null, 2), { encoding: 'utf8', flag: 'wx' })
      fs.renameSync(temp, storePath)
    } catch (err) {
      if (err.code !== 'EEXIST') fs.rmSync(temp, { force: true })
      throw err
    }
  }

  function list() {
    const state = loadRaw()
    const official = OFFICIAL_TEMPLATES.map((tpl) => {
      const overridden = typeof state.officialOverrides[tpl.id] === 'string'
      return {
        ...tpl,
        code: overridden ? state.officialOverrides[tpl.id] : tpl.code,
        defaultCode: tpl.code,
        modified: overridden,
        isDefaultStarter: state.activeStarterId === tpl.id,
      }
    })
    const custom = state.customTemplates.map((tpl) => ({
      id: String(tpl.id),
      name: String(tpl.name || '未命名模板'),
      kind: tpl.kind === 'starter' ? 'starter' : 'snippet',
      category: String(tpl.category || (tpl.kind === 'starter' ? '初始化模板' : '我的片段')),
      builtin: false,
      modified: false,
      description: String(tpl.description || ''),
      code: String(tpl.code || ''),
      updatedAt: tpl.updatedAt || '',
      isDefaultStarter: state.activeStarterId === tpl.id,
    }))

    const all = [...official, ...custom]
    const activeStarter =
      all.find((t) => t.id === state.activeStarterId) ||
      official[0]

    return {
      activeStarterId: activeStarter.id,
      activeStarter,
      templates: all,
      placeholders: ['{{PROBLEM_ID}}', '{{PLATFORM}}', '{{CODE}}', '{{TITLE}}', '{{URL}}', '{{TASK_ID}}'],
    }
  }

  function saveTemplate(payload = {}) {
    const state = loadRaw({ forWrite: true })
    const id = String(payload.id || '').trim()
    const code = String(payload.code ?? '')
    if (!code.trim()) {
      throw new Error('模板代码不能为空')
    }

    // Check if editing an official template directly (especially official starter templates!)
    const officialHit = OFFICIAL_TEMPLATES.find((t) => t.id === id)
    if (officialHit) {
      if (code === officialHit.code) {
        delete state.officialOverrides[officialHit.id]
      } else {
        state.officialOverrides[officialHit.id] = code
      }
      if (payload.setAsDefaultStarter && officialHit.kind === 'starter') {
        state.activeStarterId = officialHit.id
      }
      saveRaw(state)
      return { ok: true, id: officialHit.id, data: list() }
    }

    const idx = state.customTemplates.findIndex((t) => t.id === id)
    const current = state.customTemplates[idx]
    const name = String(payload.name ?? current?.name ?? '').trim() || '我的 C++ 模板'
    const kind = (payload.kind ?? current?.kind) === 'starter' ? 'starter' : 'snippet'
    const category = String(payload.category ?? current?.category ?? '').trim() || (kind === 'starter' ? '初始化模板' : '我的模板')
    const description = String(payload.description ?? current?.description ?? '').trim()
    const now = new Date().toISOString()

    let targetId = id
    if (idx >= 0) {
      state.customTemplates[idx] = {
        ...state.customTemplates[idx],
        name,
        kind,
        category,
        description,
        code,
        updatedAt: now,
      }
    } else {
      targetId = `custom-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`
      state.customTemplates.unshift({
        id: targetId,
        name,
        kind,
        category,
        description,
        code,
        updatedAt: now,
      })
    }

    if (payload.setAsDefaultStarter) {
      state.activeStarterId = targetId
    }
    saveRaw(state)
    return { ok: true, id: targetId, data: list() }
  }

  function deleteTemplate(id) {
    const state = loadRaw({ forWrite: true })
    const officialHit = OFFICIAL_TEMPLATES.find((t) => t.id === id)
    if (officialHit) {
      // For official templates, "reset" restores original code
      delete state.officialOverrides[officialHit.id]
      saveRaw(state)
      return { ok: true, reset: true, data: list() }
    }
    const before = state.customTemplates.length
    state.customTemplates = state.customTemplates.filter((t) => t.id !== id)
    if (state.customTemplates.length === before) {
      throw new Error('未找到指定的自定义模板')
    }
    if (state.activeStarterId === id) {
      state.activeStarterId = 'official-starter-clean'
    }
    saveRaw(state)
    return { ok: true, deleted: id, data: list() }
  }

  function setDefaultStarter({ id, code } = {}) {
    const state = loadRaw({ forWrite: true })
    const all = list().templates
    const target = all.find((t) => t.id === id)
    if (!target) {
      throw new Error('未找到对应的模板')
    }
    state.activeStarterId = target.id
    if (typeof code === 'string' && code.trim()) {
      if (target.builtin) {
        const orig = OFFICIAL_TEMPLATES.find((t) => t.id === target.id)
        if (orig && code === orig.code) delete state.officialOverrides[target.id]
        else state.officialOverrides[target.id] = code
      } else {
        const idx = state.customTemplates.findIndex((t) => t.id === target.id)
        if (idx >= 0) {
          state.customTemplates[idx].code = code
          state.customTemplates[idx].updatedAt = new Date().toISOString()
        }
      }
    }
    saveRaw(state)
    return { ok: true, activeStarterId: state.activeStarterId, data: list() }
  }

  function resetOfficialTemplate(id) {
    const state = loadRaw({ forWrite: true })
    if (id) {
      delete state.officialOverrides[id]
    } else {
      delete state.officialOverrides[state.activeStarterId]
    }
    saveRaw(state)
    return { ok: true, data: list() }
  }

  function renderStarterCode({ problem, taskId = '', templateId = '', draftCode }) {
    const catalog = list()
    const tpl = templateId ? catalog.templates.find((t) => t.id === templateId) : catalog.activeStarter
    if (!tpl) throw new Error('该模板不存在，请刷新模板库后重试')
    const hasDraft = typeof draftCode === 'string'
    const source = hasDraft ? draftCode : tpl.code
    if (!source?.trim()) throw new Error('模板代码不能为空')

    const vars = {
      PROBLEM_ID: problem?.id || '',
      PLATFORM: problem?.platform || 'CF',
      CODE: problem?.code || '',
      TITLE: problem?.title || problem?.code || '',
      URL: problem?.url || '',
      TASK_ID: taskId || '',
    }

    let rendered = source.replace(/\{\{([A-Z_]+)\}\}/g, (token, key) =>
      Object.hasOwn(vars, key) ? vars[key] : token)

    // Guarantee @xunlian metadata binding comment exists on top so MaoGuai pet always stays locked
    if (!rendered.includes('@xunlian')) {
      const bindLine = `// @xunlian problemId:${vars.PROBLEM_ID} platform:${vars.PLATFORM} code:${vars.CODE} taskId:${vars.TASK_ID}\n`
      rendered = bindLine + rendered
    }
    if (!rendered.endsWith('\n')) rendered += '\n'
    return {
      code: rendered,
      templateId: tpl.id,
      templateName: hasDraft && !templateId ? '当前草稿' : tpl.name,
      draftApplied: hasDraft,
    }
  }

  return {
    list,
    saveTemplate,
    deleteTemplate,
    setDefaultStarter,
    resetOfficialTemplate,
    renderStarterCode,
  }
}

module.exports = {
  createTemplateStore,
  OFFICIAL_TEMPLATES,
}
