import type {
  FormAction,
  FormActionEvent,
  FormConfig,
  FormEvent,
  FormFieldConfig,
  FormFieldType,
  FormState,
  FormTransition,
  NumberReset,
  StateCategory,
} from '@/api/types'

export const FIELD_TYPES: Record<FormFieldType, string> = {
  TEXT: '文字',
  LONG_TEXT: '長文字',
  NUMBER: '數字',
  DATE: '日期',
  SELECT: '選單',
  PERSON: '人員',
  PART: '零件',
  BOM: 'BOM',
  DOCUMENT: '文件',
  PRODUCT: '產品',
  PROJECT: '專案',
  FORM: '單據',
  ATTACHMENT: '附件',
  CORE: '專屬內容',
}
export const REQUIRED_AT: Record<FormFieldConfig['requiredAt'], string> = { OPTIONAL: '選填', CREATE: '建立時必填', SUBMIT: '送簽時必填' }
export const RESETS: Record<NumberReset, string> = { YEARLY: '每年', MONTHLY: '每月', NEVER: '不重新計算' }
export const ACTION_EVENTS: Record<FormActionEvent, string> = { SUBMIT: '送簽', APPROVE: '核准', RETURN: '退回', REJECT: '否決', CLOSE: '結案' }
export const EVENTS: Record<FormEvent, string> = {
  SUBMIT: '送簽',
  APPROVE: '核准',
  RETURN: '退回',
  REJECT: '否決',
  WITHDRAW: '撤回',
  CANCEL: '取消',
  MANUAL: '手動',
  SYSTEM: '系統',
}

/** 每種切換可以使用的起點與終點分類；完整的檢查由伺服器執行。 */
const ALLOWED: Record<FormEvent, [StateCategory[], StateCategory[]]> = {
  SUBMIT: [['DRAFT'], ['IN_REVIEW']],
  APPROVE: [['IN_REVIEW'], ['APPROVED', 'IN_PROGRESS', 'COMPLETED']],
  RETURN: [['IN_REVIEW'], ['DRAFT']],
  REJECT: [['IN_REVIEW'], ['TERMINATED']],
  WITHDRAW: [['IN_REVIEW'], ['DRAFT']],
  CANCEL: [['DRAFT', 'APPROVED'], ['TERMINATED']],
  MANUAL: [
    ['APPROVED', 'IN_PROGRESS'],
    ['APPROVED', 'IN_PROGRESS', 'COMPLETED', 'TERMINATED'],
  ],
  SYSTEM: [
    ['APPROVED', 'IN_PROGRESS'],
    ['APPROVED', 'IN_PROGRESS', 'COMPLETED'],
  ],
}
const REQUIRED_EVENTS: FormEvent[] = ['SUBMIT', 'APPROVE', 'RETURN', 'REJECT', 'WITHDRAW', 'CANCEL']

/** 事件可以選擇的狀態；手動切換不能停在原狀態。 */
export const statesFor = (states: FormState[], event: FormEvent, side: 'from' | 'to', other?: string) =>
  states.filter((s) => ALLOWED[event][side === 'from' ? 0 : 1].includes(s.category) && s.code !== other)

/** 尚未使用的唯一名稱，例如「新屬性 2」。 */
export function freeName(base: string, used: string[]): string {
  let name = base
  for (let n = 2; used.includes(name); n++) name = `${base} ${n}`
  return name
}

export const newField = (fields: FormFieldConfig[]): FormFieldConfig => ({
  key: null,
  label: freeName(
    '新屬性',
    fields.map((f) => f.label),
  ),
  dataType: 'TEXT',
  requiredAt: 'OPTIONAL',
  options: { choices: [], maxLength: null, min: null, max: null },
  searchable: false,
  locked: false,
})

export const newState = (states: FormState[]): FormState => ({
  code: `S${Math.random().toString(36).slice(2, 10).toUpperCase()}`,
  label: freeName(
    '新狀態',
    states.map((s) => s.label),
  ),
  category: 'IN_PROGRESS',
  locked: false,
})

/** 新增手動切換；狀態先帶入第一個可以使用的組合。 */
export function newTransition(states: FormState[], roleId: number | null): FormTransition {
  const from = statesFor(states, 'MANUAL', 'from')[0]?.code ?? ''
  return { event: 'MANUAL', from, to: statesFor(states, 'MANUAL', 'to', from)[0]?.code ?? '', teamRoleId: roleId, locked: false }
}

export const newAction = (): FormAction => ({ event: 'APPROVE', handler: null, endpointId: null, settings: {}, locked: false })

const pad = (n: number, length: number) => String(n).padStart(length, '0')

/** 依編號格式產生的第一個編號；格式不能使用時為 null。 */
export function sampleNumber(pattern: string, today = new Date()): string | null {
  if (!pattern.replace(/\{(YYYY|MM|SEQ:[1-8])\}/g, '').match(/^[A-Za-z0-9_-]*$/)) return null
  if (pattern.match(/\{SEQ:[1-8]\}/g)?.length !== 1) return null
  return pattern
    .replaceAll('{YYYY}', String(today.getFullYear()))
    .replaceAll('{MM}', pad(today.getMonth() + 1, 2))
    .replace(/\{SEQ:([1-8])\}/, (_, digits: string) => pad(1, Number(digits)))
}

/** 移除狀態時，一併移除使用它的切換。 */
export function removeState(config: FormConfig, index: number) {
  const [state] = config.states.splice(index, 1)
  config.transitions = config.transitions.filter((t) => t.from !== state!.code && t.to !== state!.code)
}

/** 發布前可以立即發現的問題；完整的檢查由伺服器執行。 */
export function problemsOf(config: FormConfig): string[] {
  const problems: string[] = []
  if (!config.name.trim()) problems.push('單據類型沒有名稱')
  if (!sampleNumber(config.numberPattern)) problems.push('編號格式只能使用英數字、-、_、{YYYY}、{MM}，以及剛好一個流水號，例如 {SEQ:4}')
  const labels = config.fields.map((f) => f.label.trim())
  config.fields.forEach((f, i) => {
    if (!labels[i]) problems.push(`第 ${i + 1} 個屬性沒有名稱`)
    else if (labels.indexOf(labels[i]!) !== i) problems.push(`屬性名稱「${labels[i]}」重複`)
    if (f.dataType === 'SELECT' && !f.options.choices.length) problems.push(`選單「${f.label}」至少需要一個選項`)
  })
  if (config.states.some((s) => !s.label.trim())) problems.push('狀態沒有名稱')
  for (const event of REQUIRED_EVENTS) {
    if (!config.transitions.some((t) => t.event === event)) problems.push(`缺少「${EVENTS[event]}」的狀態切換`)
  }
  config.transitions.forEach((t) => {
    if (!t.from || !t.to) problems.push(`「${EVENTS[t.event]}」切換需要選擇原狀態與新狀態`)
    if (t.event === 'MANUAL' && t.teamRoleId === null) problems.push('手動切換需要指定可以操作的團隊角色')
  })
  if (config.actions.some((a) => !a.handler && a.endpointId === null)) problems.push('流程動作需要選擇執行的內容')
  return [...new Set(problems)]
}
