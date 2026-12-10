export class ApiError extends Error {
  constructor(
    message: string,
    public status: number,
  ) {
    super(message)
  }
}

export async function api<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
  const response = await fetch(`/api${path}`, {
    method,
    credentials: 'same-origin',
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new ApiError(data.message || '请求未完成，请稍后重试', response.status)
  return data as T
}

export function streamSse<T>(
  path: string,
  handlers: {
    onChunk: (delta: string) => void
    onDone: (payload: T) => void
    onError: (error: Error) => void
  },
): () => void {
  const source = new EventSource(`/api${path}`, { withCredentials: true })
  let finished = false
  source.addEventListener('chunk', (event) => {
    try {
      const data = JSON.parse((event as MessageEvent).data)
      if (typeof data.delta === 'string') handlers.onChunk(data.delta)
    } catch {
      // ignore malformed intermediate event
    }
  })
  source.addEventListener('done', (event) => {
    finished = true
    source.close()
    try {
      handlers.onDone(JSON.parse((event as MessageEvent).data) as T)
    } catch (err) {
      handlers.onError(err instanceof Error ? err : new Error('流式响应解析失败'))
    }
  })
  source.onerror = () => {
    if (!finished) {
      source.close()
      handlers.onError(new Error('流式连接中断，正在切换常规请求'))
    }
  }
  return () => {
    finished = true
    source.close()
  }
}
