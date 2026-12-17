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
  if (!response.ok) {
    const fallback = response.status === 404 ? '找不到请求的接口或资源' : '请求未完成，请稍后重试'
    throw new ApiError(data?.message || `${fallback}（HTTP ${response.status}）`, response.status)
  }
  return data as T
}
