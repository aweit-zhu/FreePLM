import type { AuditEntry } from '@/api/types'

export const ACTION_LABELS: Record<string, string> = {
  CREATE: '新增',
  UPDATE: '修改',
  ACTIVATE: '啟用',
  DEACTIVATE: '停用',
  DELETE: '刪除',
  MEMBER_ADDED: '加入成員',
  MEMBER_REMOVED: '移出成員',
  LOGIN: '登入成功',
  LOGIN_FAILED: '登入失敗',
  PASSWORD_CHANGED: '變更密碼',
  PASSWORD_RESET: '重設密碼',
}

export const SUBJECT_LABELS: Record<string, string> = {
  USER: '人員',
  ROLE: '角色',
  PRODUCT: '產品',
  PROJECT: '專案',
}

const FIELD_LABELS: Record<string, string> = {
  username: '帳號',
  displayName: '姓名',
  active: '啟用',
  roles: '角色',
  name: '名稱',
  code: '代碼',
  permissions: '權限',
  description: '說明',
  phase: '階段',
  startDate: '開始日期',
  endDate: '結束日期',
  products: '對應產品',
  member: '成員',
  teamRole: '團隊角色',
}

function text(value: unknown): string {
  if (value === null || value === undefined || value === '') return '（空白）'
  if (typeof value === 'boolean') return value ? '是' : '否'
  if (Array.isArray(value)) return value.length ? value.map(text).join('、') : '（無）'
  return typeof value === 'object' ? JSON.stringify(value) : String(value)
}

export interface Change {
  field: string
  before: string | null
  after: string | null
}

/** 整理為逐欄的前後值；新增或刪除只有一側。 */
export function changesOf(entry: Pick<AuditEntry, 'beforeData' | 'afterData'>): Change[] {
  const { beforeData: before, afterData: after } = entry
  const fields = [...new Set([...Object.keys(before ?? {}), ...Object.keys(after ?? {})])]
  return fields.map((f) => ({
    field: FIELD_LABELS[f] ?? f,
    before: before ? text(before[f]) : null,
    after: after ? text(after[f]) : null,
  }))
}

const FORMAT = new Intl.DateTimeFormat('zh-TW', {
  timeZone: 'Asia/Taipei',
  dateStyle: 'medium',
  timeStyle: 'medium',
  hourCycle: 'h23',
})

export const formatTime = (iso: string) => FORMAT.format(new Date(iso))

/** 台北時間某日 00:00；addDays 用於取得「不含」的結束時間。 */
export function dayStart(date: string, addDays = 0): string | undefined {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return undefined
  const day = new Date(`${date}T00:00:00+08:00`)
  if (Number.isNaN(day.getTime())) return undefined
  day.setUTCDate(day.getUTCDate() + addDays)
  return day.toISOString()
}
