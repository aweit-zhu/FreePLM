import type { AttributeField, BomLine, StructureRow, Usage } from '@/api/types'
import { toInputs, toSubmit } from '@/utils/attributes'

export interface StructureNode extends StructureRow {
  /** 在展開結果中的位置，同一零件可能出現多次，因此不以零件編號識別。 */
  index: number
  hasChildren: boolean
}

export const toNodes = (rows: StructureRow[]): StructureNode[] =>
  rows.map((r, index) => ({ ...r, index, hasChildren: (rows[index + 1]?.level ?? 0) > r.level }))

/** 移除已收合項目的下階。 */
export function visibleNodes(nodes: StructureNode[], collapsed: Set<number>): StructureNode[] {
  let hiddenBelow = Infinity
  return nodes.filter((n) => {
    if (n.level > hiddenBelow) return false
    hiddenBelow = collapsed.has(n.index) ? n.level : Infinity
    return true
  })
}

/** 反查結果由直接使用者開始逐階排列，並標示是第幾階。 */
export function byDistance(usages: Usage[], partId: number): (Usage & { level: number })[] {
  const level = new Map([[partId, 0]])
  let frontier = [partId]
  while (frontier.length) {
    const next: number[] = []
    for (const u of usages) {
      if (!frontier.includes(u.childId) || level.has(u.partId)) continue
      level.set(u.partId, level.get(u.childId)! + 1)
      next.push(u.partId)
    }
    frontier = next
  }
  return usages.map((u) => ({ ...u, level: (level.get(u.childId) ?? 0) + 1 })).sort((a, b) => a.level - b.level)
}

// ---- 明細編輯 ----

/** 編輯中的明細，數字以文字處理。key 用於辨識畫面上的列。 */
export interface EditLine {
  key: number
  lineNo: string
  partId: number
  quantity: string
  referenceDesignator: string
  remark: string
  attributes: Record<string, string>
  substitutes: { partId: number; quantity: string }[]
}

let nextKey = 0

export const toEditLine = (l: BomLine): EditLine => ({
  key: ++nextKey,
  lineNo: String(l.lineNo),
  partId: l.partId,
  quantity: String(l.quantity),
  referenceDesignator: l.referenceDesignator,
  remark: l.remark,
  attributes: toInputs(l.attributes),
  substitutes: l.substitutes.map((s) => ({ partId: s.partId, quantity: String(s.quantity) })),
})

/** 新的項次接在最後，每次間隔 10 方便插入。 */
export const nextLineNo = (lines: Pick<EditLine, 'lineNo'>[]) =>
  (Math.floor(Math.max(0, ...lines.map((l) => Number(l.lineNo) || 0)) / 10) + 1) * 10

/** 後端以項次排序後的順序回報錯誤，因此送出前先排序。 */
export const sortLines = <T extends Pick<EditLine, 'lineNo'>>(lines: T[]): T[] =>
  [...lines].sort((a, b) => Number(a.lineNo) - Number(b.lineNo))

export const isQuantity = (text: string) => /^\d+(\.\d+)?$/.test(text.trim())
export const isPositiveInteger = (text: string) => /^[1-9]\d{0,8}$/.test(text.trim())

/** 送出的內容；有數字未填或格式錯誤時為 null。 */
export function toBody(
  header: { description: string; baseQuantity: string; attributes: Record<string, string> },
  lines: EditLine[],
  fields: AttributeField[],
  lineFields: AttributeField[],
): Record<string, unknown> | null {
  const valid =
    isPositiveInteger(header.baseQuantity) &&
    lines.every(
      (l) => isPositiveInteger(l.lineNo) && isQuantity(l.quantity) && l.substitutes.every((s) => isQuantity(s.quantity)),
    )
  if (!valid) return null
  return {
    description: header.description,
    baseQuantity: Number(header.baseQuantity),
    attributes: toSubmit(fields, header.attributes),
    lines: sortLines(lines).map((l) => ({
      lineNo: Number(l.lineNo),
      partId: l.partId,
      // 以文字送出，避免小數在瀏覽器中失去精確度
      quantity: l.quantity.trim(),
      referenceDesignator: l.referenceDesignator,
      remark: l.remark,
      attributes: toSubmit(lineFields, l.attributes),
      substitutes: l.substitutes.map((s) => ({ partId: s.partId, quantity: s.quantity.trim() })),
    })),
  }
}
