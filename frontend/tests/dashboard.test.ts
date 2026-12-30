import { describe, expect, it } from 'vitest'
import { formatDays, monthLabel, periodStart, ticks, workLink } from '@/pages/dashboard/dashboard'

describe('儀表板', () => {
  it('沒有資料時不顯示為 0', () => {
    expect(formatDays(null)).toBe('無資料')
    expect(formatDays(0.04)).toBe('不到 0.1 天')
    expect(formatDays(3)).toBe('3.0 天')
  })
  it('期間包含今天，以台北日期計算', () => {
    expect(periodStart(1, new Date('2026-12-30T17:00:00Z'))).toBe('2026-12-31')
    expect(periodStart(30, new Date('2026-12-30T04:00:00Z'))).toBe('2026-12-01')
  })
  it('刻度為整數並涵蓋最大值', () => {
    expect(ticks(1)).toEqual([0, 1])
    expect(ticks(7)).toEqual([0, 2, 4, 6, 8])
    expect(ticks(100)).toEqual([0, 20, 40, 60, 80, 100])
  })
  it('第一個月與 1 月標示年份', () => {
    expect([monthLabel('2026-02', true), monthLabel('2026-03', false), monthLabel('2027-01', false)]).toEqual(['2026/2', '3月', '2027/1'])
  })
  it('依種類開啟資料', () => {
    expect(workLink({ subjectType: 'BOM', subjectId: 4 })).toBe('/boms/4')
  })
})
