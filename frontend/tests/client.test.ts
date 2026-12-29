import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api, setUnauthenticatedHandler } from '@/api/client'

const fetchMock = vi.fn<typeof fetch>()
const reply = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
  })
const headerOf = (call: number, name: string) => (fetchMock.mock.calls[call]![1]!.headers as Record<string, string>)[name]

beforeEach(() => {
  fetchMock.mockReset()
  vi.stubGlobal('fetch', fetchMock)
  document.cookie = 'XSRF-TOKEN=; Max-Age=0'
})
afterEach(() => setUnauthenticatedHandler(null))

describe('api client', () => {
  it('省略空白的查詢條件', async () => {
    fetchMock.mockResolvedValue(reply(200, []))
    await api.get('/x', { a: 1, b: '', c: null, d: false })
    expect(fetchMock.mock.calls[0]![0]).toBe('/api/x?a=1&d=false')
  })

  it('第一次寫入沒有 CSRF Cookie 時，取得後重送一次', async () => {
    fetchMock.mockImplementationOnce(async () => {
      document.cookie = 'XSRF-TOKEN=abc'
      return reply(403, { code: 'csrf_invalid', detail: '' })
    })
    fetchMock.mockResolvedValueOnce(reply(200, { ok: true }))
    await expect(api.post('/x', { v: 1 })).resolves.toEqual({ ok: true })
    expect(headerOf(1, 'X-XSRF-TOKEN')).toBe('abc')
  })

  it('CSRF 持續失敗時不會無限重送', async () => {
    fetchMock.mockImplementation(async () => reply(403, { code: 'csrf_invalid', detail: '失敗' }))
    await expect(api.post('/x')).rejects.toMatchObject({ code: 'csrf_invalid' })
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('登入到期時，重新登入後以相同內容重送', async () => {
    fetchMock.mockResolvedValueOnce(reply(401, { code: 'unauthenticated', detail: '' }))
    fetchMock.mockResolvedValueOnce(reply(200, { saved: true }))
    setUnauthenticatedHandler(async () => true)
    await expect(api.put('/x', { name: '未送出的內容' })).resolves.toEqual({ saved: true })
    expect(fetchMock.mock.calls[1]![1]!.body).toBe(JSON.stringify({ name: '未送出的內容' }))
  })

  it('放棄重新登入時回傳 401，登入流程本身不觸發', async () => {
    const handler = vi.fn(async () => false)
    setUnauthenticatedHandler(handler)
    fetchMock.mockImplementation(async () => reply(401, { code: 'unauthenticated', detail: '請先登入' }))
    await expect(api.get('/x')).rejects.toMatchObject({ status: 401 })
    await expect(api.raw('GET', '/auth/me')).rejects.toBeInstanceOf(ApiError)
    expect(handler).toHaveBeenCalledTimes(1)
  })

  it('保留欄位錯誤，並處理無法連線', async () => {
    fetchMock.mockResolvedValueOnce(
      reply(422, { code: 'x', detail: '錯誤', errors: [{ field: 'name', code: 'x', message: '名稱重複' }] }),
    )
    const error = await api.post('/x').catch((e: ApiError) => e)
    expect((error as ApiError).field('name')).toBe('名稱重複')
    fetchMock.mockRejectedValueOnce(new TypeError('failed'))
    await expect(api.get('/x')).rejects.toMatchObject({ code: 'network' })
  })
})
