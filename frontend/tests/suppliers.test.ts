import { describe, expect, it } from 'vitest'
import { kindsOf, quoteState } from '@/pages/suppliers/suppliers'

describe('廠商', () => {
  it('同一家可以是製造商與供應商', () => {
    expect(kindsOf({ manufacturer: true, supplier: true })).toBe('製造商、供應商')
    expect(kindsOf({ manufacturer: false, supplier: true })).toBe('供應商')
  })
  it('標示報價是否在有效期間', () => {
    expect(quoteState({ expired: true, upcoming: false }).label).toBe('已過期')
    expect(quoteState({ expired: false, upcoming: true }).label).toBe('尚未開始')
    expect(quoteState({ expired: false, upcoming: false }).label).toBe('有效')
  })
})
