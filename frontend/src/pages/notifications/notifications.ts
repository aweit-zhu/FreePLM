import { defineStore } from 'pinia'
import { ref } from 'vue'
import { api } from '@/api/client'
import type { Notification, NotificationType } from '@/api/types'

export const NOTIFICATION_TYPES: Record<NotificationType, { label: string; icon: string; color: string }> = {
  APPROVAL_PENDING: { label: '等待簽核', icon: 'task_alt', color: 'primary' },
  ADOPTION_PENDING: { label: '等待採用確認', icon: 'fact_check', color: 'primary' },
  FORM_APPROVED: { label: '單據已核准', icon: 'check_circle', color: 'positive' },
  FORM_RETURNED: { label: '單據已退回', icon: 'undo', color: 'orange-10' },
  FORM_REJECTED: { label: '單據已否決', icon: 'cancel', color: 'negative' },
  FORM_RELEASED: { label: '單據已發行', icon: 'new_releases', color: 'positive' },
  FORM_COMMENTED: { label: '新留言', icon: 'chat', color: 'primary' },
  PHASE_CHANGED: { label: '階段改變', icon: 'timeline', color: 'indigo' },
  TASK_ASSIGNED: { label: '執行項目', icon: 'assignment_ind', color: 'primary' },
  CHECKOUT_CANCELLED: { label: '出庫被取消', icon: 'lock_open', color: 'orange-10' },
  WORK_OVERDUE: { label: '逾期提醒', icon: 'alarm', color: 'negative' },
  PROGRAM_FAILED: { label: '程式關卡異常', icon: 'error', color: 'negative' },
  DELIVERY_FAILED: { label: '外部呼叫失敗', icon: 'sync_problem', color: 'negative' },
  STORAGE_NEARLY_FULL: { label: '儲存空間不足', icon: 'storage', color: 'orange-10' },
}

const PATHS: Record<string, string> = {
  FORM: '/forms',
  PART: '/parts',
  BOM: '/boms',
  DOCUMENT: '/documents',
  PRODUCT: '/products',
  PROJECT: '/projects',
}

/** 開啟通知時前往的網址；沒有對應的畫面時為 null。 */
export function linkOf(n: Pick<Notification, 'type' | 'subjectType' | 'subjectId'>): string | null {
  if (n.subjectType === 'STORAGE_LOCATION') return '/settings/storage'
  const path = PATHS[n.subjectType ?? '']
  if (!path || n.subjectId === null) return null
  // 需要處理簽核的通知直接開啟簽核分頁
  return `${path}/${n.subjectId}${n.type === 'PROGRAM_FAILED' ? '?tab=approval' : ''}`
}

/** 未讀數由畫面上方的鈴鐺定時更新，通知清單處理後也會立即更新。 */
export const useNotificationStore = defineStore('notifications', () => {
  const unread = ref(0)

  /** 定時更新失敗時保留原本的數字，下次再試，不打擾使用者。 */
  async function refresh() {
    try {
      unread.value = (await api.get<{ count: number }>('/notifications/unread-count')).count
    } catch {
      // 連線或登入問題由使用者的下一個操作顯示
    }
  }

  async function markRead(n: Notification) {
    if (n.readAt) return
    await api.put(`/notifications/${n.id}/read`)
    n.readAt = new Date().toISOString()
    await refresh()
  }

  async function markAllRead(upTo: number) {
    await api.put(`/notifications/read?upTo=${upTo}`)
    await refresh()
  }

  return { unread, refresh, markRead, markAllRead }
})
