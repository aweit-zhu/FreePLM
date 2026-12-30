import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Notification } from '@/api/types'
import { linkOf, useNotificationStore } from '@/pages/notifications/notifications'

describe('通知', () => {
  beforeEach(() => setActivePinia(createPinia()))
  afterEach(() => vi.unstubAllGlobals())

  it('依對象開啟對應的畫面', () => {
    expect(linkOf({ type: 'APPROVAL_PENDING', subjectType: 'FORM', subjectId: 5 })).toBe('/forms/5')
    expect(linkOf({ type: 'PROGRAM_FAILED', subjectType: 'FORM', subjectId: 5 })).toBe('/forms/5?tab=approval')
    expect(linkOf({ type: 'CHECKOUT_CANCELLED', subjectType: 'BOM', subjectId: 3 })).toBe('/boms/3')
    expect(linkOf({ type: 'STORAGE_NEARLY_FULL', subjectType: 'STORAGE_LOCATION', subjectId: 1 })).toBe('/settings/storage')
    expect(linkOf({ type: 'PHASE_CHANGED', subjectType: null, subjectId: null })).toBeNull()
  })

  it('標示已讀後更新未讀數，已讀過的不重複送出', async () => {
    const calls: string[] = []
    vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
      calls.push(`${init.method} ${url}`)
      return init.method === 'GET' ? Response.json({ count: 2 }) : new Response(null, { status: 204 })
    })
    vi.stubGlobal('document', { cookie: '' })
    const store = useNotificationStore()
    const n = { id: 7, readAt: null } as Notification
    await store.markRead(n)
    await store.markRead(n)
    expect(calls).toEqual(['PUT /api/notifications/7/read', 'GET /api/notifications/unread-count'])
    expect(n.readAt).not.toBeNull()
    expect(store.unread).toBe(2)
  })

  it('更新失敗時保留原本的未讀數', async () => {
    const store = useNotificationStore()
    store.unread = 3
    vi.stubGlobal('document', { cookie: '' })
    vi.stubGlobal('fetch', async () => {
      throw new TypeError('offline')
    })
    await store.refresh()
    expect(store.unread).toBe(3)
  })
})
