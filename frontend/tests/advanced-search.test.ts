import { describe, expect, it } from 'vitest'
import type { SearchField } from '@/api/types'
import {
  type SearchDraft, blankDraft, blankRule, fromOption, fromSaved, fromUrl, keepUsable, ruleFor, toOption, toRequest, toUrl,
} from '@/pages/search/advanced'

const field = (key: string, type: SearchField['type'] = 'TEXT'): SearchField => ({ key, label: key, type, reference: null, choices: null })
const rule = (f: string, value = 'x', label = '') => ({ field: f, operator: 'EQ' as const, value, label })
const draft = (d: Partial<SearchDraft> = {}): SearchDraft => ({ ...blankDraft('PART'), ...d })

describe('進階搜尋的條件', () => {
  it('不送出尚未選擇欄位的列與顯示用的名稱', () => {
    const request = toRequest(draft({ rules: [blankRule(), rule('category', '3', '電阻'), { ...rule('name'), operator: 'EMPTY' }] }))
    expect(request.rules).toEqual([
      { field: 'category', operator: 'EQ', value: '3' },
      { field: 'name', operator: 'EMPTY', value: null },
    ])
  })
  it('選擇欄位後使用該類型的比較方式', () => {
    expect(ruleFor(field('d', 'DATE'))).toEqual({ field: 'd', operator: 'EQ', value: '', label: '' })
    expect(ruleFor(field('t')).operator).toBe('CONTAINS')
  })
  it('切換單據類型後移除不適用的條件、欄位與排序', () => {
    const d = draft({ rules: [rule('owner'), rule('state'), rule('a:f1')], columns: ['owner', 'a:f1'], sort: 'a:f1' })
    keepUsable(d, [field('owner'), field('state'), field('a:f1')], [field('owner'), field('state', 'CHOICE')])
    expect(d.rules.map((r) => r.field)).toEqual(['owner'])
    expect(d.columns).toEqual(['owner'])
    expect(d.sort).toBeNull()
    keepUsable(d, [field('owner')], [])
    expect(d.rules).toEqual([blankRule()])
  })
})

describe('進階搜尋與網址', () => {
  it('轉換後維持相同條件', () => {
    const d = draft({ rules: [rule('category', '3', '電阻 & 電容')], match: 'ANY', sort: 'name', descending: true })
    const query = toUrl(d, 7, 2)
    expect(query).toMatchObject({ saved: '7', page: '2' })
    expect(fromUrl(query)).toEqual(d)
  })
  it('忽略不正確的網址', () => {
    for (const c of ['', '{', 'null', '{"type":"toString"}', '{"type":"PART","match":"ALL","columns":[],"rules":[{}]}']) {
      expect(fromUrl({ c })).toBeNull()
    }
  })
})

describe('引用的資料', () => {
  it('「我」不寫入特定的人', () => {
    const me = toOption({ value: 'ME', label: '' })
    expect(fromOption(me)).toEqual({ value: 'ME', label: '' })
  })
  it('顯示儲存時引用的名稱，已刪除時說明', () => {
    const query = { ...toRequest(draft()), rules: [{ field: 'category', operator: 'EQ' as const, value: '3' }] }
    expect(toOption(fromSaved({ query, labels: ['R 電阻'] }).rules[0]!)).toEqual({ value: 3, label: 'R 電阻' })
    expect(toOption(fromSaved({ query, labels: [null] }).rules[0]!)?.label).toContain('已刪除')
  })
})
