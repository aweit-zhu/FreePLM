import { describe, expect, it } from 'vitest'
import type { Delivery, FormConfig, PhaseConfig } from '@/api/types'
import * as types from '@/pages/settings/formTypes'
import * as cycles from '@/pages/settings/lifecycles'
import { canResend, resultText } from '@/pages/settings/programs'

const state = (code: string, category: FormConfig['states'][number]['category']) => ({ code, label: code, category, locked: false })
const move = (event: FormConfig['transitions'][number]['event'], from: string, to: string) => ({ event, from, to, teamRoleId: null, locked: false })
const config = (): FormConfig => ({
  name: '測試單',
  numberPattern: 'T-{YYYY}-{SEQ:4}',
  numberReset: 'YEARLY',
  fields: [],
  states: [state('D', 'DRAFT'), state('R', 'IN_REVIEW'), state('G', 'IN_PROGRESS'), state('C', 'COMPLETED'), state('X', 'TERMINATED')],
  transitions: [
    move('SUBMIT', 'D', 'R'),
    move('APPROVE', 'R', 'G'),
    move('RETURN', 'R', 'D'),
    move('REJECT', 'R', 'X'),
    move('WITHDRAW', 'R', 'D'),
    move('CANCEL', 'D', 'X'),
  ],
  actions: [],
})

describe('單據類型', () => {
  it('依格式產生編號範例', () => {
    const day = new Date(2026, 6, 1)
    expect(types.sampleNumber('IC-{YYYY}{MM}-{SEQ:4}', day)).toBe('IC-202607-0001')
    expect(types.sampleNumber('IC-{YYYY}', day)).toBeNull()
    expect(types.sampleNumber('IC {SEQ:4}', day)).toBeNull()
    expect(types.sampleNumber('{SEQ:2}{SEQ:2}', day)).toBeNull()
  })

  it('列出不能發布的原因', () => {
    expect(types.problemsOf(config())).toEqual([])
    const c = config()
    c.fields.push({ ...types.newField([]), dataType: 'SELECT' }, types.newField([]))
    c.actions.push(types.newAction())
    c.transitions.push(types.newTransition(c.states, null))
    c.transitions.shift()
    const problems = types.problemsOf(c)
    expect(problems).toHaveLength(5)
    expect(problems).toContain('缺少「送簽」的狀態切換')
    expect(problems).toContain('屬性名稱「新屬性」重複')
  })

  it('切換只能選擇適用的狀態', () => {
    const { states } = config()
    expect(types.statesFor(states, 'APPROVE', 'to').map((s) => s.code)).toEqual(['G', 'C'])
    expect(types.newTransition(states, 3)).toMatchObject({ from: 'G', to: 'C', teamRoleId: 3 })
  })

  it('刪除狀態時移除相關切換', () => {
    const c = config()
    types.removeState(c, 2)
    expect(c.transitions.map((t) => t.event)).not.toContain('APPROVE')
    expect(c.transitions).toHaveLength(5)
  })
})

describe('生命週期', () => {
  const phase = (label: string, extra: Partial<PhaseConfig> = {}): PhaseConfig => ({ ...cycles.newPhase([]), code: label, label, ...extra })

  it('指定開始走 EC 的階段後，之後的階段都需要', () => {
    const phases = [phase('甲'), phase('乙'), phase('丙')]
    cycles.setEcStart(phases, 1)
    expect(phases.map((p) => p.requiresEc)).toEqual([false, true, true])
    phases.push(phase('丁'))
    cycles.keepEcOrder(phases)
    expect(phases[3]!.requiresEc).toBe(true)
    cycles.setEcStart(phases, -1)
    expect(cycles.ecStart(phases)).toBe(-1)
  })

  it('專案須以唯一的結案階段結束', () => {
    const closed = phase('結案', { category: 'CLOSED' })
    expect(cycles.problemsOf('PROJECT', [phase('甲'), closed])).toEqual([])
    expect(cycles.problemsOf('PROJECT', [closed, phase('甲')])).toHaveLength(1)
    expect(cycles.problemsOf('PROJECT', [phase('甲'), { ...closed, label: '另一個' }, closed])).toHaveLength(1)
    expect(cycles.categoriesOf('PRODUCT').map((c) => c.value)).not.toContain('CLOSED')
  })

  it('檢查項目須填寫完整', () => {
    const phases = [phase('甲', { gates: [cycles.newGate('AUTO'), cycles.newGate('MANUAL')] }), phase('甲')]
    expect(cycles.problemsOf('PRODUCT', phases)).toHaveLength(5)
  })
})

describe('外部呼叫紀錄', () => {
  const delivery = (extra: Partial<Delivery>) => ({ status: 'FAILED', lastError: '逾時', responseCode: null, nextAttemptAt: null, ...extra }) as Delivery

  it('處理中不能重送', () => {
    expect(canResend(delivery({}))).toBe(true)
    expect(canResend(delivery({ status: 'RETRYING' }))).toBe(false)
  })

  it('說明結果', () => {
    expect(resultText(delivery({ status: 'SUCCEEDED', responseCode: 204 }))).toBe('HTTP 204')
    expect(resultText(delivery({ status: 'RETRYING', nextAttemptAt: '2026-07-01T00:00:00Z' }))).toContain('逾時，')
  })
})
