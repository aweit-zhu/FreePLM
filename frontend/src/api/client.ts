import type { FieldError } from './types'

/** 後端以 Problem Details 回傳的錯誤。 */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly errors: FieldError[] = [],
  ) {
    super(message)
  }

  field(name: string): string | undefined {
    return this.errors.find((e) => e.field === name)?.message
  }
}

type Query = Record<string, string | number | boolean | null | undefined>

/** 登入到期時由畫面處理，回傳 true 代表已重新登入，可以重送原本的請求。 */
type UnauthenticatedHandler = () => Promise<boolean>
let onUnauthenticated: UnauthenticatedHandler | null = null

export function setUnauthenticatedHandler(handler: UnauthenticatedHandler | null) {
  onUnauthenticated = handler
}

function csrfToken(): string | undefined {
  const cookie = document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))
  return cookie && decodeURIComponent(cookie.slice('XSRF-TOKEN='.length))
}

async function send(method: string, url: string, body?: unknown, blob = false): Promise<unknown> {
  const form = body instanceof FormData
  const headers: Record<string, string> = { Accept: 'application/json, application/problem+json' }
  if (body !== undefined && !form) headers['Content-Type'] = 'application/json'
  const token = csrfToken()
  if (method !== 'GET' && token) headers['X-XSRF-TOKEN'] = token

  let response: Response
  try {
    response = await fetch(url, {
      method,
      headers,
      credentials: 'same-origin',
      body: body === undefined ? undefined : form ? body : JSON.stringify(body),
    })
  } catch {
    throw new ApiError(0, 'network', '無法連線到伺服器，請檢查網路後再試')
  }
  if (blob && response.ok) return response.blob()
  const isJson = response.headers.get('Content-Type')?.includes('json')
  const data = isJson ? await response.json() : null
  if (!response.ok) {
    throw new ApiError(response.status, data?.code ?? 'unknown', data?.detail ?? (response.status === 413 ? '檔案過大，無法上傳' : '系統發生錯誤，請稍後再試'), data?.errors)
  }
  return data
}

async function request<T>(method: string, path: string, options: { body?: unknown; query?: Query; relogin?: boolean; blob?: boolean } = {}) {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(options.query ?? {})) {
    if (value !== null && value !== undefined && value !== '') query.set(key, String(value))
  }
  const url = `/api${path}${query.size ? `?${query}` : ''}`
  let csrfRetried = false
  for (;;) {
    try {
      return (await send(method, url, options.body, options.blob)) as T
    } catch (e) {
      if (!(e instanceof ApiError)) throw e
      // 第一次造訪時還沒有 CSRF Cookie，伺服器在拒絕的同時會發給
      if (e.code === 'csrf_invalid' && !csrfRetried) {
        csrfRetried = true
        continue
      }
      if (e.code === 'unauthenticated' && options.relogin !== false && onUnauthenticated && (await onUnauthenticated())) {
        continue
      }
      throw e
    }
  }
}

export const api = {
  get: <T>(path: string, query?: Query) => request<T>('GET', path, { query }),
  post: <T>(path: string, body?: unknown) => request<T>('POST', path, { body }),
  /** 以 multipart/form-data 上傳一個檔案。 */
  upload: <T>(path: string, file: File, query?: Query) => {
    const body = new FormData()
    body.set('file', file)
    return request<T>('POST', path, { body, query })
  },
  blob: (path: string, query?: Query) => request<Blob>('GET', path, { query, blob: true }),
  /** 以條件產生檔案。 */
  postBlob: (path: string, body: unknown) => request<Blob>('POST', path, { body, blob: true }),
  put: <T>(path: string, body?: unknown) => request<T>('PUT', path, { body }),
  delete: <T>(path: string, query?: Query) => request<T>('DELETE', path, { query }),
  /** 登入流程本身使用，401 時不要求重新登入。 */
  raw: <T>(method: 'GET' | 'POST', path: string, body?: unknown) => request<T>(method, path, { body, relogin: false }),
}
