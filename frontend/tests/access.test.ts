import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import { createAppRouter } from '@/router'
import { NAV, visibleNav } from '@/router/nav'
import { useAuthStore } from '@/stores/auth'

const user = (permissions: string[], mustChangePassword = false) => ({
  id: 1, username: 'u', displayName: '測試', mustChangePassword, permissions, expiresAt: '',
})
const respond = (status: number, body: unknown) =>
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })))

async function open(path: string) {
  const router = createAppRouter(createMemoryHistory())
  await router.push(path)
  return router.currentRoute.value
}

beforeEach(() => setActivePinia(createPinia()))

describe('選單', () => {
  it('沒有設定權限時不顯示系統設定', () => {
    expect(visibleNav(NAV, (p) => p === 'part.edit').map((n) => n.label)).not.toContain('系統設定')
  })
  it('工程資料開放給所有登入者檢視', () => {
    const group = visibleNav(NAV, () => false).find((n) => n.label === '工程資料')
    expect(group?.children?.map((c) => c.label)).toEqual(['產品', '專案', '零件', 'BOM', '文件', '廠商'])
  })
  it('單據開放給所有登入者檢視', () => {
    const group = visibleNav(NAV, () => false).find((n) => n.label === '變更單據')
    expect(group?.children?.map((c) => c.to)).toEqual(['/forms'])
  })
  it('只顯示有權限的設定頁', () => {
    const settings = visibleNav(NAV, (p) => p === 'audit.view').find((n) => n.label === '系統設定')
    expect(settings?.children?.map((c) => c.label)).toEqual(['稽核紀錄'])
  })
})

describe('路由檢查', () => {
  it('未登入時前往登入頁並記住原網址', async () => {
    respond(401, { code: 'unauthenticated' })
    const route = await open('/settings/users')
    expect(route.path).toBe('/login')
    expect(route.query.redirect).toBe('/settings/users')
  })
  it('直接輸入沒有權限的網址時顯示沒有權限', async () => {
    respond(200, user(['part.edit']))
    expect((await open('/settings/roles')).name).toBe('forbidden')
  })
  it('有權限時可以開啟', async () => {
    respond(200, user(['access.manage']))
    expect((await open('/settings/roles')).path).toBe('/settings/roles')
  })
  it('使用臨時密碼時只能變更密碼', async () => {
    respond(200, user(['access.manage'], true))
    expect((await open('/settings/users')).path).toBe('/password')
  })
})

describe('重新登入', () => {
  it('多個請求共用一個視窗，並一起得到結果', async () => {
    respond(200, user([]))
    const auth = useAuthStore()
    await auth.load()
    respond(401, { code: 'unauthenticated', detail: '' })
    const { api } = await import('@/api/client')
    const first = api.get('/a')
    const second = api.get('/b')
    await vi.waitFor(() => expect(auth.expired).toBe(true))
    respond(200, { done: true })
    auth.finishRelogin(true)
    await expect(Promise.all([first, second])).resolves.toEqual([{ done: true }, { done: true }])
    expect(auth.expired).toBe(false)
  })
})
