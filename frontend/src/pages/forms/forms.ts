import { api } from '@/api/client'
import type { BomRow, DocumentRow, FormField, FormFieldType, FormRow, FormValues, Option, Page, StateCategory } from '@/api/types'
import { searchParts } from '@/pages/parts/parts'
import { searchPeople, searchProducts, searchProjects } from '@/pages/products/kinds'

export const CATEGORIES: Record<StateCategory, { label: string; color: string }> = {
  DRAFT: { label: '草稿', color: 'blue-grey' },
  IN_REVIEW: { label: '簽核中', color: 'orange-9' },
  APPROVED: { label: '已核准', color: 'indigo' },
  IN_PROGRESS: { label: '執行中', color: 'primary' },
  COMPLETED: { label: '完成', color: 'positive' },
  TERMINATED: { label: '終止', color: 'grey-7' },
}

const searchBoms = async (keyword: string): Promise<Option[]> =>
  (await api.get<Page<BomRow>>('/boms', { keyword })).items.map((b) => ({ value: b.id, label: `${b.partNumber} ${b.name}` }))
const searchDocuments = async (keyword: string): Promise<Option[]> =>
  (await api.get<Page<DocumentRow>>('/documents', { keyword })).items.map((d) => ({ value: d.id, label: `${d.documentNumber} ${d.name}` }))
const searchForms = async (keyword: string): Promise<Option[]> =>
  (await api.get<Page<FormRow>>('/forms', { keyword })).items.map(({ form }) => ({ value: form.id, label: `${form.formNumber} ${form.title}` }))

/** 內容為其他資料的屬性：如何搜尋，以及連結的路徑。 */
export const REFERENCES: Partial<Record<FormFieldType, { search: (keyword: string) => Promise<Option[]>; path?: string }>> = {
  PERSON: { search: searchPeople },
  PART: { search: searchParts, path: '/parts' },
  BOM: { search: searchBoms, path: '/boms' },
  DOCUMENT: { search: searchDocuments, path: '/documents' },
  PRODUCT: { search: searchProducts, path: '/products' },
  PROJECT: { search: searchProjects, path: '/projects' },
  FORM: { search: searchForms, path: '/forms' },
}

/** 可以在表單直接填寫的屬性；附件於詳細頁上傳，受影響項目等核心資料由專屬畫面處理。 */
export const inputFields = (fields: FormField[]) => fields.filter((f) => f.dataType !== 'CORE' && f.dataType !== 'ATTACHMENT')

export const attachmentFields = (fields: FormField[]) => fields.filter((f) => f.dataType === 'ATTACHMENT')

/** 送出的內容：每個屬性都送出，空白代表清除。 */
export const toAttributes = (fields: FormField[], values: FormValues) =>
  Object.fromEntries(inputFields(fields).map((f) => [f.key, values[f.key]?.value ?? '']))
