import { api } from '@/api/client'
import type { Company, MpnStatus, Option, Page, Quote } from '@/api/types'

export const MPN_STATUSES: Record<MpnStatus, { label: string; color: string }> = {
  EVALUATING: { label: '評估中', color: 'blue-grey' },
  APPROVED: { label: '已核准', color: 'positive' },
  DISABLED: { label: '已停用', color: 'grey-9' },
}

export const kindsOf = (c: Pick<Company, 'manufacturer' | 'supplier'>) =>
  [c.manufacturer && '製造商', c.supplier && '供應商'].filter(Boolean).join('、')

/** 只列出啟用中的廠商，供新的資料選用。 */
export const searchCompanies = (role: 'MANUFACTURER' | 'SUPPLIER') => async (keyword: string): Promise<Option[]> =>
  (await api.get<Page<Company>>('/companies', { keyword, role, active: true })).items.map((c) => ({ value: c.id, label: `${c.code} ${c.name}` }))

export const quoteState = (q: Pick<Quote, 'expired' | 'upcoming'>) =>
  q.expired ? { label: '已過期', color: 'grey-7' } : q.upcoming ? { label: '尚未開始', color: 'indigo' } : { label: '有效', color: 'positive' }
