const fs = require('fs')
const os = require('os')
const path = require('path')

const DEFAULT_WORKSPACE_ROOT = path.join(os.homedir(), 'xunlian-ide-workspace')

function sanitizeFolderName(name) {
  return String(name || 'problem')
    .replace(/[<>:"/\\|?*\x00-\x1f]/g, '_')
    .replace(/\s+/g, '_')
    .replace(/_+/g, '_')
    .replace(/^_+|_+$/g, '')
    .slice(0, 48) || 'problem'
}

function problemFolderName(problem) {
  const prefix = `${problem.platform || 'OJ'}${problem.code || ''}`.replace(/[^A-Za-z0-9_-]/g, '')
  const suffix = sanitizeFolderName(problem.title || '')
  return suffix ? `${prefix}_${suffix}` : prefix || 'problem'
}

function buildCppTemplate({ problem, taskId = '' }) {
  const platform = problem.platform || 'CF'
  const code = problem.code || ''
  const title = problem.title || code
  const url = problem.url || ''
  return [
    `// @xunlian problemId:${problem.id || ''} platform:${platform} code:${code} taskId:${taskId || ''}`,
    `// 题目: ${platform} ${code} · ${title}`,
    url ? `// 链接: ${url}` : '// 链接: 循练训练题库',
    `// 说明: 写完代码后，直接点击桌面右下角「毛怪桌宠」即可本地测样例 + 防罚时审查 + 一键提交 OJ！`,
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
  ].join('\n')
}

function buildReadmeMarkdown({ problem, statement }) {
  const st = statement || {}
  const lines = [
    `# ${problem.platform || ''} ${problem.code || ''} · ${problem.title || ''}`,
    '',
    `- **平台**: ${problem.platform === 'LG' ? '洛谷 (Luogu)' : 'Codeforces'}`,
    `- **难度**: ${problem.rating ? `CF ${problem.rating}` : (problem.difficulty || '见原题')}`,
    `- **时间限制**: ${st.timeLimitMs || 2000} ms ｜ **内存限制**: ${st.memoryLimitMb || 256} MB`,
    problem.tags && problem.tags.length ? `- **标签**: ${problem.tags.join(' / ')}` : '',
    problem.url ? `- **原题链接**: ${problem.url}` : '',
    '',
    '## 题目描述',
    '',
    st.description || '暂无题面描述，请点击原题链接查看。',
    '',
    '## 输入格式',
    '',
    st.input || '见题目描述。',
    '',
    '## 输出格式',
    '',
    st.output || '见题目描述。',
    '',
  ].filter((line) => line !== undefined)

  const samples = Array.isArray(st.samples) ? st.samples : []
  if (samples.length) {
    lines.push('## 官方样例', '')
    samples.forEach((s, idx) => {
      lines.push(`### 样例 #${idx + 1}`, '', '**输入**', '```text', String(s.input || '').trimEnd(), '```', '')
      lines.push('**输出**', '```text', String(s.output || '').trimEnd(), '```', '')
    })
  }
  if (st.hint) {
    lines.push('## 说明 / 提示', '', st.hint, '')
  }
  return lines.join('\n')
}

function normalizeSamples(statement) {
  const raw = Array.isArray(statement?.samples) ? statement.samples : []
  return raw.map((s) => ({
    input: String(s.input ?? ''),
    expected: String(s.output ?? s.expected ?? ''),
  }))
}

function prepareProblemWorkspace({
  problem,
  statement,
  taskId = '',
  rootDir = DEFAULT_WORKSPACE_ROOT,
  overwrite = false,
  starterCode = '',
}) {
  const workspaceRoot = rootDir || DEFAULT_WORKSPACE_ROOT
  fs.mkdirSync(workspaceRoot, { recursive: true })
  const dirName = problemFolderName(problem)
  const dirPath = path.join(workspaceRoot, dirName)
  fs.mkdirSync(dirPath, { recursive: true })

  const codePath = path.join(dirPath, 'main.cpp')
  const readmePath = path.join(dirPath, 'README.md')
  const metaPath = path.join(dirPath, '.xunlian-problem.json')

  const samples = normalizeSamples(statement)
  const meta = {
    problemId: problem.id || '',
    taskId: taskId || '',
    platform: problem.platform || 'CF',
    code: problem.code || '',
    title: problem.title || '',
    url: problem.url || '',
    rating: problem.rating ?? null,
    difficulty: problem.difficulty || '',
    tags: Array.isArray(problem.tags) ? problem.tags : [],
    timeLimitMs: Number(statement?.timeLimitMs) || 2000,
    memoryLimitMb: Number(statement?.memoryLimitMb) || 256,
    samples,
    statementSource: statement?.source || '',
    codePath,
    readmePath,
    updatedAt: new Date().toISOString(),
  }

  fs.writeFileSync(metaPath, JSON.stringify(meta, null, 2), 'utf8')
  fs.writeFileSync(readmePath, buildReadmeMarkdown({ problem, statement }), 'utf8')
  if (overwrite || !fs.existsSync(codePath)) {
    const initialContent =
      typeof starterCode === 'string' && starterCode.trim()
        ? starterCode
        : buildCppTemplate({ problem, taskId })
    fs.writeFileSync(codePath, initialContent, 'utf8')
  }

  return {
    workspaceRoot,
    dirPath,
    codePath,
    readmePath,
    metaPath,
    meta,
  }
}

function parseMetaForFile(filePath, contentOverride = null) {
  if (!filePath || typeof filePath !== 'string') return null
  const dir = path.dirname(filePath)
  const metaPath = path.join(dir, '.xunlian-problem.json')
  let meta = null
  if (fs.existsSync(metaPath)) {
    try {
      meta = JSON.parse(fs.readFileSync(metaPath, 'utf8'))
      // A sibling such as brute.cpp is not the entry point recorded in this directory.
      const entry = path.basename(meta.codePath || 'main.cpp')
      if (path.relative(path.join(dir, entry), filePath)) meta = null
    } catch {
      meta = null
    }
  }

  let text = typeof contentOverride === 'string' ? contentOverride : ''
  if (!text && fs.existsSync(filePath)) {
    try {
      text = fs.readFileSync(filePath, 'utf8')
    } catch {
      text = ''
    }
  }

  const headerLine = text.split(/\r?\n/, 3).find((l) => l.includes('@xunlian'))
  const header = {}
  if (headerLine) {
    for (const key of ['problemId', 'platform', 'code', 'taskId']) {
      const m = headerLine.match(new RegExp(`${key}:([^\\s]+)`))
      if (m) header[key] = m[1]
    }
  }

  if (!meta && !header.problemId && !header.code) {
    // Try inferring CF/LG code from filename or parent folder name
    const probe = /^main\.(cpp|cc|cxx|c)$/i.test(path.basename(filePath))
      ? path.basename(dir)
      : path.basename(filePath)
    const cf = probe.match(/(?:CF[-_]?)?(\d{3,5}[A-Za-z]\d?)\b/i)
    const lg = probe.match(/\b(P\d{4,5}|B\d{4})\b/i)
    if (lg) {
      header.platform = 'LG'
      header.code = lg[1].toUpperCase()
      header.problemId = `LG-${header.code}`
    } else if (cf) {
      header.platform = 'CF'
      header.code = cf[1].toUpperCase()
      const split = header.code.match(/^(\d+)([A-Z]\d?)$/)
      if (split) header.problemId = `CF-${split[1]}-${split[2]}`
    } else {
      return null
    }
  }

  return {
    problemId: meta?.problemId || header.problemId || '',
    taskId: meta?.taskId || header.taskId || '',
    platform: (meta?.platform || header.platform || 'CF').toUpperCase(),
    code: (meta?.code || header.code || '').toUpperCase(),
    title: meta?.title || header.code || path.basename(filePath),
    url: meta?.url || '',
    timeLimitMs: Number(meta?.timeLimitMs) || 2000,
    memoryLimitMb: Number(meta?.memoryLimitMb) || 256,
    samples: Array.isArray(meta?.samples) ? meta.samples : [],
    filePath,
    fileName: path.basename(filePath),
  }
}

module.exports = {
  DEFAULT_WORKSPACE_ROOT,
  prepareProblemWorkspace,
  parseMetaForFile,
  buildCppTemplate,
  buildReadmeMarkdown,
}
