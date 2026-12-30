import type { LocationQuery } from 'vue-router'
import { api } from '@/api/client'
import type {
  AdvancedQuery, Category, Option, SavedSearch, SearchField, SearchFieldType, SearchKind, SearchOperator, SearchReference,
} from '@/api/types'
import { REFERENCES } from '@/pages/forms/forms'
import { categoryOptions } from '@/pages/parts/parts'
import { searchCompanies } from '@/pages/suppliers/suppliers'
import { SEARCH_KINDS } from './search'

const EMPTY = { EMPTY: '空白', NOT_EMPTY: '有內容' }

/** 各類型可用的比較方式，順序即選單順序。 */
export const OPERATORS: Record<SearchFieldType, Partial<Record<SearchOperator, string>>> = {
  TEXT: { CONTAINS: '包含', NOT_CONTAINS: '不包含', EQ: '等於', NE: '不等於', ...EMPTY },
  NUMBER: { EQ: '等於', NE: '不等於', GT: '大於', GE: '大於或等於', LT: '小於', LE: '小於或等於', ...EMPTY },
  DATE: { EQ: '是這一天', GE: '這天以後（含）', LE: '這天以前（含）', OLDER: '超過幾天前', WITHIN: '最近幾天內', ...EMPTY },
  CHOICE: { EQ: '是', NE: '不是', ...EMPTY },
  REFERENCE: { EQ: '是', NE: '不是', ...EMPTY },
}

export const needsValue = (o: SearchOperator) => o !== 'EMPTY' && o !== 'NOT_EMPTY'
export const isDays = (o: SearchOperator) => o === 'OLDER' || o === 'WITHIN'

/** 「我」在執行時由伺服器代入目前登入的人。 */
const ME = 'ME'
const ME_OPTION: Option = { value: 0, label: '我（執行搜尋的人）' }

/** label 為引用資料的名稱，只用於顯示。field 空白代表尚未選擇欄位。 */
export interface RuleDraft {
  field: string | null
  operator: SearchOperator
  value: string
  label: string
}

export type SearchDraft = Omit<AdvancedQuery, 'rules'> & { rules: RuleDraft[] }

const COLUMNS: Record<SearchKind, string[]> = {
  PART: ['specification', 'category', 'product', 'checkedOutBy'],
  BOM: ['description', 'checkedOutBy', 'updatedAt'],
  DOCUMENT: ['type', 'effectiveFrom', 'checkedOutBy'],
  FORM: ['type', 'state', 'owner', 'createdAt'],
  SUPPLIER: ['manufacturer', 'supplier', 'active', 'contact'],
  PRODUCT: ['phase', 'updatedAt'],
  PROJECT: ['phase', 'runState', 'endDate'],
}

export const blankRule = (): RuleDraft => ({ field: null, operator: 'CONTAINS', value: '', label: '' })

export const blankDraft = (type: SearchKind = 'PART'): SearchDraft => ({
  type, formTypeId: null, match: 'ALL', rules: [blankRule()], includeOld: false, columns: [...COLUMNS[type]], sort: null, descending: false,
})

/** 選擇欄位後使用該類型的第一個比較方式，並清除原本的內容。 */
export const ruleFor = (field: SearchField): RuleDraft => ({
  field: field.key, operator: Object.keys(OPERATORS[field.type])[0] as SearchOperator, value: '', label: '',
})

/** 切換單據類型後，移除不再適用的條件、顯示欄位與排序。 */
export function keepUsable(draft: SearchDraft, before: SearchField[], after: SearchField[]) {
  const usable = (key: string) => after.some((f) => f.key === key && f.type === before.find((b) => b.key === key)?.type)
  draft.rules = draft.rules.filter((r) => !r.field || usable(r.field))
  if (!draft.rules.length) draft.rules.push(blankRule())
  draft.columns = draft.columns.filter((c) => after.some((f) => f.key === c))
  if (draft.sort && !after.some((f) => f.key === draft.sort)) draft.sort = null
}

/** 送給伺服器的條件，不含尚未選擇欄位的列。 */
export const toRequest = (draft: SearchDraft): AdvancedQuery => ({
  ...draft,
  rules: draft.rules.flatMap(({ field, operator, value }) => (field ? [{ field, operator, value: needsValue(operator) ? value : null }] : [])),
})

export const fromSaved = ({ query, labels }: Pick<SavedSearch, 'query' | 'labels'>): SearchDraft => ({
  ...query,
  rules: query.rules.map((r, i) => ({ ...r, value: r.value ?? '', label: labels[i] ?? '' })),
})

/** 條件存在網址，查看資料後按上一頁或重新整理時維持原本的結果。 */
export const toUrl = (draft: SearchDraft, saved: number | null, page = 1) => ({
  ...(saved ? { saved: String(saved) } : {}),
  c: JSON.stringify({ ...draft, rules: draft.rules.filter((r) => r.field) }),
  ...(page > 1 ? { page: String(page) } : {}),
})

const isText = (v: unknown) => typeof v === 'string'

/** 網址內容不正確時回傳 null。 */
export function fromUrl(query: LocationQuery): SearchDraft | null {
  try {
    const d = JSON.parse(String(query.c ?? '')) as SearchDraft
    const valid =
      Object.hasOwn(SEARCH_KINDS, d.type) && (d.match === 'ALL' || d.match === 'ANY') && Array.isArray(d.columns) && d.columns.every(isText)
      && Array.isArray(d.rules) && d.rules.every((r) => [r.field, r.operator, r.value, r.label].every(isText))
    return valid ? { ...blankDraft(d.type), ...d } : null
  } catch {
    return null
  }
}

async function searchCategories(keyword: string): Promise<Option[]> {
  const found = categoryOptions(await api.get<Category[]>('/part-categories'))
  const text = keyword.trim().toLowerCase()
  return found.map(({ value, label }) => ({ value, label: label.trim() })).filter((o) => o.label.toLowerCase().includes(text))
}

/** 搜尋條件要引用的資料；人員可以選擇「我」。 */
export const searchReference = (reference: SearchReference) => async (keyword: string): Promise<Option[]> => {
  if (reference === 'CATEGORY') return searchCategories(keyword)
  if (reference === 'COMPANY') return searchCompanies('MANUFACTURER')(keyword)
  const found = await REFERENCES[reference]!.search(keyword)
  return reference === 'PERSON' && ME_OPTION.label.includes(keyword) ? [ME_OPTION, ...found] : found
}

export function toOption(rule: Pick<RuleDraft, 'value' | 'label'>): Option | null {
  if (rule.value === ME) return ME_OPTION
  return rule.value ? { value: Number(rule.value), label: rule.label || '（資料已刪除）' } : null
}

export const fromOption = (o: Option | null): Pick<RuleDraft, 'value' | 'label'> =>
  !o ? { value: '', label: '' } : o.value === ME_OPTION.value ? { value: ME, label: '' } : { value: String(o.value), label: o.label }
