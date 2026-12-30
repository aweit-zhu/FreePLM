import type { ApprovalRound, ApprovalStep, ApprovalTask, FormApproval, ProgramCall, ProgramResult, StepStatus, TaskStatus } from '@/api/types'

export const ROUND_LABELS: Record<ApprovalRound['status'], string> = {
  IN_PROGRESS: '簽核中',
  APPROVED: '已核准',
  RETURNED: '已退回',
  REJECTED: '已否決',
  WITHDRAWN: '已撤回',
}

export const STEP_STATUSES: Record<StepStatus, { label: string; color: string; icon: string }> = {
  WAITING: { label: '尚未開始', color: 'grey-6', icon: 'radio_button_unchecked' },
  ACTIVE: { label: '進行中', color: 'orange-9', icon: 'hourglass_top' },
  PASSED: { label: '通過', color: 'positive', icon: 'check' },
  SKIPPED: { label: '略過', color: 'grey-6', icon: 'redo' },
  ERROR: { label: '異常', color: 'negative', icon: 'error' },
  STOPPED: { label: '未完成', color: 'grey-6', icon: 'block' },
}

export const TASK_LABELS: Record<TaskStatus, string> = {
  WAITING: '尚未輪到',
  PENDING: '待簽',
  APPROVED: '核准',
  RETURNED: '退回',
  REJECTED: '否決',
  CANCELLED: '不需處理',
  REASSIGNED: '已改派',
}

export const RESULT_LABELS: Record<ProgramResult, string> = {
  PASS: '通過',
  ADD_APPROVAL: '需要加簽',
  RETURN: '退回',
  REJECT: '否決',
}

const CALL_LABELS: Record<ProgramCall['status'], string> = {
  PENDING: '等待執行',
  RETRYING: '等待重試',
  WAITING: '等待程式回覆',
  SUCCEEDED: '已完成',
  FAILED: '失敗',
  EXPIRED: '已失效',
}

/** 由代理人處理時同時顯示被代理人。 */
export const personOf = (t: ApprovalTask) =>
  t.actedByName && t.status !== 'REASSIGNED' && t.actedBy !== t.assigneeId ? `${t.actedByName}（代 ${t.assigneeName}）` : t.assigneeName

/** 程式關卡一次呼叫的結果。 */
export function callText(c: ProgramCall): string {
  if (c.resolvedBy) return `${c.resolvedBy} 人工判定為「${RESULT_LABELS[c.result!]}」`
  return c.result ? RESULT_LABELS[c.result] : CALL_LABELS[c.status]
}

/** 最近一次送簽有程式正在等待執行，很快會有結果。 */
export const isExecuting = (a: FormApproval | null) =>
  !!a?.rounds[0]?.steps.some((s) => s.status === 'ACTIVE' && s.calls.some((c) => c.status === 'PENDING'))

export function stepCaption(s: ApprovalStep): string {
  if (s.kind === 'PROGRAM') return `程式：${s.program}`
  return s.mode === 'ALL' ? '需要全部核准' : s.tasks.filter((t) => t.status !== 'REASSIGNED').length > 1 ? '其中一人核准即可' : ''
}
