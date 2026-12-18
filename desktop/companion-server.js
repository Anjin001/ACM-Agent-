const http = require('http')
const { maxSamples } = require('./runner-limits.json')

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
        .filter((t) => t && (t.input !== undefined || t.output !== undefined || t.expected !== undefined))
        .map((t) => ({
          input: String(t.input ?? ''),
          expected: String(t.output ?? t.expected ?? ''),
        }))
    : []

  if (tests.length > maxSamples) {
    throw new Error(`一次最多导入 ${maxSamples} 组样例，当前有 ${tests.length} 组，请分批导入。`)
  }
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

function readJsonBody(req, limitBytes = 1024 * 1024) {
  return new Promise((resolve, reject) => {
    let rawBody = ''
    let overflow = false
    req.on('data', (chunk) => {
      if (rawBody.length < limitBytes) {
        rawBody += chunk.toString('utf8')
      } else {
        overflow = true
      }
    })
    req.on('end', () => {
      if (overflow) {
        reject(new Error('请求体过大'))
        return
      }
      if (!rawBody.trim()) {
        resolve({})
        return
      }
      try {
        resolve(JSON.parse(rawBody))
      } catch (err) {
        reject(new Error(`JSON 解析失败: ${err.message}`))
      }
    })
    req.on('error', reject)
  })
}

function sendJson(res, statusCode, payload) {
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Methods': 'POST, GET, DELETE, OPTIONS',
    'Access-Control-Allow-Headers': 'Content-Type',
  })
  res.end(JSON.stringify(payload))
}

function createCompanionServer({ port = DEFAULT_PORT, onProblem, ideHandler } = {}) {
  let server = null
  let listening = false
  let errorMessage = ''
  const history = []
  const sseClients = new Set()

  function recordProblem(raw) {
    const item = normalizeCapturedPayload(raw)
    history.unshift(item)
    if (history.length > 20) history.length = 20
    if (typeof onProblem === 'function') onProblem(item)
    return item
  }

  function broadcastIdeEvent(eventName, payload) {
    const frame = `event: ${eventName}\ndata: ${JSON.stringify(payload || {})}\n\n`
    for (const res of Array.from(sseClients)) {
      try {
        res.write(frame)
      } catch {
        sseClients.delete(res)
      }
    }
  }

  function handleSse(req, res) {
    res.writeHead(200, {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-cache, no-transform',
      Connection: 'keep-alive',
      'Access-Control-Allow-Origin': '*',
    })
    res.write(`event: connected\ndata: ${JSON.stringify({ ok: true, time: Date.now() })}\n\n`)
    sseClients.add(res)

    const heartbeat = setInterval(() => {
      try {
        res.write(': ping\n\n')
      } catch {
        clearInterval(heartbeat)
        sseClients.delete(res)
      }
    }, 15000)

    req.on('close', () => {
      clearInterval(heartbeat)
      sseClients.delete(res)
    })
  }

  function start() {
    if (server) return
    server = http.createServer(async (req, res) => {
      const parsedUrl = new URL(req.url || '/', `http://127.0.0.1:${port}`)
      const pathname = parsedUrl.pathname

      if (req.method === 'OPTIONS') {
        res.writeHead(204, {
          'Access-Control-Allow-Origin': '*',
          'Access-Control-Allow-Methods': 'POST, GET, DELETE, OPTIONS',
          'Access-Control-Allow-Headers': 'Content-Type',
        })
        res.end()
        return
      }

      if (pathname === '/ide/events' && req.method === 'GET') {
        handleSse(req, res)
        return
      }

      if (pathname.startsWith('/ide/')) {
        if (typeof ideHandler !== 'function') {
          sendJson(res, 503, { ok: false, error: 'IDE 桥接尚未就绪' })
          return
        }
        try {
          const body = req.method === 'POST' ? await readJsonBody(req) : null
          const out = await ideHandler({
            method: req.method,
            pathname,
            query: Object.fromEntries(parsedUrl.searchParams.entries()),
            body,
            sseClientCount: sseClients.size,
          })
          // Template operations return { id, data }. Only an explicit HTTP envelope may be unwrapped.
          const wrapped = out?.statusCode !== undefined && out?.data !== undefined
          sendJson(res, out?.statusCode || 200, wrapped ? out.data : out)
        } catch (err) {
          sendJson(res, err.statusCode || 500, {
            ok: false,
            error: err.message || 'IDE 桥接请求失败',
          })
        }
        return
      }

      if (req.method === 'GET') {
        sendJson(res, 200, {
          ok: true,
          service: 'xunlian-companion',
          port,
          count: history.length,
          ideClients: sseClients.size,
        })
        return
      }
      if (req.method !== 'POST') {
        res.writeHead(405)
        res.end()
        return
      }

      try {
        const parsed = await readJsonBody(req, 512 * 1024)
        const captured = recordProblem(parsed)
        sendJson(res, 200, { ok: true, code: captured.code, tests: captured.tests.length })
      } catch (err) {
        sendJson(res, 400, { ok: false, error: err.message })
      }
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
    for (const res of Array.from(sseClients)) {
      try {
        res.end()
      } catch {
        // ignore
      }
    }
    sseClients.clear()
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
      ideClients: sseClients.size,
      recent: history.slice(0, 8),
    }
  }

  return {
    start,
    stop,
    getStatus,
    simulateDemoCapture,
    extractProblemCode,
    broadcastIdeEvent,
    getIdeClientCount: () => sseClients.size,
  }
}

module.exports = {
  createCompanionServer,
  extractProblemCode,
}
