import { api } from '@/api/client'
import type { Category, Option, Page, PartRevision, PartRow, PartScope, PartSource, RevisionState } from '@/api/types'

export const SOURCES: Record<PartSource, string> = { MAKE: '自製', BUY: '外購' }
export const SCOPES: Record<PartScope, string> = { COMMON: '共用', DEDICATED: '產品專用' }
export const STATES: Record<RevisionState | 'OBSOLETE', { label: string; color: string }> = {
  DRAFT: { label: '草稿', color: 'blue-grey' },
  IN_REVIEW: { label: '審核中', color: 'orange-9' },
  PENDING: { label: '待生效', color: 'indigo' },
  CURRENT: { label: '現行', color: 'positive' },
  SUPERSEDED: { label: '已被取代', color: 'grey-7' },
  OBSOLETE: { label: '已停用', color: 'grey-9' },
}

export const toOptions = <K extends string>(labels: Record<K, string>) =>
  (Object.entries(labels) as [K, string][]).map(([value, label]) => ({ value, label }))

const isDraft = (state: RevisionState) => state === 'DRAFT' || state === 'IN_REVIEW'

export const isReleased = (r: Pick<PartRevision, 'state'>) => !isDraft(r.state)

/** 發行前顯示小版本，例如 A.1；發行後只顯示大版次。 */
export const revisionLabel = (r: Pick<PartRevision, 'rev' | 'iterationNo' | 'state'>) =>
  isDraft(r.state) ? `${r.rev}.${r.iterationNo}` : r.rev

export interface CategoryNode extends Category {
  depth: number
}

/** 依上下層排列，同層依代碼排序。 */
export function categoryTree(categories: Category[]): CategoryNode[] {
  const walk = (parentId: number | null, depth: number): CategoryNode[] =>
    categories
      .filter((c) => c.parentId === parentId)
      .flatMap((c) => [{ ...c, depth }, ...walk(c.id, depth + 1)])
  return walk(null, 0)
}

/** 指定分類與其所有下層。 */
export function descendantIds(categories: Category[], id: number): Set<number> {
  const children = categories.filter((c) => c.parentId === id)
  return new Set([id, ...children.flatMap((c) => [...descendantIds(categories, c.id)])])
}

export const categoryOptions = (categories: Category[]) =>
  categoryTree(categories).map((c) => ({
    value: c.id,
    label: `${'　'.repeat(c.depth)}${c.code} ${c.name}${c.active ? '' : '（已停用）'}`,
    active: c.active,
  }))

/** 選定後不顯示清單用的縮排。 */
export const selectedLabel = (options: { value: number; label: string }[], value: number | null) =>
  options.find((o) => o.value === value)?.label.trim() ?? ''

export const searchParts = async (keyword: string): Promise<Option[]> =>
  (await api.get<Page<PartRow>>('/parts', { keyword })).items.map((p) => ({ value: p.id, label: `${p.partNumber} ${p.name}` }))

/** 指定產品的專用零件，供選擇成品料號。 */
export const searchDedicated = (productId: number) => async (keyword: string): Promise<Option[]> =>
  (await api.get<Page<PartRow>>('/parts', { keyword, productId })).items.map((p) => ({
    value: p.id,
    label: `${p.partNumber} ${p.name}`,
  }))
