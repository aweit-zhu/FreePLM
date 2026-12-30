import type { VersionKind } from '@/api/types'

export const KIND_LABELS: Record<VersionKind, string> = { PART: '零件', BOM: 'BOM', DOCUMENT: '文件' }

export const CHECKOUT_OPTIONS = [
  { label: '在庫', value: false },
  { label: '出庫中', value: true },
]

/** 用量只在顯示時四捨五入，最多 6 位小數。 */
export const formatQuantity = (n: number) => new Intl.NumberFormat('zh-TW', { maximumFractionDigits: 6 }).format(n)
