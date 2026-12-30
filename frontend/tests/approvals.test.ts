import { Quasar } from 'quasar'
import { describe, expect, it } from 'vitest'
import { createApp, h } from 'vue'
import type { ApprovalFlow, ApprovalStep, ApprovalTask, FlowOptions, FlowStep, FormApproval, FormField, ProgramCall } from '@/api/types'
import ApprovalTimeline from '@/pages/approvals/ApprovalTimeline.vue'
import { callText, isExecuting, personOf } from '@/pages/approvals/approvals'
import { moved, newStep, operatorsOf, problemsOf, ruleFor, subjectOf, subjectsOf } from '@/pages/settings/flows'

const field = (key: string, dataType: FormField['dataType']): FormField => ({
  key,
  label: `欄位 ${key}`,
  dataType,
  requiredAt: 'OPTIONAL',
  options: { choices: dataType === 'SELECT' ? ['甲', '乙'] : [], maxLength: null, min: null, max: null },
  searchable: false,
  locked: false,
})
const flow: ApprovalFlow = {
  typeId: 1,
  typeCode: 'T',
  typeName: '測試單',
  typeActive: true,
  published: null,
  draft: null,
  draftVersion: 0,
  fields: [field('f1', 'NUMBER'), field('f2', 'SELECT'), field('f3', 'PART')],
  facts: [],
}
const options: FlowOptions = {
  teamRoles: [{ id: 1, label: '研發主管' }],
  builtins: [{ code: 'COST', label: '成本試算', description: '', outputs: [{ key: 'cost', label: '預估成本', type: 'NUMBER' }] }],
  endpoints: [],
}
const manual = (name: string, extra: Partial<FlowStep> = {}): FlowStep => ({
  ...newStep('MANUAL', []),
  name,
  assignees: [{ teamRoleId: 1, userId: null, userName: null }],
  ...extra,
})
const program: FlowStep = { ...newStep('PROGRAM', []), name: '試算', handler: 'COST' }

describe('簽核流程設定', () => {
  it('移動關卡，超出範圍時不變', () => {
    expect(moved(['a', 'b', 'c'], 0, 2)).toEqual(['b', 'c', 'a'])
    expect(moved(['a', 'b', 'c'], 2, 0)).toEqual(['c', 'a', 'b'])
    expect(moved(['a', 'b'], 0, -1)).toEqual(['a', 'b'])
    expect(moved(['a', 'b'], 1, 2)).toEqual(['a', 'b'])
  })

  it('條件只能使用排在前面的程式關卡', () => {
    const last = manual('加簽')
    const after = subjectsOf(flow, [program, last], 1, options)
    expect(after.map((s) => s.label)).toEqual(['「試算」要求加簽', '「試算」的預估成本', '欄位 f1', '欄位 f2', '欄位 f3'])
    expect(subjectsOf(flow, [last, program], 0, options).map((s) => s.source)).toEqual(['FIELD', 'FIELD', 'FIELD'])
    expect(operatorsOf(after[4]!).map((o) => o.value)).toEqual(['EMPTY', 'NOT_EMPTY'])
  })

  it('關卡移到程式前面時指出條件失效', () => {
    const cost = subjectsOf(flow, [program], 1, options)[1]!
    const extra = manual('加簽', { condition: { match: 'ALL', rules: [{ ...ruleFor(cost), operator: 'GT', value: '100' }] } })
    expect(problemsOf(flow, [manual('主管'), program, extra], options)).toEqual([])
    expect(problemsOf(flow, [manual('主管'), extra, program], options)).toEqual(['「加簽」的條件使用了前面沒有的程式關卡或不存在的屬性'])
    expect(problemsOf(flow, [program, extra], options)).toEqual(['至少要有一個「一律需要」的人工關卡'])
  })

  it('列出未完成的內容', () => {
    const blank = { ...ruleFor(subjectsOf(flow, [], 0, options)[0]!), value: ' ' }
    const steps = [
      manual('主管', { assignees: [], dueDays: 0 }),
      { ...program, handler: null },
      manual('加簽', { condition: { match: 'ALL', rules: [blank] } }),
    ]
    expect(problemsOf(flow, steps, options)).toEqual([
      '「主管」的處理天數須為 1 至 365',
      '「主管」需要指定簽核人',
      '「試算」需要選擇程式',
      '「加簽」的條件沒有填寫比較內容',
    ])
  })

  it('改選項目時保留適用的比較方式並清除內容', () => {
    const [number, select] = subjectsOf(flow, [], 0, options)
    const old = { ...ruleFor(number!), operator: 'NE' as const, value: '5' }
    expect(ruleFor(select!, old)).toEqual({ source: 'FIELD', step: null, key: 'f2', operator: 'NE', value: null })
    expect(ruleFor(select!, { ...old, operator: 'GT' }).operator).toBe('EQ')
    expect(subjectOf(old, [number!])).toBe(number)
  })

  it('新關卡的名稱與代碼不重複', () => {
    const first = newStep('MANUAL', [])
    const second = newStep('MANUAL', [first])
    expect(second.name).toBe('新關卡 2')
    expect(second.key).not.toBe(first.key)
    expect(second.key).toMatch(/^[a-z0-9]{1,20}$/)
  })
})

const task = (id: number, extra: Partial<ApprovalTask> = {}): ApprovalTask => ({
  id,
  assigneeId: id,
  assigneeName: `人員${id}`,
  assigneeActive: true,
  status: 'PENDING',
  actedBy: null,
  actedByName: null,
  actedAt: null,
  comment: null,
  reassignedFromId: null,
  reassignReason: null,
  ...extra,
})
const call = (extra: Partial<ProgramCall> = {}): ProgramCall => ({
  status: 'SUCCEEDED',
  result: 'PASS',
  message: null,
  outputs: [],
  attempts: 1,
  createdAt: '2026-12-30T01:00:00Z',
  respondedAt: '2026-12-30T01:00:05Z',
  resolvedBy: null,
  resolveReason: null,
  lastError: null,
  ...extra,
})
const step = (id: number, name: string, extra: Partial<ApprovalStep> = {}): ApprovalStep => ({
  id,
  stepNo: id,
  name,
  kind: 'MANUAL',
  mode: 'ANY',
  program: null,
  status: 'WAITING',
  note: null,
  startedAt: null,
  finishedAt: null,
  dueDate: null,
  overdue: false,
  tasks: [],
  calls: [],
  ...extra,
})

describe('簽核歷程', () => {
  it('代理簽核同時顯示兩人，改派不算代理', () => {
    expect(personOf(task(1, { status: 'APPROVED', actedBy: 9, actedByName: '代理人' }))).toBe('代理人（代 人員1）')
    expect(personOf(task(1, { status: 'APPROVED', actedBy: 1, actedByName: '人員1' }))).toBe('人員1')
    expect(personOf(task(1, { status: 'REASSIGNED', actedBy: 9, actedByName: '管理員' }))).toBe('人員1')
  })

  it('區分程式結果與人工判定', () => {
    expect(callText(call())).toBe('通過')
    expect(callText(call({ status: 'WAITING', result: null }))).toBe('等待程式回覆')
    expect(callText(call({ status: 'FAILED', result: 'RETURN', resolvedBy: '管理員' }))).toBe('管理員 人工判定為「退回」')
  })

  it('顯示每次送簽，只有最近一次可以處理', () => {
    const approval: FormApproval = {
      canSubmit: false,
      canWithdraw: false,
      canReassign: true,
      canRetry: true,
      canResolve: false,
      tasks: [],
      rounds: [
        {
          roundNo: 2,
          status: 'IN_PROGRESS',
          applicantName: '申請人',
          submittedAt: '2026-12-30T01:00:00Z',
          finishedAt: null,
          steps: [
            step(1, '試算', { kind: 'PROGRAM', program: '成本試算', status: 'ERROR', note: '超過 5 秒沒有回應', calls: [call({ status: 'FAILED', result: null, attempts: 3 })] }),
            step(2, '品保', { tasks: [task(5)], status: 'SKIPPED', note: '條件不符合' }),
            step(3, '主管', { tasks: [task(6)], status: 'ACTIVE', overdue: true }),
          ],
        },
        {
          roundNo: 1,
          status: 'RETURNED',
          applicantName: '申請人',
          submittedAt: '2026-12-29T01:00:00Z',
          finishedAt: '2026-12-29T02:00:00Z',
          steps: [step(9, '主管', { status: 'STOPPED', tasks: [task(7, { status: 'RETURNED', comment: '請補資料', actedAt: '2026-12-29T02:00:00Z' })] })],
        },
      ],
    }
    const root = document.createElement('div')
    const app = createApp(() => h(ApprovalTimeline, { approval }))
    app.use(Quasar, {}).mount(root)
    const text = root.textContent
    for (const s of ['第 2 次送簽：簽核中', '第 1 次送簽：已退回', '請補資料', '超過 5 秒沒有回應', '嘗試 3 次', '條件不符合', '逾期', '重新呼叫']) {
      expect(text).toContain(s)
    }
    expect(text).not.toContain('人工判定')
    expect(text, '略過的關卡不列出簽核人').not.toContain('人員5')
    expect([...root.querySelectorAll('button')].filter((b) => b.textContent?.includes('改派'))).toHaveLength(1)
    app.unmount()
  })
})

describe('程式執行中', () => {
  const approval = (stepStatus: string, callStatus: string) =>
    ({ rounds: [{ steps: [{ status: stepStatus, calls: [{ status: callStatus }] }] }] }) as unknown as FormApproval

  it('只有等待執行時需要自動更新', () => {
    expect(isExecuting(approval('ACTIVE', 'PENDING'))).toBe(true)
    expect(isExecuting(approval('ACTIVE', 'WAITING')), '等待對方回呼可能要數小時').toBe(false)
    expect(isExecuting(approval('PASSED', 'SUCCEEDED'))).toBe(false)
    expect(isExecuting(null)).toBe(false)
  })
})
