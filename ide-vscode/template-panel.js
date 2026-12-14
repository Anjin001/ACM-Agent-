function buildTemplateManagerHtml() {
  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <style>
    :root { color-scheme: light dark; }
    * { box-sizing: border-box; }
    html, body {
      margin: 0;
      padding: 0;
      height: 100%;
      font-family: var(--vscode-font-family, "Microsoft YaHei UI", system-ui, sans-serif);
      font-size: 13px;
      color: var(--vscode-editor-foreground);
      background: var(--vscode-editor-background);
    }
    .layout {
      display: grid;
      grid-template-columns: 270px 1fr;
      height: 100vh;
      overflow: hidden;
    }
    @media (max-width: 720px) {
      .layout { grid-template-columns: 1fr; grid-template-rows: 220px 1fr; }
    }
    .sidebar {
      border-right: 1px solid var(--vscode-panel-border, rgba(128,128,128,.25));
      background: var(--vscode-sideBar-background, rgba(128,128,128,.05));
      display: flex;
      flex-direction: column;
      overflow: hidden;
    }
    .sb-head {
      padding: 12px;
      border-bottom: 1px solid var(--vscode-panel-border, rgba(128,128,128,.22));
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
    }
    .sb-title {
      font-weight: 800;
      font-size: 13.5px;
    }
    .btn {
      border: 1px solid var(--vscode-button-border, transparent);
      background: var(--vscode-button-secondaryBackground, rgba(128,128,128,.2));
      color: var(--vscode-button-secondaryForeground, inherit);
      border-radius: 6px;
      padding: 5px 10px;
      font-size: 12px;
      font-weight: 600;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      gap: 4px;
      white-space: nowrap;
    }
    .btn:hover { opacity: 0.9; }
    .btn.primary {
      background: var(--vscode-button-background, #0ea5e9);
      color: var(--vscode-button-foreground, #fff);
    }
    .btn.accent {
      background: #16a34a;
      color: #ffffff;
    }
    .btn.danger {
      background: rgba(239, 68, 68, 0.16);
      border-color: rgba(239, 68, 68, 0.4);
      color: #ef4444;
    }
    .sb-list {
      flex: 1;
      overflow-y: auto;
      padding: 8px;
    }
    .group-label {
      font-size: 11px;
      font-weight: 700;
      opacity: 0.68;
      padding: 8px 6px 4px;
      text-transform: uppercase;
      letter-spacing: 0.03em;
    }
    .tpl-item {
      width: 100%;
      text-align: left;
      border: 1px solid transparent;
      background: transparent;
      color: inherit;
      border-radius: 8px;
      padding: 8px 9px;
      margin-bottom: 4px;
      cursor: pointer;
      display: flex;
      flex-direction: column;
      gap: 3px;
    }
    .tpl-item:hover {
      background: var(--vscode-list-hoverBackground, rgba(128,128,128,.12));
    }
    .tpl-item.active {
      background: var(--vscode-list-activeSelectionBackground, rgba(14,165,233,.2));
      border-color: rgba(56, 189, 248, 0.45);
    }
    .tpl-name-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 6px;
      font-weight: 600;
      font-size: 12.5px;
    }
    .tpl-name-text {
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .pill {
      flex-shrink: 0;
      font-size: 10px;
      padding: 1px 6px;
      border-radius: 99px;
      font-weight: 700;
    }
    .pill.star { background: rgba(34, 197, 94, 0.2); color: #22c55e; }
    .pill.mod { background: rgba(245, 158, 11, 0.22); color: #f59e0b; }
    .pill.off { background: rgba(56, 189, 248, 0.16); color: #38bdf8; }
    .pill.me { background: rgba(168, 85, 247, 0.18); color: #c084fc; }
    .tpl-sub {
      font-size: 11px;
      opacity: 0.72;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .editor-pane {
      display: flex;
      flex-direction: column;
      height: 100%;
      overflow: hidden;
      padding: 14px 18px;
      gap: 10px;
    }
    .ed-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      flex-wrap: wrap;
    }
    .ed-heading {
      display: flex;
      align-items: center;
      gap: 8px;
      font-size: 15px;
      font-weight: 800;
    }
    .toast {
      font-size: 12px;
      padding: 4px 10px;
      border-radius: 99px;
      background: rgba(34, 197, 94, 0.18);
      color: #22c55e;
      font-weight: 600;
      display: none;
    }
    .toast.show { display: inline-block; }
    .toast.err { background: rgba(239, 68, 68, 0.18); color: #ef4444; }

    .meta-grid {
      display: grid;
      grid-template-columns: 1.5fr 1fr 1fr;
      gap: 8px;
    }
    .field {
      display: flex;
      flex-direction: column;
      gap: 4px;
    }
    .field label {
      font-size: 11.5px;
      font-weight: 600;
      opacity: 0.78;
    }
    input[type="text"], select {
      width: 100%;
      padding: 6px 9px;
      border-radius: 6px;
      border: 1px solid var(--vscode-input-border, rgba(128,128,128,.35));
      background: var(--vscode-input-background, rgba(128,128,128,.08));
      color: var(--vscode-input-foreground, inherit);
      font-size: 12.5px;
      outline: none;
    }
    input[type="text"]:focus, select:focus, textarea:focus {
      border-color: var(--vscode-focusBorder, #38bdf8);
    }
    .placeholder-bar {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 6px;
      font-size: 11.5px;
      opacity: 0.9;
    }
    .ph-chip {
      border: 1px solid var(--vscode-panel-border, rgba(128,128,128,.35));
      background: var(--vscode-editorWidget-background, rgba(128,128,128,.12));
      color: inherit;
      padding: 2px 7px;
      border-radius: 5px;
      font-family: var(--vscode-editor-font-family, Consolas, monospace);
      font-size: 11px;
      cursor: pointer;
    }
    .ph-chip:hover { border-color: #38bdf8; color: #38bdf8; }

    .code-wrap {
      flex: 1;
      display: flex;
      flex-direction: column;
      min-height: 180px;
    }
    textarea#tpl-code {
      flex: 1;
      width: 100%;
      resize: none;
      padding: 12px;
      border-radius: 8px;
      border: 1px solid var(--vscode-input-border, rgba(128,128,128,.35));
      background: var(--vscode-textCodeBlock-background, rgba(0,0,0,.22));
      color: var(--vscode-editor-foreground);
      font-family: var(--vscode-editor-font-family, "JetBrains Mono", Consolas, monospace);
      font-size: 13px;
      line-height: 1.55;
      tab-size: 4;
      outline: none;
    }
    .actions-bar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 8px;
      padding-top: 4px;
    }
    .actions-left, .actions-right {
      display: flex;
      flex-wrap: wrap;
      gap: 7px;
    }
    .hint-line {
      font-size: 11.5px;
      opacity: 0.72;
    }
  </style>
</head>
<body>
  <div class="layout">
    <aside class="sidebar">
      <div class="sb-head">
        <span class="sb-title">C++ 模板库</span>
        <button type="button" id="btn-new" class="btn primary">+ 新建</button>
      </div>
      <div id="tpl-list" class="sb-list"></div>
    </aside>

    <main class="editor-pane">
      <div class="ed-head">
        <div class="ed-heading">
          <span id="ed-title">编辑模板</span>
          <span id="ed-badge" class="pill off">官方</span>
        </div>
        <span id="toast" class="toast"></span>
      </div>

      <div class="meta-grid">
        <div class="field">
          <label for="tpl-name">模板名称</label>
          <input id="tpl-name" type="text" placeholder="例如：我的多测快读缺省源" />
        </div>
        <div class="field">
          <label for="tpl-kind">模板类型</label>
          <select id="tpl-kind">
            <option value="starter">开始作答初始化模板 (缺省源)</option>
            <option value="snippet">算法代码片段</option>
          </select>
        </div>
        <div class="field">
          <label for="tpl-cat">分类</label>
          <input id="tpl-cat" type="text" placeholder="初始化模板 / 二分 / 图论…" />
        </div>
      </div>

      <div class="field">
        <label for="tpl-desc">说明（可选）</label>
        <input id="tpl-desc" type="text" placeholder="简短记录适用场景，如：Codeforces 多测通用模板" />
      </div>

      <div id="placeholder-bar" class="placeholder-bar">
        <span>可用占位符（点按插入）：</span>
        <button type="button" class="ph-chip" data-ph="{{CODE}}">{{CODE}}</button>
        <button type="button" class="ph-chip" data-ph="{{TITLE}}">{{TITLE}}</button>
        <button type="button" class="ph-chip" data-ph="{{PLATFORM}}">{{PLATFORM}}</button>
        <button type="button" class="ph-chip" data-ph="{{URL}}">{{URL}}</button>
        <button type="button" class="ph-chip" data-ph="{{PROBLEM_ID}}">{{PROBLEM_ID}}</button>
      </div>

      <div class="code-wrap">
        <textarea id="tpl-code" spellcheck="false" placeholder="在这里自由编写你的 C++ 模板代码…"></textarea>
      </div>

      <div class="hint-line">
        💡 提示：初始化模板会自动保留 <code>@xunlian</code> 绑定头注释，无论如何修改都不会影响毛怪桌宠识别与一键提交！
      </div>

      <div class="actions-bar">
        <div class="actions-left">
          <button type="button" id="btn-save" class="btn primary">💾 保存修改</button>
          <button type="button" id="btn-set-starter" class="btn accent">⭐ 设为开始作答初始化模板</button>
          <button type="button" id="btn-apply-current" class="btn">🔄 重置当前题目为此模板</button>
          <button type="button" id="btn-insert" class="btn">📥 插入到当前光标处</button>
        </div>
        <div class="actions-right">
          <button type="button" id="btn-copy-custom" class="btn">📑 另存为我的模板</button>
          <button type="button" id="btn-reset" class="btn" style="display:none;">↩ 恢复官方原版</button>
          <button type="button" id="btn-delete" class="btn danger" style="display:none;">🗑 删除</button>
        </div>
      </div>
    </main>
  </div>

  <script>
    const vscode = acquireVsCodeApi();
    let catalog = { activeStarterId: '', templates: [] };
    let selectedId = '';
    let isCreating = false;

    const listEl = document.getElementById('tpl-list');
    const edTitleEl = document.getElementById('ed-title');
    const edBadgeEl = document.getElementById('ed-badge');
    const toastEl = document.getElementById('toast');
    const nameInput = document.getElementById('tpl-name');
    const kindSelect = document.getElementById('tpl-kind');
    const catInput = document.getElementById('tpl-cat');
    const descInput = document.getElementById('tpl-desc');
    const codeArea = document.getElementById('tpl-code');
    const phBar = document.getElementById('placeholder-bar');

    const btnNew = document.getElementById('btn-new');
    const btnSave = document.getElementById('btn-save');
    const btnSetStarter = document.getElementById('btn-set-starter');
    const btnApplyCurrent = document.getElementById('btn-apply-current');
    const btnInsert = document.getElementById('btn-insert');
    const btnCopyCustom = document.getElementById('btn-copy-custom');
    const btnReset = document.getElementById('btn-reset');
    const btnDelete = document.getElementById('btn-delete');

    let toastTimer = null;
    function showToast(text, isErr = false) {
      toastEl.textContent = text;
      toastEl.classList.toggle('err', !!isErr);
      toastEl.classList.add('show');
      clearTimeout(toastTimer);
      toastTimer = setTimeout(() => toastEl.classList.remove('show'), 3200);
    }

    function updateKindUi() {
      const isStarter = kindSelect.value === 'starter';
      phBar.style.display = isStarter ? 'flex' : 'none';
      btnSetStarter.style.display = isStarter ? 'inline-flex' : 'none';
      btnApplyCurrent.style.display = isStarter ? 'inline-flex' : 'none';
    }

    function renderList() {
      listEl.innerHTML = '';
      const starters = catalog.templates.filter((t) => t.kind === 'starter');
      const officialSnippets = catalog.templates.filter((t) => t.kind !== 'starter' && t.builtin);
      const customSnippets = catalog.templates.filter((t) => t.kind !== 'starter' && !t.builtin);

      const addGroup = (title, items) => {
        if (!items.length) return;
        const lbl = document.createElement('div');
        lbl.className = 'group-label';
        lbl.textContent = title;
        listEl.appendChild(lbl);

        items.forEach((tpl) => {
          const btn = document.createElement('button');
          btn.type = 'button';
          btn.className = 'tpl-item' + (!isCreating && tpl.id === selectedId ? ' active' : '');
          const badges = [];
          if (tpl.isDefaultStarter) badges.push('<span class="pill star">★ 默认</span>');
          if (tpl.modified) badges.push('<span class="pill mod">已改</span>');
          if (!tpl.builtin) badges.push('<span class="pill me">我的</span>');
          btn.innerHTML =
            '<div class="tpl-name-row"><span class="tpl-name-text">' + escapeHtml(tpl.name) + '</span><span>' + badges.join(' ') + '</span></div>' +
            '<div class="tpl-sub">' + escapeHtml(tpl.category + (tpl.description ? ' · ' + tpl.description : '')) + '</div>';
          btn.addEventListener('click', () => selectTemplate(tpl.id));
          listEl.appendChild(btn);
        });
      };

      addGroup('🚀 开始作答初始化模板', starters);
      addGroup('✨ 我的算法模板', customSnippets);
      addGroup('📘 官方精选算法模板', officialSnippets);
    }

    function escapeHtml(s) {
      return String(s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
    }

    function selectTemplate(id) {
      const tpl = catalog.templates.find((t) => t.id === id) || catalog.templates[0];
      if (!tpl) return;
      isCreating = false;
      selectedId = tpl.id;
      edTitleEl.textContent = tpl.name;
      edBadgeEl.className = 'pill ' + (tpl.isDefaultStarter ? 'star' : (tpl.builtin ? 'off' : 'me'));
      edBadgeEl.textContent = tpl.isDefaultStarter
        ? '★ 当前开始作答初始化模板'
        : (tpl.builtin ? (tpl.modified ? '官方模板（已自定义）' : '官方模板') : '我的模板');

      nameInput.value = tpl.name;
      nameInput.disabled = !!tpl.builtin;
      kindSelect.value = tpl.kind === 'starter' ? 'starter' : 'snippet';
      kindSelect.disabled = !!tpl.builtin;
      catInput.value = tpl.category || '';
      catInput.disabled = !!tpl.builtin;
      descInput.value = tpl.description || '';
      descInput.disabled = !!tpl.builtin;
      codeArea.value = tpl.code || '';

      btnReset.style.display = tpl.builtin && tpl.modified ? 'inline-flex' : 'none';
      btnDelete.style.display = !tpl.builtin ? 'inline-flex' : 'none';
      btnCopyCustom.style.display = tpl.builtin ? 'inline-flex' : 'none';
      updateKindUi();
      renderList();
    }

    function startNewTemplate(defaultKind = 'starter') {
      isCreating = true;
      selectedId = '';
      edTitleEl.textContent = '新建自定义 C++ 模板';
      edBadgeEl.className = 'pill me';
      edBadgeEl.textContent = '新建';
      nameInput.disabled = false;
      kindSelect.disabled = false;
      catInput.disabled = false;
      descInput.disabled = false;
      nameInput.value = defaultKind === 'starter' ? '我的专属 C++20 缺省源' : '我的自定义算法模板';
      kindSelect.value = defaultKind;
      catInput.value = defaultKind === 'starter' ? '初始化模板' : '我的模板';
      descInput.value = '';
      codeArea.value = defaultKind === 'starter'
        ? '// @xunlian problemId:{{PROBLEM_ID}} platform:{{PLATFORM}} code:{{CODE}} taskId:{{TASK_ID}}\\n// 题目: {{PLATFORM}} {{CODE}} · {{TITLE}}\\n\\n#include <bits/stdc++.h>\\nusing namespace std;\\n\\nint main() {\\n    ios::sync_with_stdio(false);\\n    cin.tie(nullptr);\\n\\n    \\n    return 0;\\n}\\n'
        : '// 在这里编写你的可复用 C++ 代码片段\\n';
      btnReset.style.display = 'none';
      btnDelete.style.display = 'none';
      btnCopyCustom.style.display = 'none';
      updateKindUi();
      renderList();
      nameInput.focus();
    }

    kindSelect.addEventListener('change', updateKindUi);

    // Support Tab key for 4-space indentation in textarea
    codeArea.addEventListener('keydown', (e) => {
      if (e.key === 'Tab') {
        e.preventDefault();
        const start = codeArea.selectionStart;
        const end = codeArea.selectionEnd;
        codeArea.value = codeArea.value.slice(0, start) + '    ' + codeArea.value.slice(end);
        codeArea.selectionStart = codeArea.selectionEnd = start + 4;
      }
    });

    document.querySelectorAll('.ph-chip').forEach((btn) => {
      btn.addEventListener('click', () => {
        const ph = btn.getAttribute('data-ph') || '';
        const start = codeArea.selectionStart;
        const end = codeArea.selectionEnd;
        codeArea.value = codeArea.value.slice(0, start) + ph + codeArea.value.slice(end);
        codeArea.selectionStart = codeArea.selectionEnd = start + ph.length;
        codeArea.focus();
      });
    });

    btnNew.addEventListener('click', () => startNewTemplate('starter'));

    btnSave.addEventListener('click', () => {
      vscode.postMessage({
        type: 'save',
        payload: {
          id: isCreating ? '' : selectedId,
          name: nameInput.value.trim(),
          kind: kindSelect.value,
          category: catInput.value.trim(),
          description: descInput.value.trim(),
          code: codeArea.value,
        },
      });
    });

    btnSetStarter.addEventListener('click', () => {
      if (isCreating) {
        vscode.postMessage({
          type: 'save',
          payload: {
            id: '',
            name: nameInput.value.trim(),
            kind: 'starter',
            category: catInput.value.trim() || '初始化模板',
            description: descInput.value.trim(),
            code: codeArea.value,
            setAsDefaultStarter: true,
          },
        });
      } else {
        vscode.postMessage({
          type: 'set-starter',
          payload: { id: selectedId, code: codeArea.value },
        });
      }
    });

    btnApplyCurrent.addEventListener('click', () => {
      vscode.postMessage({
        type: 'apply-starter',
        payload: {
          id: isCreating ? '' : selectedId,
          code: codeArea.value,
        },
      });
    });

    btnInsert.addEventListener('click', () => {
      vscode.postMessage({
        type: 'insert-code',
        payload: { code: codeArea.value, name: nameInput.value.trim() },
      });
    });

    btnCopyCustom.addEventListener('click', () => {
      vscode.postMessage({
        type: 'save',
        payload: {
          id: '',
          name: (nameInput.value.trim().replace(/^官方\s*·\s*/, '') || '模板') + '（我的定制版）',
          kind: kindSelect.value,
          category: catInput.value.trim() || '我的模板',
          description: descInput.value.trim(),
          code: codeArea.value,
        },
      });
    });

    btnReset.addEventListener('click', () => {
      if (!selectedId) return;
      vscode.postMessage({ type: 'reset', payload: { id: selectedId } });
    });

    btnDelete.addEventListener('click', () => {
      if (!selectedId) return;
      vscode.postMessage({ type: 'delete', payload: { id: selectedId } });
    });

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (!msg) return;
      if (msg.type === 'hydrate') {
        catalog = msg.catalog || { activeStarterId: '', templates: [] };
        if (msg.mode === 'create') {
          startNewTemplate(msg.defaultKind || 'starter');
        } else {
          const targetId = msg.selectId || selectedId || catalog.activeStarterId;
          selectTemplate(targetId);
        }
        if (msg.toast) showToast(msg.toast, !!msg.isErr);
      } else if (msg.type === 'toast') {
        showToast(msg.text || '', !!msg.isErr);
      }
    });

    vscode.postMessage({ type: 'ready' });
  </script>
</body>
</html>`
}

module.exports = {
  buildTemplateManagerHtml,
}
