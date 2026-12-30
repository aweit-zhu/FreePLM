import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from '@/api/client'
import type { StoredFile } from '@/api/types'
import { downloadFile, fileProblem, formatBytes } from '@/utils/files'

afterEach(() => vi.unstubAllGlobals())

const file = { id: 7, name: '圖面.pdf' } as StoredFile
const notCurrent = () =>
  new Response(JSON.stringify({ code: 'not_current', detail: 'A 版已被新版取代，這不是現行版次' }), {
    status: 409,
    headers: { 'Content-Type': 'application/problem+json' },
  })

describe('上傳前檢查', () => {
  it('接受支援的類型，忽略大小寫', () => {
    expect(fileProblem({ name: 'A.PDF', size: 1 })).toBeNull()
    expect(fileProblem({ name: 'v1.2.step', size: 50 * 1024 * 1024 })).toBeNull()
  })
  it('拒絕不支援、過大與空的檔案', () => {
    expect(fileProblem({ name: 'setup.exe', size: 1 })).toContain('可以上傳：PDF')
    expect(fileProblem({ name: 'pdf', size: 1 })).toContain('不支援')
    expect(fileProblem({ name: 'a.zip', size: 50 * 1024 * 1024 + 1 })).toContain('50 MB')
    expect(fileProblem({ name: 'a.zip', size: 0 })).toContain('空的檔案')
  })
  it('以容易閱讀的單位顯示大小', () => {
    expect(formatBytes(900)).toBe('900 B')
    expect(formatBytes(1536)).toBe('1.5 KB')
    expect(formatBytes(200 * 1024 * 1024)).toBe('200 MB')
  })
})

describe('下載與上傳', () => {
  it('非現行版次在確認前不下載', async () => {
    const fetch = vi.fn(async () => notCurrent())
    vi.stubGlobal('fetch', fetch)
    const confirm = vi.fn(async () => false)
    await downloadFile('/document-revisions/3/files', file, confirm)
    expect(confirm).toHaveBeenCalledWith('A 版已被新版取代，這不是現行版次')
    expect(fetch).toHaveBeenCalledTimes(1)
  })
  it('上傳時由瀏覽器決定 Content-Type', async () => {
    const fetch = vi.fn<(url: string, init: RequestInit) => Promise<Response>>(async () => new Response('{}', { headers: { 'Content-Type': 'application/json' } }))
    vi.stubGlobal('fetch', fetch)
    await api.upload('/documents/1/files', new File(['x'], 'a.pdf'), { version: 2 })
    const [url, init] = fetch.mock.calls[0]!
    expect(url).toBe('/api/documents/1/files?version=2')
    expect(init.body).toBeInstanceOf(FormData)
    expect(init.headers).not.toHaveProperty('Content-Type')
  })
})
