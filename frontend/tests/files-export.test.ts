import { describe, expect, it } from 'vitest'
import { exportName } from '@/utils/files'

describe('匯出檔名', () => {
  it('以台北日期命名，並移除不能使用的字元', () => {
    expect(exportName('A/B 多階 BOM', new Date('2026-12-30T17:00:00Z'))).toBe('A_B 多階 BOM_20261231.xlsx')
  })
})
