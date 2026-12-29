import { describe, expect, it } from 'vitest'
import { changesOf, dayStart, formatTime } from '@/utils/audit'

describe('稽核紀錄顯示', () => {
  it('列出修改前後的值', () => {
    expect(changesOf({ beforeData: { displayName: '螺絲', roles: [] }, afterData: { displayName: '螺絲 M3', roles: ['品保', '採購'] } })).toEqual([
      { field: '姓名', before: '螺絲', after: '螺絲 M3' },
      { field: '角色', before: '（無）', after: '品保、採購' },
    ])
  })
  it('新增只有修改後的值，沒有內容時為空', () => {
    expect(changesOf({ beforeData: null, afterData: { active: true } })).toEqual([{ field: '啟用', before: null, after: '是' }])
    expect(changesOf({ beforeData: null, afterData: null })).toEqual([])
  })
  it('以台北時間換算日期與顯示', () => {
    expect(dayStart('2026-12-31')).toBe('2026-12-30T16:00:00.000Z')
    expect(dayStart('2026-12-31', 1)).toBe('2026-12-31T16:00:00.000Z')
    expect(dayStart('')).toBeUndefined()
    expect(formatTime('2026-12-30T16:05:00Z')).toMatch(/2026.*12.*31.*00:05:00/)
  })
})
