const vscode = require('vscode')
const http = require('http')
const fs = require('fs')
const path = require('path')
const { buildTemplateManagerHtml } = require('./template-panel')

function getBridgeBase() {
  const cfg = vscode.workspace.getConfiguration('xunlian')
  return String(cfg.get('bridgeUrl') || 'http://127.0.0.1:10043').replace(/\/+$/, '')
}

function getCustomWorkspaceRoot() {
  const cfg = vscode.workspace.getConfiguration('xunlian')
  return String(cfg.get('workspaceRoot') || '').trim()
}

function bridgeRequest(method, urlPath, body) {
  return new Promise((resolve, reject) => {
    const base = getBridgeBase()
    const target = new URL(`${base}${urlPath.startsWith('/') ? urlPath : '/' + urlPath}`)
    const payload = body !== undefined ? JSON.stringify(body) : null
    const req = http.request(
      {
        hostname: target.hostname,
        port: target.port,
        path: target.pathname + target.search,
        method,
        timeout: 8000,
        headers: payload
          ? {
              'Content-Type': 'application/json',
              'Content-Length': Buffer.byteLength(payload),
            }
          : {},
      },
      (res) => {
        let raw = ''
        res.on('data', (chunk) => (raw += chunk.toString('utf8')))
        res.on('end', () => {
          let parsed = null
          try {
            parsed = raw ? JSON.parse(raw) : null
          } catch {
            parsed = { raw }
          }
          if (res.statusCode >= 200 && res.statusCode < 300) {
            resolve(parsed)
          } else {
            reject(new Error(parsed?.error || parsed?.message || `HTTP ${res.statusCode}`))
          }
        })
      },
    )
    req.on('timeout', () => {
      req.destroy(new Error('连接循练桌面端超时'))
    })
    req.on('error', (err) => reject(err))
    if (payload) req.write(payload)
    req.end()
  })
}

function fileKey(p) {
  const resolved = path.resolve(p)
  return process.platform === 'win32' ? resolved.toLowerCase() : resolved
}

function parseXunlianContextFromDoc(doc) {
  if (!doc || doc.uri.scheme !== 'file') return null
  const filePath = doc.uri.fsPath
  const ext = path.extname(filePath).toLowerCase()
  if (!['.cpp', '.cc', '.cxx', '.c'].includes(ext)) return null

  const text = doc.getText()
  const headerLine = text.split(/\r?\n/, 4).find((line) => line.includes('@xunlian'))
  const header = {}
  if (headerLine) {
    for (const key of ['problemId', 'platform', 'code', 'taskId']) {
      const m = headerLine.match(new RegExp(`${key}:([^\\s]+)`))
      if (m) header[key] = m[1]
    }
  }

  let meta = null
  const metaPath = path.join(path.dirname(filePath), '.xunlian-problem.json')
  if (fs.existsSync(metaPath)) {
    try {
      meta = JSON.parse(fs.readFileSync(metaPath, 'utf8'))
      // Metadata belongs to the entry file, not every scratch file beside it.
      const entry = path.basename(meta.codePath || 'main.cpp')
      if (fileKey(path.join(path.dirname(filePath), entry)) !== fileKey(filePath)) meta = null
    } catch {
      meta = null
    }
  }

  if (!meta && !header.problemId && !header.code) return null

  return {
    problemId: meta?.problemId || header.problemId || '',
    taskId: meta?.taskId || header.taskId || '',
    platform: (meta?.platform || header.platform || 'CF').toUpperCase(),
    code: (meta?.code || header.code || '').toUpperCase(),
    title: meta?.title || header.code || path.basename(filePath),
    url: meta?.url || '',
    filePath,
    fileName: path.basename(filePath),
    dirty: doc.isDirty,
    content: text,
    editor: 'vscode',
  }
}

function escapeHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function formatTextBlocks(text) {
  const safe = escapeHtml(text || '')
  return safe
    .split(/\n{2,}/)
    .map((block) => `<p>${block.replace(/\n/g, '<br/>')}</p>`)
    .join('')
}

function buildStatementHtml({ problem, statement, taskStatus = '' }) {
  const isLg = String(problem?.platform || 'CF').toUpperCase() === 'LG'
  const platName = isLg ? '洛谷 Luogu' : 'Codeforces'
  const badgeClass = isLg ? 'badge-lg' : 'badge-cf'
  const diffText = problem?.rating ? `CF ${problem.rating}` : (problem?.difficulty || '见原题')
  const tags = Array.isArray(problem?.tags) ? problem.tags : []
  const samples = Array.isArray(statement?.samples) ? statement.samples : []
  const doneBadge =
    taskStatus && taskStatus !== 'todo'
      ? `<span class="chip chip-done">✓ 已完成</span>`
      : `<span class="chip chip-todo">训练中</span>`

  const samplesHtml = samples.length
    ? samples
        .map(
          (s, i) => `
      <div class="sample-card">
        <div class="sample-head">
          <span>样例 #${i + 1}</span>
          <button class="copy-btn" data-copy="${escapeHtml(s.input || '')}">复制输入</button>
        </div>
        <div class="sample-grid">
          <div>
            <div class="sample-label">输入</div>
            <pre>${escapeHtml(String(s.input || '').trimEnd())}</pre>
          </div>
          <div>
            <div class="sample-label">输出</div>
            <pre>${escapeHtml(String(s.output || s.expected || '').trimEnd())}</pre>
          </div>
        </div>
      </div>`,
        )
        .join('')
    : `<div class="empty-note">暂无结构化样例，可点击上方「原题链接」查看，或在毛怪提交时运行静态检查。</div>`

  const hintHtml = statement?.hint
    ? `<section class="card"><h3>说明 / 提示</h3><div class="prose">${formatTextBlocks(statement.hint)}</div></section>`
    : ''

  const sourceTag =
    statement?.source === 'builtin-cache'
      ? '离线内置题面缓存'
      : statement?.source === 'codeforces'
        ? 'Codeforces 官方题面'
        : statement?.source === 'luogu'
          ? '洛谷题面'
          : '题面摘要'

  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <style>
    :root {
      color-scheme: light dark;
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      padding: 18px 20px 28px;
      font-family: var(--vscode-font-family, "Microsoft YaHei UI", system-ui, sans-serif);
      font-size: 13.5px;
      line-height: 1.65;
      color: var(--vscode-editor-foreground);
      background: var(--vscode-editor-background);
    }
    .header {
      padding-bottom: 14px;
      border-bottom: 1px solid var(--vscode-panel-border, rgba(128,128,128,.25));
      margin-bottom: 16px;
    }
    .top-row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 8px;
      margin-bottom: 8px;
    }
    .badge {
      padding: 2px 9px;
      border-radius: 99px;
      font-size: 11px;
      font-weight: 800;
      color: #fff;
    }
    .badge-cf { background: linear-gradient(135deg, #2563eb, #0284c7); }
    .badge-lg { background: linear-gradient(135deg, #16a34a, #0d9488); }
    .chip {
      padding: 2px 8px;
      border-radius: 99px;
      font-size: 11px;
      font-weight: 600;
      border: 1px solid var(--vscode-panel-border, rgba(128,128,128,.3));
      background: var(--vscode-editorWidget-background);
    }
    .chip-done {
      background: rgba(34, 197, 94, 0.16);
      border-color: rgba(34, 197, 94, 0.45);
      color: #22c55e;
    }
    .chip-todo {
      background: rgba(56, 189, 248, 0.14);
      border-color: rgba(56, 189, 248, 0.38);
      color: #38bdf8;
    }
    h1 {
      margin: 4px 0 8px;
      font-size: 20px;
      line-height: 1.3;
    }
    .meta-bar {
      display: flex;
      flex-wrap: wrap;
      gap: 12px;
      font-size: 12px;
      opacity: 0.85;
    }
    .meta-bar a {
      color: var(--vscode-textLink-foreground, #38bdf8);
      text-decoration: none;
      font-weight: 600;
    }
    .meta-bar a:hover { text-decoration: underline; }
    .pet-banner {
      display: flex;
      align-items: flex-start;
      gap: 12px;
      padding: 12px 14px;
      border-radius: 12px;
      margin-bottom: 16px;
      background: rgba(34, 197, 94, 0.1);
      border: 1px solid rgba(34, 197, 94, 0.35);
      transition: background 0.2s ease, border-color 0.2s ease;
    }
    .pet-banner.tone-running {
      background: rgba(56, 189, 248, 0.12);
      border-color: rgba(56, 189, 248, 0.45);
    }
    .pet-banner.tone-ac {
      background: rgba(34, 197, 94, 0.18);
      border-color: rgba(34, 197, 94, 0.68);
    }
    .pet-banner.tone-fail {
      background: rgba(239, 68, 68, 0.14);
      border-color: rgba(239, 68, 68, 0.52);
    }
    .pet-banner-icon {
      font-size: 20px;
      flex-shrink: 0;
      margin-top: 1px;
    }
    .pet-banner-body {
      flex: 1;
      min-width: 0;
    }
    .pet-banner-title {
      font-weight: 700;
      font-size: 13.5px;
      margin-bottom: 3px;
    }
    .pet-banner-sub {
      font-size: 12px;
      opacity: 0.9;
      white-space: pre-wrap;
    }
    .verdict-steps {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
      margin-top: 8px;
    }
    .v-pill {
      padding: 2px 8px;
      border-radius: 99px;
      font-size: 11px;
      font-weight: 700;
      background: rgba(128, 128, 128, 0.16);
    }
    .v-pill.ok {
      background: rgba(34, 197, 94, 0.22);
      color: #22c55e;
    }
    .v-pill.err {
      background: rgba(239, 68, 68, 0.22);
      color: #ef4444;
    }
    .v-pill.run {
      background: rgba(56, 189, 248, 0.22);
      color: #38bdf8;
    }
    .card {
      margin-bottom: 14px;
      padding: 13px 15px;
      border-radius: 10px;
      background: var(--vscode-sideBar-background, rgba(128,128,128,.06));
      border: 1px solid var(--vscode-panel-border, rgba(128,128,128,.2));
    }
    .card h3 {
      margin: 0 0 8px;
      font-size: 14px;
      letter-spacing: 0.01em;
    }
    .prose p { margin: 0 0 8px; }
    .prose p:last-child { margin-bottom: 0; }
    .sample-card {
      margin-bottom: 10px;
      border-radius: 8px;
      overflow: hidden;
      border: 1px solid var(--vscode-panel-border, rgba(128,128,128,.25));
      background: var(--vscode-editor-background);
    }
    .sample-card:last-child { margin-bottom: 0; }
    .sample-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 6px 10px;
      font-size: 12px;
      font-weight: 700;
      background: var(--vscode-editorWidget-background, rgba(128,128,128,.1));
      border-bottom: 1px solid var(--vscode-panel-border, rgba(128,128,128,.2));
    }
    .copy-btn {
      border: 1px solid var(--vscode-button-border, transparent);
      background: var(--vscode-button-secondaryBackground, rgba(128,128,128,.2));
      color: var(--vscode-button-secondaryForeground, inherit);
      padding: 2px 9px;
      border-radius: 6px;
      font-size: 11.5px;
      cursor: pointer;
    }
    .copy-btn:hover { opacity: 0.88; }
    .sample-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
      gap: 10px;
      padding: 10px;
    }
    .sample-label {
      font-size: 11px;
      font-weight: 700;
      opacity: 0.72;
      margin-bottom: 4px;
    }
    pre {
      margin: 0;
      padding: 8px 10px;
      border-radius: 6px;
      overflow-x: auto;
      overflow-wrap: anywhere;
      font-family: var(--vscode-editor-font-family, "JetBrains Mono", Consolas, monospace);
      font-size: 12.5px;
      line-height: 1.45;
      background: var(--vscode-textCodeBlock-background, rgba(0,0,0,.18));
    }
    .empty-note {
      font-size: 12.5px;
      opacity: 0.78;
    }
    .footer-note {
      margin-top: 14px;
      font-size: 11.5px;
      opacity: 0.65;
      display: flex;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 8px;
    }
  </style>
</head>
<body>
  <header class="header">
    <div class="top-row">
      <span class="badge ${badgeClass}">${escapeHtml(platName)}</span>
      <span class="chip">${escapeHtml(diffText)}</span>
      ${doneBadge}
      ${tags.map((t) => `<span class="chip">${escapeHtml(t)}</span>`).join('')}
    </div>
    <h1>${escapeHtml(problem?.code || '')} · ${escapeHtml(problem?.title || '')}</h1>
    <div class="meta-bar">
      <span>⏱ 时间限制：${statement?.timeLimitMs || 2000} ms</span>
      <span>💾 内存限制：${statement?.memoryLimitMb || 256} MB</span>
      <span>🧪 官方样例：${samples.length} 组</span>
      ${problem?.url ? `<a href="${escapeHtml(problem.url)}">打开原题页 ↗</a>` : ''}
    </div>
  </header>

  <div id="live-verdict-card" class="pet-banner">
    <div id="live-icon" class="pet-banner-icon">🐾</div>
    <div class="pet-banner-body">
      <div id="live-title" class="pet-banner-title">毛怪桌宠已同步锁定本题（C++20）</div>
      <div id="live-sub" class="pet-banner-sub">在左侧 <code>main.cpp</code> 写完代码后，直接点击右下角<strong>毛怪桌宠「🚀 提交」</strong>：自动保存 → 本地测样例 + 防罚时检查 → 静默提交至 ${escapeHtml(platName)}，评测结果将实时回显在此处！</div>
      <div id="live-steps" class="verdict-steps"></div>
    </div>
  </div>

  <section class="card">
    <h3>题目描述</h3>
    <div class="prose">${formatTextBlocks(statement?.description || '暂无描述')}</div>
  </section>

  <section class="card">
    <h3>输入格式</h3>
    <div class="prose">${formatTextBlocks(statement?.input || '见题目描述')}</div>
  </section>

  <section class="card">
    <h3>输出格式</h3>
    <div class="prose">${formatTextBlocks(statement?.output || '见题目描述')}</div>
  </section>

  <section class="card">
    <h3>官方样例</h3>
    ${samplesHtml}
  </section>

  ${hintHtml}

  <div class="footer-note">
    <span>题面来源：${escapeHtml(sourceTag)}</span>
    <span>循练 ACM · IDE 与毛怪桌宠实时联动</span>
  </div>

  <script>
    const vscode = acquireVsCodeApi();
    document.querySelectorAll('.copy-btn').forEach((btn) => {
      btn.addEventListener('click', () => {
        const text = btn.getAttribute('data-copy') || '';
        vscode.postMessage({ type: 'copy', text });
        const old = btn.textContent;
        btn.textContent = '已复制 ✓';
        setTimeout(() => { btn.textContent = old; }, 1200);
      });
    });

    const card = document.getElementById('live-verdict-card');
    const iconEl = document.getElementById('live-icon');
    const titleEl = document.getElementById('live-title');
    const subEl = document.getElementById('live-sub');
    const stepsEl = document.getElementById('live-steps');

    function renderSteps(pills) {
      stepsEl.innerHTML = '';
      if (!Array.isArray(pills)) return;
      pills.forEach((p) => {
        const sp = document.createElement('span');
        sp.className = 'v-pill ' + (p.tone || '');
        sp.textContent = p.text;
        stepsEl.appendChild(sp);
      });
    }

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (!msg || msg.type !== 'live-status') return;
      card.classList.remove('tone-running', 'tone-ac', 'tone-fail');
      if (msg.tone) card.classList.add('tone-' + msg.tone);
      if (msg.icon) iconEl.textContent = msg.icon;
      if (msg.title) titleEl.textContent = msg.title;
      if (msg.subtitle !== undefined) subEl.textContent = msg.subtitle;
      if (msg.pills) renderSteps(msg.pills);
    });
  </script>
</body>
</html>`
}

class XunlianTaskProvider {
  constructor(mode) {
    this.mode = mode // 'plan' | 'upsolving'
    this._onDidChangeTreeData = new vscode.EventEmitter()
    this.onDidChangeTreeData = this._onDidChangeTreeData.event
    this.items = []
    this.offlineMessage = ''
  }

  setData(items, offlineMessage = '') {
    this.items = Array.isArray(items) ? items : []
    this.offlineMessage = offlineMessage
    this._onDidChangeTreeData.fire()
  }

  getTreeItem(element) {
    return element
  }

  getChildren() {
    if (this.offlineMessage) {
      const tip = new vscode.TreeItem(this.offlineMessage, vscode.TreeItemCollapsibleState.None)
      tip.iconPath = new vscode.ThemeIcon('plug')
      tip.command = { command: 'xunlian.reconnect', title: '重新连接' }
      return [tip]
    }
    if (!this.items.length) {
      const empty = new vscode.TreeItem(
        this.mode === 'plan' ? '本周暂无训练计划任务' : '暂无待补 CF 题目',
        vscode.TreeItemCollapsibleState.None,
      )
      empty.iconPath = new vscode.ThemeIcon('info')
      return [empty]
    }

    return this.items.map((raw) => {
      if (this.mode === 'plan') {
        const isDone = raw.status && raw.status !== 'todo'
        const plat = raw.platform === 'LG' ? '洛谷' : 'CF'
        const label = `${plat} ${raw.code} · ${raw.title}`
        const item = new vscode.TreeItem(label, vscode.TreeItemCollapsibleState.None)
        const ratingPart = raw.rating ? `CF ${raw.rating}` : (raw.difficulty || '精选')
        item.description = isDone ? `已完成 · ${ratingPart}` : `${ratingPart} · 估 ${raw.minutes}m`
        item.tooltip = `${label}\n状态：${isDone ? '已完成' : '待训练'}\n理由：${raw.reason || '按本周计划安排'}\n点击打开题面与 C++ 模板并同步给毛怪桌宠`
        item.iconPath = isDone
          ? new vscode.ThemeIcon('pass-filled', new vscode.ThemeColor('testing.iconPassed'))
          : new vscode.ThemeIcon('circle-outline', new vscode.ThemeColor('charts.blue'))
        item.command = {
          command: 'xunlian.openProblem',
          title: '打开题目',
          arguments: [{ problemId: raw.problemId, taskId: raw.taskId, status: raw.status }],
        }
        return item
      }

      const p = raw.problem || {}
      const label = `CF ${p.code || raw.problemId} · ${p.title || ''}`
      const item = new vscode.TreeItem(label, vscode.TreeItemCollapsibleState.None)
      item.description = `${raw.attempts || 1} 发未过${p.rating ? ` · CF ${p.rating}` : ''}`
      item.iconPath = new vscode.ThemeIcon('flame', new vscode.ThemeColor('charts.orange'))
      item.command = {
        command: 'xunlian.openProblem',
        title: '打开补题',
        arguments: [{ problemId: raw.problemId, taskId: '', status: 'todo' }],
      }
      return item
    })
  }
}

class XunlianTemplateProvider {
  constructor() {
    this._onDidChangeTreeData = new vscode.EventEmitter()
    this.onDidChangeTreeData = this._onDidChangeTreeData.event
    this.catalog = { activeStarterId: '', templates: [] }
    this.offlineMessage = ''
  }

  setCatalog(catalog, offlineMessage = '') {
    this.catalog = catalog || { activeStarterId: '', templates: [] }
    this.offlineMessage = offlineMessage
    this._onDidChangeTreeData.fire()
  }

  getTreeItem(element) {
    return element
  }

  getChildren(element) {
    if (this.offlineMessage) {
      const tip = new vscode.TreeItem(this.offlineMessage, vscode.TreeItemCollapsibleState.None)
      tip.iconPath = new vscode.ThemeIcon('plug')
      tip.command = { command: 'xunlian.reconnect', title: '重新连接' }
      return [tip]
    }

    const templates = Array.isArray(this.catalog.templates) ? this.catalog.templates : []
    if (!element) {
      const active = this.catalog.activeStarter || templates.find((t) => t.isDefaultStarter)
      const editStarterItem = new vscode.TreeItem(
        `编辑初始化模板：${active ? active.name : '默认 C++20'}`,
        vscode.TreeItemCollapsibleState.None,
      )
      editStarterItem.description = '开始作答缺省源'
      editStarterItem.iconPath = new vscode.ThemeIcon('star-full', new vscode.ThemeColor('charts.green'))
      editStarterItem.tooltip = '点击直接编辑开始作答时自动生成的 C++ 初始化模板，可自由修改或切换官方模板'
      editStarterItem.command = {
        command: 'xunlian.openTemplateEditor',
        title: '编辑初始化模板',
        arguments: [active ? active.id : ''],
      }

      const gStarter = new vscode.TreeItem('开始作答初始化模板', vscode.TreeItemCollapsibleState.Expanded)
      gStarter.xunlianGroup = 'starter'
      gStarter.iconPath = new vscode.ThemeIcon('rocket')

      const gOfficial = new vscode.TreeItem('官方精选算法模板', vscode.TreeItemCollapsibleState.Collapsed)
      gOfficial.xunlianGroup = 'official-snippet'
      gOfficial.iconPath = new vscode.ThemeIcon('book')

      const customSnippets = templates.filter((t) => !t.builtin && t.kind !== 'starter')
      const gCustom = new vscode.TreeItem(
        `我的自定义模板 (${customSnippets.length})`,
        customSnippets.length > 0 ? vscode.TreeItemCollapsibleState.Expanded : vscode.TreeItemCollapsibleState.Collapsed,
      )
      gCustom.xunlianGroup = 'custom-snippet'
      gCustom.iconPath = new vscode.ThemeIcon('sparkle')

      return [editStarterItem, gStarter, gCustom, gOfficial]
    }

    let list = []
    if (element.xunlianGroup === 'starter') {
      list = templates.filter((t) => t.kind === 'starter')
    } else if (element.xunlianGroup === 'official-snippet') {
      list = templates.filter((t) => t.kind !== 'starter' && t.builtin)
    } else if (element.xunlianGroup === 'custom-snippet') {
      list = templates.filter((t) => t.kind !== 'starter' && !t.builtin)
    }

    if (!list.length) {
      const empty = new vscode.TreeItem('点击右上角「+」创建你的第一个模板', vscode.TreeItemCollapsibleState.None)
      empty.iconPath = new vscode.ThemeIcon('add')
      empty.command = { command: 'xunlian.createTemplate', title: '新建模板' }
      return [empty]
    }

    return list.map((tpl) => {
      const item = new vscode.TreeItem(tpl.name, vscode.TreeItemCollapsibleState.None)
      item.template = tpl
      if (tpl.kind === 'starter') {
        item.contextValue = tpl.isDefaultStarter ? 'xunlianStarterDefault' : 'xunlianStarter'
        item.description = tpl.isDefaultStarter
          ? (tpl.modified ? '★ 当前默认 · 已自定义' : '★ 当前默认')
          : (tpl.builtin ? (tpl.modified ? '官方 · 已自定义' : '官方') : '我的')
        item.iconPath = tpl.isDefaultStarter
          ? new vscode.ThemeIcon('star-full', new vscode.ThemeColor('charts.green'))
          : new vscode.ThemeIcon('file-code')
      } else {
        item.contextValue = 'xunlianSnippet'
        item.description = tpl.category + (tpl.modified ? ' · 已改' : '')
        item.iconPath = tpl.builtin
          ? new vscode.ThemeIcon('symbol-snippet', new vscode.ThemeColor('charts.blue'))
          : new vscode.ThemeIcon('code', new vscode.ThemeColor('charts.purple'))
      }
      item.tooltip = `${tpl.name}\n${tpl.description || ''}\n点击在模板编辑器中查看、修改、设为默认或插入代码`
      item.command = {
        command: 'xunlian.openTemplateEditor',
        title: '打开模板编辑器',
        arguments: [tpl.id],
      }
      return item
    })
  }
}

function activate(context) {
  const planProvider = new XunlianTaskProvider('plan')
  const templateProvider = new XunlianTemplateProvider()
  const upsolvingProvider = new XunlianTaskProvider('upsolving')

  vscode.window.registerTreeDataProvider('xunlian.planTasks', planProvider)
  vscode.window.registerTreeDataProvider('xunlian.templates', templateProvider)
  vscode.window.registerTreeDataProvider('xunlian.upsolving', upsolvingProvider)

  const statusBar = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 100)
  statusBar.command = 'xunlian.reconnect'
  statusBar.text = '$(sync~spin) 循练: 正在连接毛怪…'
  statusBar.tooltip = '点击刷新与循练桌面端 / 毛怪桌宠的连接'
  statusBar.show()
  context.subscriptions.push(statusBar)

  let statementPanel = null
  let templatePanel = null
  let lastCppEditor = null
  let cachedTemplates = { activeStarterId: '', templates: [] }
  let lastWorkspaceRoot = ''
  let sseReq = null
  let sseReconnectTimer = null
  let activeDebounce = null
  let disposed = false

  function resolveTargetCppEditor() {
    const active = vscode.window.activeTextEditor
    if (active && /\.(cpp|cc|cxx|c)$/i.test(active.document.uri.fsPath)) {
      lastCppEditor = active
      return active
    }
    if (lastCppEditor && !lastCppEditor.document.isClosed) {
      return lastCppEditor
    }
    const visible = vscode.window.visibleTextEditors.find((e) => /\.(cpp|cc|cxx|c)$/i.test(e.document.uri.fsPath))
    if (visible) {
      lastCppEditor = visible
      return visible
    }
    return active || null
  }

  async function refreshTemplates(silent = true) {
    try {
      const data = await bridgeRequest('GET', '/ide/templates')
      cachedTemplates = data || { activeStarterId: '', templates: [] }
      templateProvider.setCatalog(cachedTemplates, '')
      if (templatePanel) {
        templatePanel.webview.postMessage({ type: 'hydrate', catalog: cachedTemplates })
      }
      return cachedTemplates
    } catch {
      templateProvider.setCatalog({ activeStarterId: '', templates: [] }, '未连接到循练桌面端')
      if (!silent) {
        vscode.window.showWarningMessage('刷新模板库失败，请确认循练桌面客户端已启动。')
      }
      return null
    }
  }

  async function insertCodeIntoEditor(code, label = '') {
    const target = resolveTargetCppEditor()
    if (!target) {
      await vscode.env.clipboard.writeText(code)
      vscode.window.showInformationMessage('未检测到打开的 C++ 文件，已将模板代码复制到剪贴板，按 Ctrl+V 即可粘贴！')
      return
    }
    const shown = await vscode.window.showTextDocument(target.document, target.viewColumn, false)
    await shown.edit((editBuilder) => {
      editBuilder.replace(shown.selection, code)
    })
    if (label) {
      vscode.window.setStatusBarMessage(`$(check) 已插入模板：${label}`, 3000)
    }
  }

  async function applyStarterToCurrentFile(templateId = '', unsavedCode = null) {
    const target = resolveTargetCppEditor()
    if (!target) {
      vscode.window.showWarningMessage('请先打开一道题目的 main.cpp 文件，再应用初始化模板。')
      return
    }
    if (typeof unsavedCode === 'string' && unsavedCode.trim() && templateId) {
      await bridgeRequest('POST', '/ide/templates', { id: templateId, code: unsavedCode })
      await refreshTemplates(true)
    }
    const ctx = parseXunlianContextFromDoc(target.document)
    const rendered = await bridgeRequest('POST', '/ide/templates/render-starter', {
      templateId: templateId || cachedTemplates.activeStarterId || '',
      problem: ctx
        ? {
            id: ctx.problemId,
            platform: ctx.platform,
            code: ctx.code,
            title: ctx.title,
            url: ctx.url,
          }
        : undefined,
      taskId: ctx?.taskId || '',
    })
    if (!rendered?.code) return
    const shown = await vscode.window.showTextDocument(target.document, target.viewColumn, false)
    const doc = shown.document
    const fullRange = new vscode.Range(
      doc.positionAt(0),
      doc.positionAt(doc.getText().length),
    )
    await shown.edit((editBuilder) => {
      editBuilder.replace(fullRange, rendered.code)
    })
    await doc.save()
    await syncActiveEditor(shown)
    vscode.window.showInformationMessage(`已按「${rendered.templateName || '初始化模板'}」重置当前题目代码！`)
  }

  async function openTemplateManager({ selectId = '', mode = 'edit', defaultKind = 'starter' } = {}) {
    await refreshTemplates(true)
    const initialMsg = {
      type: 'hydrate',
      catalog: cachedTemplates,
      selectId: selectId || cachedTemplates.activeStarterId || '',
      mode,
      defaultKind,
    }

    if (!templatePanel) {
      templatePanel = vscode.window.createWebviewPanel(
        'xunlianTemplateManager',
        '循练 · C++ 模板与初始化缺省源管理器',
        vscode.ViewColumn.Beside,
        { enableScripts: true, retainContextWhenHidden: true },
      )
      templatePanel.onDidDispose(() => {
        templatePanel = null
      })
      templatePanel.webview.onDidReceiveMessage(async (msg) => {
        if (!msg) return
        try {
          if (msg.type === 'ready') {
            templatePanel.webview.postMessage(initialMsg)
          } else if (msg.type === 'save') {
            const res = await bridgeRequest('POST', '/ide/templates', msg.payload || {})
            cachedTemplates = res.data || cachedTemplates
            templateProvider.setCatalog(cachedTemplates, '')
            templatePanel.webview.postMessage({
              type: 'hydrate',
              catalog: cachedTemplates,
              selectId: res.id,
              toast: msg.payload?.setAsDefaultStarter ? '已保存并设为默认开始作答初始化模板 ✓' : '模板保存成功 ✓',
            })
          } else if (msg.type === 'set-starter') {
            const res = await bridgeRequest('POST', '/ide/templates/default-starter', msg.payload || {})
            cachedTemplates = res.data || cachedTemplates
            templateProvider.setCatalog(cachedTemplates, '')
            templatePanel.webview.postMessage({
              type: 'hydrate',
              catalog: cachedTemplates,
              selectId: res.activeStarterId,
              toast: '已设为开始作答初始化模板（之后打开新题将自动使用）✓',
            })
          } else if (msg.type === 'apply-starter') {
            await applyStarterToCurrentFile(msg.payload?.id || '', msg.payload?.code)
            templatePanel.webview.postMessage({
              type: 'toast',
              text: '已用该初始化模板重置当前题目文件 ✓',
            })
          } else if (msg.type === 'insert-code') {
            await insertCodeIntoEditor(msg.payload?.code || '', msg.payload?.name || '')
            templatePanel.webview.postMessage({
              type: 'toast',
              text: '已插入到当前 C++ 编辑器光标处 ✓',
            })
          } else if (msg.type === 'reset') {
            const res = await bridgeRequest('POST', '/ide/templates/reset', { id: msg.payload?.id || '' })
            cachedTemplates = res.data || cachedTemplates
            templateProvider.setCatalog(cachedTemplates, '')
            templatePanel.webview.postMessage({
              type: 'hydrate',
              catalog: cachedTemplates,
              selectId: msg.payload?.id || cachedTemplates.activeStarterId,
              toast: '已恢复为官方原版模板 ✓',
            })
          } else if (msg.type === 'delete') {
            const id = msg.payload?.id
            if (!id) return
            const res = await bridgeRequest('DELETE', `/ide/templates/${encodeURIComponent(id)}`)
            cachedTemplates = res.data || cachedTemplates
            templateProvider.setCatalog(cachedTemplates, '')
            templatePanel.webview.postMessage({
              type: 'hydrate',
              catalog: cachedTemplates,
              selectId: cachedTemplates.activeStarterId,
              toast: '已删除自定义模板 ✓',
            })
          }
        } catch (err) {
          templatePanel.webview.postMessage({
            type: 'toast',
            text: err.message || String(err),
            isErr: true,
          })
        }
      })
      templatePanel.webview.html = buildTemplateManagerHtml()
    } else {
      templatePanel.reveal(vscode.ViewColumn.Beside, false)
      templatePanel.webview.postMessage(initialMsg)
    }
  }

  function updateStatusBar(text, tooltip) {
    statusBar.text = text
    if (tooltip) statusBar.tooltip = tooltip
  }

  async function refreshTasks(silent = false) {
    try {
      const data = await bridgeRequest('GET', '/ide/tasks')
      lastWorkspaceRoot = data.workspaceRoot || lastWorkspaceRoot
      planProvider.setData(data.planTasks || [])
      upsolvingProvider.setData(data.upsolving || [])
      const ctx = data.activeContext
      if (ctx && ctx.code) {
        const plat = ctx.platform === 'LG' ? '洛谷' : 'CF'
        updateStatusBar(
          `$(hubot) 毛怪已锁定 ${plat} ${ctx.code}`,
          `写完 C++ 代码后点击右下角毛怪桌宠「🚀 提交」即可评测并提交至 ${plat}`,
        )
      } else {
        updateStatusBar(
          `$(hubot) 循练毛怪已连接 (${data.username || 'demo'})`,
          '在左侧「循练 ACM」侧边栏点开一道题开始训练',
        )
      }
      return true
    } catch (err) {
      planProvider.setData([], '未连接到循练桌面端（请先启动桌面客户端）')
      upsolvingProvider.setData([], '等待桌面端连接…')
      updateStatusBar('$(warning) 循练桌面端未连接', `无法连接到 ${getBridgeBase()}，点击重试`)
      if (!silent) {
        vscode.window.showWarningMessage(`无法连接到循练桌面端 (${getBridgeBase()})，请先运行「启动桌面客户端.bat」。`)
      }
      return false
    }
  }

  async function syncActiveEditor(editor) {
    const target = editor || vscode.window.activeTextEditor
    if (!target) return
    if (/\.(cpp|cc|cxx|c)$/i.test(target.document.uri.fsPath)) {
      lastCppEditor = target
    }
    const ctx = parseXunlianContextFromDoc(target.document)
    if (!ctx) return
    try {
      const res = await bridgeRequest('POST', '/ide/active', ctx)
      if (res?.activeContext?.code) {
        const plat = res.activeContext.platform === 'LG' ? '洛谷' : 'CF'
        updateStatusBar(
          `$(hubot) 毛怪已锁定 ${plat} ${res.activeContext.code}`,
          `当前文件：${res.activeContext.fileName} · 写完点击右下角毛怪桌宠「🚀 提交」`,
        )
      }
    } catch {
      // ignore offline transient error
    }
  }

  function showStatementWebview(payload, taskStatus = '') {
    const title = `${payload.problem.platform === 'LG' ? '洛谷' : 'CF'} ${payload.problem.code} · ${payload.problem.title}`
    if (!statementPanel) {
      statementPanel = vscode.window.createWebviewPanel(
        'xunlianStatement',
        title,
        { viewColumn: vscode.ViewColumn.Beside, preserveFocus: true },
        { enableScripts: true, retainContextWhenHidden: true },
      )
      statementPanel.onDidDispose(() => {
        statementPanel = null
      })
      statementPanel.webview.onDidReceiveMessage((msg) => {
        if (msg?.type === 'copy' && typeof msg.text === 'string') {
          void vscode.env.clipboard.writeText(msg.text)
        }
      })
    } else {
      statementPanel.title = title
      statementPanel.reveal(vscode.ViewColumn.Beside, true)
    }
    statementPanel.webview.html = buildStatementHtml({
      problem: payload.problem,
      statement: payload.statement,
      taskStatus,
    })
  }

  async function openProblem(arg) {
    const problemId = typeof arg === 'string' ? arg : arg?.problemId
    const taskId = typeof arg === 'object' ? (arg?.taskId || '') : ''
    const status = typeof arg === 'object' ? (arg?.status || '') : ''
    if (!problemId) return

    try {
      const customRoot = getCustomWorkspaceRoot()
      const res = await bridgeRequest('POST', '/ide/open', {
        problemId,
        taskId,
        workspaceRoot: customRoot || undefined,
      })
      lastWorkspaceRoot = res.workspaceRoot || lastWorkspaceRoot

      const doc = await vscode.workspace.openTextDocument(vscode.Uri.file(res.codePath))
      const editor = await vscode.window.showTextDocument(doc, {
        viewColumn: vscode.ViewColumn.One,
        preview: false,
      })
      lastCppEditor = editor

      // Place cursor nicely inside main() if it is a fresh template
      const lines = doc.getText().split(/\r?\n/)
      const tieIdx = lines.findIndex((l) => l.includes('cin.tie(nullptr)'))
      if (tieIdx >= 0 && tieIdx + 2 < lines.length) {
        const pos = new vscode.Position(tieIdx + 2, 4)
        editor.selection = new vscode.Selection(pos, pos)
        editor.revealRange(new vscode.Range(pos, pos))
      }

      showStatementWebview(res, status)
      const plat = res.problem.platform === 'LG' ? '洛谷' : 'CF'
      updateStatusBar(
        `$(hubot) 毛怪已锁定 ${plat} ${res.problem.code}`,
        `写完后请直接点击右下角毛怪桌宠「🚀 提交」`,
      )
    } catch (err) {
      vscode.window.showErrorMessage(`打开训练题失败：${err.message || err}`)
    }
  }

  async function handleSaveRequest(data) {
    const targetPath = data?.filePath
    const requestId = data?.requestId
    if (!requestId || typeof targetPath !== 'string' || !targetPath) return
    // Every connected editor receives this event. Only the window that owns the file may reply.
    const doc = vscode.workspace.textDocuments.find(
      d => !d.isClosed && d.uri.scheme === 'file' && fileKey(d.uri.fsPath) === fileKey(targetPath),
    )
    if (!doc) return
    let saved = false
    try {
      saved = (!doc.isDirty || await doc.save()) && !doc.isClosed && !doc.isDirty
    } catch {
      // Report the failure so a stale disk version is never treated as the latest edit.
    }
    try {
      await bridgeRequest('POST', '/ide/save-ack', { requestId, filePath: doc.uri.fsPath, saved })
    } catch {
      // ignore
    }
  }

  function connectSse() {
    if (disposed) return
    clearTimeout(sseReconnectTimer)
    if (sseReq) {
      try {
        sseReq.destroy()
      } catch {
        // ignore
      }
      sseReq = null
    }

    const base = getBridgeBase()
    let target
    try {
      target = new URL(`${base}/ide/events`)
    } catch {
      return
    }

    sseReq = http.get(
      {
        hostname: target.hostname,
        port: target.port,
        path: target.pathname,
        headers: { Accept: 'text/event-stream' },
      },
      (res) => {
        if (res.statusCode !== 200) {
          res.resume()
          scheduleReconnect()
          return
        }
        void refreshTasks(true)
        void refreshTemplates(true)
        void syncActiveEditor()

        let buffer = ''
        res.on('data', (chunk) => {
          buffer += chunk.toString('utf8')
          let idx
          while ((idx = buffer.indexOf('\n\n')) !== -1) {
            const rawFrame = buffer.slice(0, idx)
            buffer = buffer.slice(idx + 2)
            let eventName = 'message'
            let dataStr = ''
            for (const line of rawFrame.split(/\r?\n/)) {
              if (line.startsWith('event:')) eventName = line.slice(6).trim()
              else if (line.startsWith('data:')) dataStr += line.slice(5).trim()
            }
            if (!dataStr) continue
            let payload = {}
            try {
              payload = JSON.parse(dataStr)
            } catch {
              continue
            }

            if (eventName === 'request-save') {
              void handleSaveRequest(payload)
            } else if (eventName === 'tasks-updated') {
              void refreshTasks(true)
            } else if (eventName === 'templates-updated') {
              void refreshTemplates(true)
            } else if (eventName === 'submit-progress') {
              if (payload.stage === 'checking') {
                updateStatusBar(`$(sync~spin) 毛怪评测中: ${payload.code || ''}`)
                if (statementPanel) {
                  statementPanel.webview.postMessage({
                    type: 'live-status',
                    tone: 'running',
                    icon: '⏳',
                    title: `正在编译 C++20 并跑本地样例 + 静态防罚时检查…`,
                    subtitle: `目标题目：${payload.platform || ''} ${payload.code || ''}`,
                    pills: [{ text: '① 本地样例评测中', tone: 'run' }],
                  })
                }
              } else if (payload.stage === 'cancelled') {
                updateStatusBar('$(warning) ' + payload.text)
                statementPanel?.webview.postMessage({
                  type: 'live-status', tone: 'fail', icon: '⚠', title: payload.text,
                  subtitle: '本次评测已取消，未提交到原站。', pills: [],
                })
              } else if (payload.stage === 'local-passed' && payload.autoSubmitOj === false) {
                updateStatusBar('$(check) ' + payload.code + ' 本地样例通过')
                statementPanel?.webview.postMessage({
                  type: 'live-status', tone: 'ok', icon: '✓', title: '本地样例全部通过',
                  subtitle: '本次仅执行本地评测。', pills: [],
                })
              } else if (payload.stage === 'local-passed') {
                updateStatusBar(`$(sync~spin) ${payload.code || ''} 本地通过 · 正在静默交 OJ…`)
                if (statementPanel) {
                  const warn =
                    payload.findingsCount > 0 && payload.topFindings?.[0]
                      ? `静态提醒 L${payload.topFindings[0].line}：${payload.topFindings[0].message}`
                      : '静态防罚时检查 0 隐患'
                  statementPanel.webview.postMessage({
                    type: 'live-status',
                    tone: 'running',
                    icon: '🚀',
                    title: `本地全通过！毛怪正在后台静默提交至 ${payload.platform === 'LG' ? '洛谷' : 'Codeforces'}…`,
                    subtitle: warn,
                    pills: [
                      { text: `① 本地样例 ${payload.passedCount}/${payload.totalCount} AC (${payload.compileMs || 0}ms)`, tone: 'ok' },
                      { text: `② 静态检查 ${payload.findingsCount || 0} 处提醒`, tone: payload.findingsCount ? '' : 'ok' },
                      { text: '③ 静默提交 OJ 中', tone: 'run' },
                    ],
                  })
                }
              } else if (payload.stage === 'local-failed') {
                updateStatusBar(`$(error) ${payload.code || ''} 本地 ${payload.localVerdict || '未通过'}`)
                if (statementPanel) {
                  let detail = payload.sampleMessage || ''
                  if (payload.localVerdict === 'CE') {
                    detail = payload.compilerError || '编译错误'
                  } else if (payload.firstFail) {
                    detail = `第 ${payload.firstFail.index} 组样例 ${payload.firstFail.verdict} · 期望「${String(payload.firstFail.expected || '').trim()}」 实际「${String(payload.firstFail.actual || '').trim()}」`
                  }
                  if (payload.topFindings?.[0]) {
                    detail += (detail ? '\n' : '') + `代码隐患 L${payload.topFindings[0].line}：${payload.topFindings[0].message}`
                  }
                  statementPanel.webview.postMessage({
                    type: 'live-status',
                    tone: 'fail',
                    icon: '🛑',
                    title: `毛怪防罚时拦截：本地 ${payload.localVerdict || 'WA'}（未消耗 OJ 罚时）`,
                    subtitle: detail || '请修正代码后再次点击毛怪桌宠「🚀 提交」',
                    pills: [
                      { text: `① 本地结果：${payload.localVerdict || 'FAIL'} (${payload.passedCount || 0}/${payload.totalCount || 0})`, tone: 'err' },
                    ],
                  })
                }
              }
            } else if (eventName === 'oj-status') {
              const plat = payload.platform === 'LG' ? '洛谷' : 'Codeforces'
              if (payload.phase === 'judging') {
                updateStatusBar(`$(sync~spin) ${plat} 评测中: ${payload.problem?.code || ''}`)
              } else if (payload.phase === 'error' || payload.phase === 'timeout') {
                updateStatusBar(`$(warning) ${plat} 提交提示`)
              }
              if (statementPanel && payload.text) {
                const isErr = payload.phase === 'error' || payload.phase === 'timeout'
                statementPanel.webview.postMessage({
                  type: 'live-status',
                  tone: isErr ? 'fail' : 'running',
                  icon: isErr ? '⚠️' : '📡',
                  title: isErr ? `${plat} 提交反馈` : `${plat} 实时进度`,
                  subtitle: payload.text,
                  pills: [
                    { text: '① 本地校验通过', tone: 'ok' },
                    { text: isErr ? '③ 提交中断' : `③ ${plat} 实时追踪中`, tone: isErr ? 'err' : 'run' },
                  ],
                })
              }
            } else if (eventName === 'oj-verdict') {
              void refreshTasks(true)
              const code = payload.problem?.code || ''
              const stats = payload.timeMs ? `${payload.timeMs}ms${payload.memoryKb ? ` · ${payload.memoryKb}KB` : ''}` : ''
              if (payload.accepted) {
                updateStatusBar(`$(pass-filled) ${payload.platform} ${code} AC! ${stats}`)
                if (statementPanel) {
                  statementPanel.webview.postMessage({
                    type: 'live-status',
                    tone: 'ac',
                    icon: '🎉',
                    title: `${payload.platform} ${code} Accepted！${stats ? `（${stats}）` : ''}`,
                    subtitle: '毛怪已放飞 AC 气球并自动标记本周训练任务完成！',
                    pills: [
                      { text: '① 本地样例 AC', tone: 'ok' },
                      { text: `② ${payload.platform} Accepted`, tone: 'ok' },
                      { text: '③ 训练计划已同步', tone: 'ok' },
                    ],
                  })
                }
                vscode.window.showInformationMessage(
                  `🎉 ${payload.platform} ${code} Accepted！${stats} 毛怪已同步完成本周训练任务！`,
                )
              } else {
                updateStatusBar(`$(error) ${payload.platform} ${code} ${payload.verdict || ''}`)
                if (statementPanel) {
                  statementPanel.webview.postMessage({
                    type: 'live-status',
                    tone: 'fail',
                    icon: '❌',
                    title: `${payload.platform} ${code} 判题：${payload.verdict || '未通过'}`,
                    subtitle: stats ? `运行资源：${stats} · 可在毛怪桌宠中一键问卡点思路` : '可在毛怪桌宠中一键问卡点思路或继续修改重交',
                    pills: [
                      { text: '① 本地样例通过', tone: 'ok' },
                      { text: `② ${payload.platform} ${payload.verdict || 'WA'}`, tone: 'err' },
                    ],
                  })
                }
              }
            }
          }
        })

        res.on('end', () => scheduleReconnect())
        res.on('error', () => scheduleReconnect())
      },
    )

    sseReq.on('error', () => {
      scheduleReconnect()
    })
  }

  function scheduleReconnect() {
    if (disposed) return
    clearTimeout(sseReconnectTimer)
    sseReconnectTimer = setTimeout(() => connectSse(), 4000)
  }

  context.subscriptions.push(
    vscode.commands.registerCommand('xunlian.refreshTasks', () => {
      void refreshTemplates(true)
      return refreshTasks(false)
    }),
    vscode.commands.registerCommand('xunlian.refreshTemplates', () => refreshTemplates(false)),
    vscode.commands.registerCommand('xunlian.openProblem', (arg) => openProblem(arg)),
    vscode.commands.registerCommand('xunlian.openTemplateEditor', (arg) => {
      const id = typeof arg === 'string' ? arg : (arg?.template?.id || '')
      return openTemplateManager({ selectId: id, mode: 'edit' })
    }),
    vscode.commands.registerCommand('xunlian.createTemplate', () =>
      openTemplateManager({ mode: 'create', defaultKind: 'starter' }),
    ),
    vscode.commands.registerCommand('xunlian.insertTemplate', async (arg) => {
      const tpl = arg?.template
      if (tpl?.code) {
        await insertCodeIntoEditor(tpl.code, tpl.name)
        return
      }
      await refreshTemplates(true)
      const picks = (cachedTemplates.templates || []).map((t) => ({
        label: t.name,
        description: `${t.category}${t.builtin ? ' · 官方' : ' · 我的'}`,
        template: t,
      }))
      const picked = await vscode.window.showQuickPick(picks, { placeHolder: '选择要插入光标处的 C++ 模板' })
      if (picked?.template?.code) {
        await insertCodeIntoEditor(picked.template.code, picked.template.name)
      }
    }),
    vscode.commands.registerCommand('xunlian.setDefaultStarter', async (arg) => {
      const id = typeof arg === 'string' ? arg : (arg?.template?.id || '')
      if (!id) return
      try {
        await bridgeRequest('POST', '/ide/templates/default-starter', { id })
        await refreshTemplates(true)
        vscode.window.showInformationMessage(`已将「${arg?.template?.name || id}」设为开始作答初始化模板！`)
      } catch (err) {
        vscode.window.showErrorMessage(`设置初始化模板失败：${err.message || err}`)
      }
    }),
    vscode.commands.registerCommand('xunlian.applyStarterToCurrentFile', async (arg) => {
      const id = typeof arg === 'string' ? arg : (arg?.template?.id || '')
      try {
        await applyStarterToCurrentFile(id)
      } catch (err) {
        vscode.window.showErrorMessage(`重置当前题目代码失败：${err.message || err}`)
      }
    }),
    vscode.commands.registerCommand('xunlian.reconnect', async () => {
      const ok = await refreshTasks(false)
      if (ok) {
        await refreshTemplates(true)
        connectSse()
        await syncActiveEditor()
        vscode.window.showInformationMessage('已连接循练桌面端与毛怪桌宠！')
      }
    }),
    vscode.commands.registerCommand('xunlian.openWorkspaceFolder', async () => {
      const dir = getCustomWorkspaceRoot() || lastWorkspaceRoot
      if (!dir) {
        await refreshTasks(true)
      }
      const target = getCustomWorkspaceRoot() || lastWorkspaceRoot
      if (!target) {
        vscode.window.showWarningMessage('尚未获取到本地工作区目录，请先启动循练桌面端。')
        return
      }
      fs.mkdirSync(target, { recursive: true })
      await vscode.commands.executeCommand('vscode.openFolder', vscode.Uri.file(target), false)
    }),
    vscode.window.onDidChangeActiveTextEditor((editor) => {
      // A pending edit from the previous tab must not reselect it after a switch.
      clearTimeout(activeDebounce)
      void syncActiveEditor(editor)
    }),
    vscode.workspace.onDidSaveTextDocument((doc) => {
      const active = vscode.window.activeTextEditor
      if (active && active.document === doc) {
        clearTimeout(activeDebounce)
        void syncActiveEditor(active)
      }
    }),
    vscode.workspace.onDidChangeTextDocument((event) => {
      const active = vscode.window.activeTextEditor
      if (!active || active.document !== event.document) return
      clearTimeout(activeDebounce)
      activeDebounce = setTimeout(() => {
        void syncActiveEditor(active)
      }, 600)
    }),
    {
      dispose() {
        disposed = true
        clearTimeout(sseReconnectTimer)
        clearTimeout(activeDebounce)
        if (sseReq) {
          try {
            sseReq.destroy()
          } catch {
            // ignore
          }
        }
      },
    },
  )

  void refreshTasks(true)
  void refreshTemplates(true)
  connectSse()
}

function deactivate() {}

module.exports = {
  activate,
  deactivate,
}
