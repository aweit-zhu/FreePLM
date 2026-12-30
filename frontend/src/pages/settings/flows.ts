import type { ApprovalFlow, FlowOptions, FlowRule, FlowStep, ProgramOutput, RuleOperator, RuleSource, StepKind } from '@/api/types'

export const OPERATORS: Record<RuleOperator, string> = {
  EQ: '等於',
  NE: '不等於',
  GT: '大於',
  GE: '大於或等於',
  LT: '小於',
  LE: '小於或等於',
  CONTAINS: '包含',
  EMPTY: '沒有填寫',
  NOT_EMPTY: '有填寫',
}

type ValueKind = 'text' | 'number' | 'date' | 'choice' | 'presence' | 'none'

/** 可以作為條件的一個項目。none 不需要比較，presence 只能判斷是否填寫。 */
export interface Subject {
  source: RuleSource
  step: string | null
  key: string | null
  label: string
  kind: ValueKind
  choices: { value: string; label: string }[]
}

const ORDERED: RuleOperator[] = ['EQ', 'NE', 'GT', 'GE', 'LT', 'LE', 'EMPTY', 'NOT_EMPTY']
const ALLOWED: Record<ValueKind, RuleOperator[]> = {
  text: ['EQ', 'NE', 'CONTAINS', 'EMPTY', 'NOT_EMPTY'],
  number: ORDERED,
  date: ORDERED,
  choice: ['EQ', 'NE', 'EMPTY', 'NOT_EMPTY'],
  presence: ['EMPTY', 'NOT_EMPTY'],
  none: [],
}

export const operatorsOf = (s: Subject) => ALLOWED[s.kind].map((value) => ({ value, label: OPERATORS[value] }))
export const needsValue = (o: RuleOperator | null) => !!o && o !== 'EMPTY' && o !== 'NOT_EMPTY'

export function outputsOf(step: FlowStep, options: FlowOptions): ProgramOutput[] {
  if (step.endpointId !== null) return options.endpoints.find((e) => e.id === step.endpointId)?.outputs ?? []
  return options.builtins.find((b) => b.code === step.handler)?.outputs ?? []
}

const BOOLEANS = [
  { value: 'true', label: '是' },
  { value: 'false', label: '否' },
]

/** 某個關卡的條件可以使用的項目：單據屬性、項目特性，以及排在前面的程式關卡。 */
export function subjectsOf(flow: ApprovalFlow, steps: FlowStep[], index: number, options: FlowOptions): Subject[] {
  const fields = flow.fields.map((f): Subject => {
    const kinds: Partial<Record<typeof f.dataType, ValueKind>> = { TEXT: 'text', LONG_TEXT: 'text', NUMBER: 'number', DATE: 'date', SELECT: 'choice' }
    return {
      source: 'FIELD',
      step: null,
      key: f.key,
      label: f.label,
      kind: kinds[f.dataType] ?? 'presence',
      choices: f.options.choices.map((c) => ({ value: c, label: c })),
    }
  })
  const facts = flow.facts.map((f): Subject => ({ source: 'FACT', step: null, key: f.key, label: f.label, kind: 'none', choices: [] }))
  const programs = steps.slice(0, index).filter((s) => s.kind === 'PROGRAM').flatMap((s): Subject[] => [
    { source: 'ADD_APPROVAL', step: s.key, key: null, label: `「${s.name}」要求加簽`, kind: 'none', choices: [] },
    ...outputsOf(s, options).map((o): Subject => ({
      source: 'OUTPUT',
      step: s.key,
      key: o.key,
      label: `「${s.name}」的${o.label}`,
      kind: o.type === 'NUMBER' ? 'number' : o.type === 'BOOLEAN' ? 'choice' : 'text',
      choices: o.type === 'BOOLEAN' ? BOOLEANS : [],
    })),
  ])
  return [...programs, ...fields, ...facts]
}

export const subjectOf = (rule: FlowRule, subjects: Subject[]) =>
  subjects.find((s) => s.source === rule.source && s.step === rule.step && s.key === rule.key)

/** 改選項目時，保留仍然適用的比較方式。 */
export function ruleFor(s: Subject, old?: FlowRule): FlowRule {
  const allowed = ALLOWED[s.kind]
  const operator = old?.operator && allowed.includes(old.operator) ? old.operator : (allowed[0] ?? null)
  return { source: s.source, step: s.step, key: s.key, operator, value: null }
}

export function moved<T>(list: T[], from: number, to: number): T[] {
  if (from === to || from < 0 || to < 0 || from >= list.length || to >= list.length) return list
  const result = [...list]
  result.splice(to, 0, ...result.splice(from, 1))
  return result
}

export function newStep(kind: StepKind, steps: FlowStep[]): FlowStep {
  const base = kind === 'MANUAL' ? '新關卡' : '新程式關卡'
  let name = base
  for (let n = 2; steps.some((s) => s.name === name); n++) name = `${base} ${n}`
  return {
    key: `s${Math.random().toString(36).slice(2, 12)}`,
    name,
    kind,
    mode: kind === 'MANUAL' ? 'ANY' : null,
    assignees: [],
    handler: null,
    endpointId: null,
    waitMode: kind === 'PROGRAM' ? 'IMMEDIATE' : null,
    dueDays: 3,
    condition: null,
  }
}

/** 發布前可以立即發現的問題；完整的檢查由伺服器執行。 */
export function problemsOf(flow: ApprovalFlow, steps: FlowStep[], options: FlowOptions): string[] {
  const problems: string[] = []
  if (!steps.some((s) => s.kind === 'MANUAL' && !s.condition)) problems.push('至少要有一個「一律需要」的人工關卡')
  steps.forEach((s, i) => {
    const name = s.name.trim() || `第 ${i + 1} 關`
    if (!s.name.trim()) problems.push(`${name}沒有名稱`)
    if (!(Number.isInteger(s.dueDays) && s.dueDays >= 1 && s.dueDays <= 365)) problems.push(`「${name}」的處理天數須為 1 至 365`)
    if (s.kind === 'MANUAL' && !s.assignees.length) problems.push(`「${name}」需要指定簽核人`)
    if (s.kind === 'PROGRAM' && !s.handler && s.endpointId === null) problems.push(`「${name}」需要選擇程式`)
    const subjects = subjectsOf(flow, steps, i, options)
    if (s.condition?.rules.some((r) => !subjectOf(r, subjects))) {
      problems.push(`「${name}」的條件使用了前面沒有的程式關卡或不存在的屬性`)
    } else if (s.condition?.rules.some((r) => needsValue(r.operator) && !r.value?.trim())) {
      problems.push(`「${name}」的條件沒有填寫比較內容`)
    }
  })
  return problems
}
