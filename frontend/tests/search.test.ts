import { describe, expect, it } from 'vitest'
import type { SearchHit } from '@/api/types'
import { fromQuery, linkTo, toQuery } from '@/pages/search/search'

describe('搜尋條件與網址', () => {
  it('轉換後維持相同條件', () => {
    const state = { q: 'pwr 5V', type: 'PART' as const, includeOld: true, page: 3 }
    expect(fromQuery(toQuery(state))).toEqual(state)
    expect(toQuery({ q: 'a', type: null, includeOld: false, page: 1 })).toEqual({ q: 'a' })
  })
  it('忽略無效的網址參數', () => {
    expect(fromQuery({ type: 'toString', page: '-2', old: 'x' })).toEqual({ q: '', type: null, includeOld: false, page: 1 })
    expect(fromQuery({ q: ' a ', page: 'x' })).toEqual({ q: 'a', type: null, includeOld: false, page: 1 })
  })
})

describe('搜尋結果的連結', () => {
  const hit = (h: Partial<SearchHit>) => ({ type: 'BOM', objectId: 5, revisionId: 9, latest: true, ...h }) as SearchHit
  it('只有舊版次指定版次', () => {
    expect(linkTo(hit({}))).toEqual({ path: '/boms/5', query: {} })
    expect(linkTo(hit({ latest: false }))).toEqual({ path: '/boms/5', query: { revision: '9' } })
    expect(linkTo(hit({ type: 'PRODUCT', revisionId: null }))).toEqual({ path: '/products/5', query: {} })
  })
})
