const http = require('http')

const DEFAULT_PORT = Number(process.env.XUNLIAN_COMPANION_PORT || 10043)

function extractProblemCode(url = '', name = '') {
  const cf = url.match(/codeforces\.com\/(?:problemset\/problem|contest)\/(\d+)\/(?:problem\/)?([A-Za-z]\d?)/i)
  if (cf) return `${cf[1]}${cf[2].toUpperCase()}`
  const lg = url.match(/luogu\.com\.cn\/problem\/([A-Za-z0-9_]+)/i)
  if (lg) return lg[1].toUpperCase()
  const atc = url.match(/atcoder\.jp\/contests\/([^/]+)\/tasks\/([^/?#]+)/i)
  if (atc) return atc[2].toUpperCase()
  const titleMatch = name.match(/\b(\d{3,4}[A-Za-z]\d?|P\d{4,5})\b/)
  if (titleMatch) return titleMatch[1].toUpperCase()
  return ''
}

function normalizeCapturedPayload(raw) {
  const name = String(raw?.name || '未命名题目').trim()
  const group = String(raw?.group || 'Competitive Companion').trim()
  const url = String(raw?.url || '').trim()
  const timeLimit = Number(raw?.timeLimit) || 2000
  const memoryLimit = Number(raw?.memoryLimit) || 256
  const tests = Array.isArray(raw?.tests)
    ? raw.tests
        .filter((t) => t && (t.input !== undefined || t.output !== undefined))
        .slice(0, 16)
        .map((t) => ({
          input: String(t.input ?? ''),
          expected: String(t.output ?? t.expected ?? ''),
        }))
    : []

  return {
    id: `cc-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    code: extractProblemCode(url, name) || String(raw?.code || '').toUpperCase(),
    name,
    group,
    url,
    timeLimit,
    memoryLimit,
    tests,
    capturedAt: new Date().toISOString(),
  }
}

function createCompanionServer({ port = DEFAULT_PORT, onProblem } = {}) {
  let server = null
  let listening = false
  let errorMessage = ''
  const history = []

  function recordProblem(raw) {
    const item = normalizeCapturedPayload(raw)
    history.unshift(item)
    if (history.length > 20) history.length = 20
    if (typeof onProblem === 'function') onProblem(item)
    return item
  }

  function start() {
    if (server) return
    server = http.createServer((req, res) => {
      if (req.method === 'OPTIONS') {
        res.writeHead(204, {
          'Access-Control-Allow-Origin': '*',
          'Access-Control-Allow-Methods': 'POST, GET, OPTIONS',
          'Access-Control-Allow-Headers': 'Content-Type',
        })
        res.end()
        return
      }
      if (req.method === 'GET') {
        res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' })
        res.end(JSON.stringify({ ok: true, service: 'xunlian-companion', port, count: history.length }))
        return
      }
      if (req.method !== 'POST') {
        res.writeHead(405)
        res.end()
        return
      }

      let rawBody = ''
      req.on('data', (chunk) => {
        if (rawBody.length < 512 * 1024) rawBody += chunk.toString('utf8')
      })
      req.on('end', () => {
        try {
          const parsed = JSON.parse(rawBody || '{}')
          const captured = recordProblem(parsed)
          res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' })
          res.end(JSON.stringify({ ok: true, code: captured.code, tests: captured.tests.length }))
        } catch (err) {
          res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' })
          res.end(JSON.stringify({ ok: false, error: err.message }))
        }
      })
    })

    server.on('error', (err) => {
      listening = false
      errorMessage = err.code === 'EADDRINUSE' ? `端口 ${port} 已被其他工具占用` : err.message
    })

    server.listen(port, '127.0.0.1', () => {
      listening = true
      errorMessage = ''
    })
  }

  function stop() {
    if (!server) return
    try {
      server.close()
    } catch {
      // ignore
    }
    server = null
    listening = false
  }

  function simulateDemoCapture() {
    return recordProblem({
      name: 'B. Worms',
      group: 'Codeforces - Codeforces Round 271 (Div. 2)',
      url: 'https://codeforces.com/problemset/problem/474/B',
      timeLimit: 1000,
      memoryLimit: 256,
      tests: [
        {
          input: '5\n2 7 3 4 9\n3\n1 25 11\n',
          output: '1\n5\n3\n',
        },
        {
          input: '3\n1 1 1\n3\n1 2 3\n',
          output: '1\n2\n3\n',
        },
      ],
    })
  }

  function getStatus() {
    return {
      port,
      listening,
      error: errorMessage,
      recent: history.slice(0, 8),
    }
  }

  return {
    start,
    stop,
    getStatus,
    simulateDemoCapture,
    extractProblemCode,
  }
}

module.exports = {
  createCompanionServer,
  extractProblemCode,
}
