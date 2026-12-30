import type { WorkItem, WorkKind } from '@/api/types'

export const WORK_KINDS: Record<WorkKind, { label: string; color: string }> = {
  APPROVAL: { label: '待簽', color: 'orange-9' },
  ADOPTION: { label: '採用確認', color: 'deep-purple' },
  TASK: { label: '執行項目', color: 'primary' },
  CHECKOUT: { label: '出庫中', color: 'teal-9' },
  FORM: { label: '我的單據', color: 'blue-grey' },
}

const PATHS: Record<WorkItem['subjectType'], string> = { FORM: '/forms', PART: '/parts', BOM: '/boms', DOCUMENT: '/documents' }

export const workLink = (w: Pick<WorkItem, 'subjectType' | 'subjectId'>) => `${PATHS[w.subjectType]}/${w.subjectId}`

/** 平均天數；沒有資料時不顯示為 0。 */
export const formatDays = (days: number | null) => (days === null ? '無資料' : days < 0.05 ? '不到 0.1 天' : `${days.toFixed(1)} 天`)

/** 計算平均簽核天數的期間，日期以台北時間為準。 */
export const PERIODS = [
  { value: 30, label: '近 30 天' },
  { value: 90, label: '近 90 天' },
  { value: 365, label: '近 12 個月' },
]

export function periodStart(days: number, today = new Date()): string {
  return new Date(today.getTime() - (days - 1) * 86_400_000).toLocaleDateString('sv-SE', { timeZone: 'Asia/Taipei' })
}

/** 縱軸刻度：由 0 開始，最多 5 格的整數。 */
export function ticks(max: number): number[] {
  const step = [1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000].find((s) => max / s <= 5) ?? Math.ceil(max / 5)
  return Array.from({ length: Math.max(1, Math.ceil(max / step)) + 1 }, (_, i) => i * step)
}

/** 橫軸標示：第一個月與每年 1 月加上年份。 */
export function monthLabel(month: string, first: boolean): string {
  const [year, m] = month.split('-')
  return first || m === '01' ? `${year}/${Number(m)}` : `${Number(m)}月`
}
