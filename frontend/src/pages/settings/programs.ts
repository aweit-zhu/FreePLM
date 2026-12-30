import type { Delivery, DeliveryStatus, ProgramOutput } from '@/api/types'
import { formatTime } from '@/utils/audit'

export const DELIVERY_STATUSES: Record<DeliveryStatus, { label: string; color: string }> = {
  PENDING: { label: '等待送出', color: 'blue-grey' },
  RETRYING: { label: '等待重試', color: 'orange-9' },
  SUCCEEDED: { label: '成功', color: 'positive' },
  FAILED: { label: '失敗', color: 'negative' },
}

export const OUTPUT_TYPES: Record<ProgramOutput['type'], string> = { NUMBER: '數字', TEXT: '文字', BOOLEAN: '是／否' }

/** 還在處理中的呼叫不能重送，避免同時送出兩次。 */
export const canResend = (d: Delivery) => d.status === 'SUCCEEDED' || d.status === 'FAILED'

export function resultText(d: Delivery): string {
  if (d.status === 'SUCCEEDED') return `HTTP ${d.responseCode}`
  const next = d.status === 'RETRYING' && d.nextAttemptAt ? `，${formatTime(d.nextAttemptAt)} 後重試` : ''
  return `${d.lastError ?? ''}${next}`
}
