import { api } from '@/api/client'
import type { AdoptionConfirm, ChangeAction, DocumentRow, Option, Page, PartRow, StockDisposition, VersionKind } from '@/api/types'
import { searchParts } from '@/pages/parts/parts'

/** 可以發行、改版與停用項目的單據，與可以加入的項目種類。 */
export const CHANGE_KINDS: Record<string, VersionKind> = { IC: 'PART', BA: 'BOM', DC: 'DOCUMENT' }

export const ACTIONS: Record<ChangeAction, { label: string; color: string; hint: string }> = {
  RELEASE: { label: '發行', color: 'positive', hint: '首次發行目前的草稿' },
  REVISE: { label: '改版', color: 'primary', hint: '複製最新的已發行版次，建立下一版草稿' },
  OBSOLETE: { label: '停用', color: 'negative', hint: '自生效日起停用' },
}

export const STOCK: Record<StockDisposition, string> = {
  USE_UP: '用完為止',
  REWORK: '重工',
  SCRAP: '報廢',
  NO_IMPACT: '不影響',
}

export const CONFIRM_LABELS: Record<AdoptionConfirm['result'], string> = {
  PENDING: '待確認',
  AGREED: '同意採用',
  DISAGREED: '不同意',
  CANCELLED: '不需處理',
  REASSIGNED: '已改派',
}

export const pathOf = (kind: VersionKind, id: number) =>
  `/${{ PART: 'parts', BOM: 'boms', DOCUMENT: 'documents' }[kind]}/${id}`

/** BOM 以自製零件選擇，尚無 BOM 的零件加入時會建立 A.1。 */
export const SEARCH: Record<VersionKind, (keyword: string) => Promise<Option[]>> = {
  PART: searchParts,
  BOM: async (keyword) =>
    (await api.get<Page<PartRow>>('/parts', { keyword, source: 'MAKE' })).items.map((p) => ({
      value: p.id,
      label: `${p.partNumber} ${p.name}`,
    })),
  DOCUMENT: async (keyword) =>
    (await api.get<Page<DocumentRow>>('/documents', { keyword })).items.map((d) => ({
      value: d.id,
      label: `${d.documentNumber} ${d.name}`,
    })),
}

/** 選擇的資料對應到後端的參數。 */
export const reference = (kind: VersionKind, id: number) => (kind === 'BOM' ? { partId: id } : { id })

/** 依 BOM 整理同一位確認人的零件；第一筆為最近一輪。 */
export function groupByBom(confirms: AdoptionConfirm[]) {
  const groups = new Map<number, { bomId: number; label: string; parts: AdoptionConfirm[] }>()
  for (const c of confirms) {
    const group = groups.get(c.bomId) ?? { bomId: c.bomId, label: `${c.bomPartNumber} ${c.bomPartName}`, parts: [] }
    group.parts.push(c)
    groups.set(c.bomId, group)
  }
  return [...groups.values()]
}
