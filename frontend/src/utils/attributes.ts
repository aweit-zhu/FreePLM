import type { AttributeField, AttributeType } from '@/api/types'

export const TYPE_LABELS: Record<AttributeType, string> = { TEXT: '文字', NUMBER: '數字', DATE: '日期', SELECT: '選單' }

type Values = Record<string, string | number>

/** 詳細頁顯示的屬性：可編輯的全部列出；已停用或不適用的只在有內容時列出。 */
export const visibleAttributes = (fields: AttributeField[], values: Values) =>
  fields.filter((f) => f.editable || values[f.id] !== undefined)

/** 編輯畫面的初始內容，一律以文字處理。 */
export const toInputs = (values: Values): Record<string, string> =>
  Object.fromEntries(Object.entries(values).map(([id, v]) => [id, String(v)]))

/** 送出目前可編輯的屬性；空白代表清除。 */
export const toSubmit = (fields: AttributeField[], inputs: Record<string, string>): Record<string, string> =>
  Object.fromEntries(fields.filter((f) => f.editable).map((f) => [f.id, inputs[f.id] ?? '']))
