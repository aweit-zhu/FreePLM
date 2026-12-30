import { describe, expect, it } from 'vitest'
import type { AttributeField, Category } from '@/api/types'
import { categoryTree, descendantIds, revisionLabel } from '@/pages/parts/parts'
import { toInputs, toSubmit, visibleAttributes } from '@/utils/attributes'
import { changesOf } from '@/utils/audit'

const category = (id: number, parentId: number | null): Category => ({
  id,
  parentId,
  code: `C${id}`,
  name: '',
  active: true,
  inUse: false,
  version: 1,
})
const field = (id: number, editable = true): AttributeField => ({
  id,
  label: `屬性${id}`,
  dataType: 'TEXT',
  options: [],
  required: false,
  editable,
})

describe('零件', () => {
  it('發行前顯示小版本，發行後只顯示大版次', () => {
    expect(revisionLabel({ rev: 'A', iterationNo: 2, state: 'DRAFT' })).toBe('A.2')
    expect(revisionLabel({ rev: 'A', iterationNo: 2, state: 'IN_REVIEW' })).toBe('A.2')
    expect(revisionLabel({ rev: 'B', iterationNo: 3, state: 'PENDING' })).toBe('B')
    expect(revisionLabel({ rev: 'B', iterationNo: 3, state: 'CURRENT' })).toBe('B')
  })
  it('分類依上下層排列', () => {
    const list = [category(1, null), category(2, null), category(3, 1), category(4, 3)]
    expect(categoryTree(list).map((c) => [c.id, c.depth])).toEqual([
      [1, 0],
      [3, 1],
      [4, 2],
      [2, 0],
    ])
    expect([...descendantIds(list, 1)].sort()).toEqual([1, 3, 4])
  })
})

describe('自訂屬性', () => {
  it('已停用的屬性只在有內容時顯示，而且不送出', () => {
    const fields = [field(1), field(2, false), field(3, false)]
    const values = { 1: 'a', 2: 5 }
    expect(visibleAttributes(fields, values).map((f) => f.id)).toEqual([1, 2])
    expect(toSubmit(fields, toInputs(values))).toEqual({ 1: 'a' })
    expect(toSubmit([field(1), field(4)], { 1: '' })).toEqual({ 1: '', 4: '' })
  })
  it('稽核紀錄以屬性名稱顯示內容', () => {
    expect(changesOf({ beforeData: { attributes: {} }, afterData: { attributes: { 材質: '鋁', 重量: 3 } } })).toEqual([
      { field: '自訂屬性', before: '（無）', after: '材質 鋁、重量 3' },
    ])
  })
})
