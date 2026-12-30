import { Quasar } from 'quasar'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createApp, h, nextTick } from 'vue'
import { api } from '@/api/client'
import type { AdoptionConfirm, BomDetail, BomLine } from '@/api/types'
import BomEditor from '@/pages/boms/BomEditor.vue'
import { groupByBom, reference } from '@/pages/changes/changes'

const line = (lineNo: number, partId: number): BomLine => ({
  lineNo, partId, quantity: partId, referenceDesignator: '', attributes: {}, remark: '', substitutes: [],
})
const detail = (lines: BomLine[], released: boolean) =>
  ({
    bom: { id: 9, partId: 1 },
    revisions: [{ id: 2, state: 'DRAFT' }, ...(released ? [{ id: 1, state: 'CURRENT' }] : [])],
    content: { description: '', baseQuantity: 1, attributes: {}, lines },
    components: [2, 3].map((id) => ({ id, partNumber: `P-${id}`, name: '零件', uomCode: 'PCS', obsoleteFrom: null })),
    attributes: [],
    lineAttributes: [],
  }) as unknown as BomDetail

async function mount(content: BomDetail) {
  const change = vi.fn()
  const root = document.createElement('div')
  createApp(() => h(BomEditor, { detail: content, errors: {}, warnings: [], onChange: change }))
    .use(Quasar, {})
    .component('RouterLink', { template: '<a><slot /></a>' })
    .mount(root)
  await new Promise((resolve) => setTimeout(resolve))
  const click = async (label: string) => {
    root.querySelector<HTMLElement>(`[aria-label="${label}"]`)!.click()
    await nextTick()
  }
  const sent = () => (change.mock.lastCall![0] as { lines: { lineNo: number; partId: number; quantity: string }[] }).lines
  return { root, click, sent }
}

describe('復原移除的子零件', () => {
  afterEach(() => vi.restoreAllMocks())

  it('以前一個已發行版次的內容復原', async () => {
    const get = vi.spyOn(api, 'get').mockResolvedValue(detail([line(10, 2), line(20, 3)], true))
    const { root, click, sent } = await mount(detail([line(10, 2)], true))
    expect(get).toHaveBeenCalledWith('/boms/9', { revisionId: 1 })
    expect(root.textContent).toContain('已移除的子零件')
    await click('復原 P-3')
    expect(sent().map((l) => [l.lineNo, l.partId, l.quantity])).toEqual([[10, 2, '2'], [20, 3, '3']])
    expect(root.textContent).not.toContain('已移除的子零件')
  })

  it('尚未發行過時以開始編輯時的內容復原，項次被使用時接在最後', async () => {
    const { click, sent } = await mount(detail([line(10, 2), line(20, 3)], false))
    await click('刪除 P-2')
    expect(sent().map((l) => l.partId)).toEqual([3])
    await click('復原 P-2')
    expect(sent().map((l) => [l.lineNo, l.partId])).toEqual([[10, 2], [20, 3]])
  })
})

describe('變更單據', () => {
  it('同一份 BOM 的多個零件合併顯示', () => {
    const confirm = (id: number, bomId: number, partNumber: string) =>
      ({ id, bomId, partNumber, bomPartNumber: `B-${bomId}`, bomPartName: '燈具' }) as AdoptionConfirm
    const groups = groupByBom([confirm(1, 1, 'P1'), confirm(2, 2, 'P1'), confirm(3, 1, 'P2')])
    expect(groups.map((g) => [g.label, g.parts.map((p) => p.partNumber)])).toEqual([['B-1 燈具', ['P1', 'P2']], ['B-2 燈具', ['P1']]])
  })

  it('BOM 以上層零件指定', () => {
    expect(reference('BOM', 5)).toEqual({ partId: 5 })
    expect(reference('PART', 5)).toEqual({ id: 5 })
  })
})
