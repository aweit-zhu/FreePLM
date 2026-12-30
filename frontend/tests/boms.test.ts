import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/api/client'
import type { StructureRow, Usage } from '@/api/types'
import { byDistance, nextLineNo, toBody, toEditLine, toNodes, visibleNodes } from '@/pages/boms/structure'
import { createAutosave } from '@/utils/autosave'

const line = (lineNo: number, partId: number, quantity = 1) =>
  toEditLine({ lineNo, partId, quantity, referenceDesignator: '', attributes: {}, remark: '', substitutes: [] })
const header = { description: '', baseQuantity: '1', attributes: {} }

describe('BOM 明細', () => {
  it('依項次排序後送出，用量保留文字', () => {
    const lines = [line(20, 2), line(10, 1)]
    lines[0]!.quantity = ' 0.10 '
    const body = toBody(header, lines, [], []) as { lines: { partId: number; quantity: string }[] }
    expect(body.lines.map((l) => [l.partId, l.quantity])).toEqual([
      [1, '1'],
      [2, '0.10'],
    ])
  })
  it('數字未填或格式錯誤時不送出', () => {
    for (const quantity of ['', 'x', '1.', '-1']) {
      expect(toBody(header, [{ ...line(10, 1), quantity }], [], [])).toBeNull()
    }
    expect(toBody({ ...header, baseQuantity: '1.5' }, [], [], [])).toBeNull()
    expect(toBody(header, [{ ...line(10, 1), lineNo: '0' }], [], [])).toBeNull()
  })
  it('新的項次接在最後', () => {
    expect(nextLineNo([])).toBe(10)
    expect(nextLineNo([line(10, 1), line(25, 2)])).toBe(30)
  })
})

describe('產品結構', () => {
  it('收合時隱藏所有下階', () => {
    const nodes = toNodes([0, 1, 2, 3, 1].map((level) => ({ level }) as StructureRow))
    expect(nodes.map((n) => n.hasChildren)).toEqual([true, true, true, false, false])
    expect(visibleNodes(nodes, new Set([1])).map((n) => n.index)).toEqual([0, 1, 4])
    expect(visibleNodes(nodes, new Set([0])).map((n) => n.index)).toEqual([0])
  })
  it('反查結果由近到遠排列', () => {
    const usage = (childId: number, partId: number) => ({ childId, partId }) as Usage
    expect(byDistance([usage(2, 3), usage(1, 2), usage(1, 3)], 1).map((u) => [u.partId, u.level])).toEqual([
      [2, 1],
      [3, 1],
      [3, 2],
    ])
  })
})

describe('自動儲存', () => {
  it('依序儲存並以最後的內容為準', async () => {
    const saved: string[] = []
    let release = () => {}
    const autosave = createAutosave<string>(async (c) => {
      await new Promise<void>((resolve) => (release = resolve))
      saved.push(c)
    }, 0)
    autosave.change('a')
    const done = autosave.flush()
    autosave.change('b')
    autosave.change('c')
    release()
    await vi.waitFor(() => expect(saved).toEqual(['a']))
    release()
    expect(await done).toBe(true)
    expect(saved).toEqual(['a', 'c'])
  })
  it('失敗或未填完時回報尚未儲存，修正後恢復', async () => {
    let fail = true
    const autosave = createAutosave<string>(async () => {
      if (fail) throw new ApiError(422, 'invalid', 'x', [{ field: 'name', code: 'invalid', message: '錯誤' }])
    })
    autosave.change('a')
    expect(await autosave.flush()).toBe(false)
    expect(autosave.errors.value).toEqual({ name: '錯誤' })
    autosave.change(null)
    expect(await autosave.flush()).toBe(false)
    expect(autosave.state.value).toBe('INCOMPLETE')
    fail = false
    autosave.change('b')
    expect(await autosave.flush()).toBe(true)
    expect(autosave.errors.value).toEqual({})
  })
})
