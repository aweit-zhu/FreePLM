import type { LocationQuery, RouteLocationRaw } from 'vue-router'
import type { SearchHit, SearchKind } from '@/api/types'

export const SEARCH_KINDS: Record<SearchKind, { label: string; path: string; color: string }> = {
  PRODUCT: { label: '產品', path: '/products', color: 'deep-purple' },
  PROJECT: { label: '專案', path: '/projects', color: 'brown' },
  PART: { label: '零件', path: '/parts', color: 'primary' },
  BOM: { label: 'BOM', path: '/boms', color: 'teal-8' },
  DOCUMENT: { label: '文件', path: '/documents', color: 'orange-10' },
  FORM: { label: '單據', path: '/forms', color: 'pink-9' },
  SUPPLIER: { label: '廠商', path: '/suppliers', color: 'cyan-10' },
}

export interface SearchState {
  q: string
  type: SearchKind | null
  includeOld: boolean
  page: number
}

/** 搜尋條件存在網址，重新整理、上一頁與分享連結時維持相同結果。 */
export function fromQuery(query: LocationQuery): SearchState {
  const type = String(query.type ?? '')
  return {
    q: String(query.q ?? '').trim(),
    type: Object.hasOwn(SEARCH_KINDS, type) ? (type as SearchKind) : null,
    includeOld: query.old === '1',
    page: Math.max(1, Math.floor(Number(query.page)) || 1),
  }
}

export const toQuery = (s: SearchState) => ({
  q: s.q,
  ...(s.type ? { type: s.type } : {}),
  ...(s.includeOld ? { old: '1' } : {}),
  ...(s.page > 1 ? { page: String(s.page) } : {}),
})

/** 舊版次開啟該版次的內容，其他開啟最新內容。 */
export const linkTo = (hit: Pick<SearchHit, 'type' | 'objectId' | 'revisionId' | 'latest'>): RouteLocationRaw => ({
  path: `${SEARCH_KINDS[hit.type].path}/${hit.objectId}`,
  query: hit.latest || !hit.revisionId ? {} : { revision: String(hit.revisionId) },
})
