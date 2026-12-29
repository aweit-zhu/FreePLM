import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { ApiError, api, setUnauthenticatedHandler } from '@/api/client'
import type { Me } from '@/api/types'

export const useAuthStore = defineStore('auth', () => {
  const me = ref<Me | null>(null)
  const loaded = ref(false)
  /** 登入到期、等待重新登入中。 */
  const expired = ref(false)
  let waiting: { promise: Promise<boolean>; resolve: (ok: boolean) => void } | null = null

  const permissions = computed(() => new Set(me.value?.permissions))
  const can = (permission: string) => permissions.value.has(permission)

  async function load() {
    try {
      me.value = await api.raw<Me>('GET', '/auth/me')
    } catch (e) {
      if (!(e instanceof ApiError) || e.status !== 401) throw e
      me.value = null
    }
    loaded.value = true
  }

  async function login(username: string, password: string) {
    me.value = await api.raw<Me>('POST', '/auth/login', { username, password })
    loaded.value = true
  }

  async function changePassword(currentPassword: string, newPassword: string) {
    me.value = await api.post<Me>('/auth/password', { currentPassword, newPassword })
  }

  async function logout() {
    try {
      await api.raw('POST', '/auth/logout')
    } catch (e) {
      // 已經失效的登入視為登出完成
      if (!(e instanceof ApiError) || e.status !== 401) throw e
    }
    me.value = null
  }

  /** 同時有多個請求到期時共用同一個視窗。 */
  function waitForRelogin(): Promise<boolean> {
    if (!me.value) return Promise.resolve(false)
    if (!waiting) {
      let resolve!: (ok: boolean) => void
      waiting = { promise: new Promise<boolean>((r) => (resolve = r)), resolve: (ok) => resolve(ok) }
      expired.value = true
    }
    return waiting.promise
  }

  function finishRelogin(ok: boolean) {
    expired.value = false
    if (!ok) me.value = null
    waiting?.resolve(ok)
    waiting = null
  }

  setUnauthenticatedHandler(waitForRelogin)

  return { me, loaded, expired, can, load, login, logout, changePassword, finishRelogin }
})
