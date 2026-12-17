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
    const hint = response.status === 401 ? '登录已失效，请重新登录'
      : response.status === 404 ? '未找到请求的资源，请刷新页面并确认前后端版本一致'
        : response.status >= 500 ? '服务暂不可用，请稍后重试'
          : '请求未完成，请检查输入后重试'
    const message = typeof data?.message === 'string' && data.message.trim()
      ? data.message : hint + '（HTTP ' + response.status + '）'
    throw new ApiError(message, response.status)
  }
  return data as T
}
