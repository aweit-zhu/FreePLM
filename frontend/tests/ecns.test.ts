import { Dialog, Notify, Quasar } from 'quasar'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { type Component, createApp, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { api } from '@/api/client'
import type { ChangeView, EcnSuggestion, EcnTask, EcnView } from '@/api/types'
import ChangePanel from '@/pages/changes/ChangePanel.vue'
import TaskPanel from '@/pages/ecns/TaskPanel.vue'

async function mount(component: Component, props: Record<string, unknown>) {
  const root = document.createElement('div')
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/:all(.*)*', component: { render: () => null } }] })
  createApp(() => h(component, props))
    .use(Quasar, { plugins: { Dialog, Notify } })
    .use(router)
    .mount(root)
  await router.isReady()
  return root
}
const button = (root: HTMLElement, text: string) => [...root.querySelectorAll('button')].find((b) => b.textContent?.includes(text))

describe('ECN 變更項目', () => {
  afterEach(() => vi.restoreAllMocks())
  const change: ChangeView = { kinds: ['PART', 'BOM', 'DOCUMENT'], canEdit: true, released: false, effectiveDate: null, items: [] }
  const suggestion: EcnSuggestion = { kind: 'BOM', subjectId: 9, number: 'P-1', name: '主機', ecrs: 'ECR-2027-0001', note: '更換電源' }

  it('由 ECR 提出的項目選擇處理方式後加入', async () => {
    const get = vi.spyOn(api, 'get').mockResolvedValue({ actions: ['REVISE', 'OBSOLETE'], problem: null })
    const post = vi.spyOn(api, 'post').mockResolvedValue(change)
    const changed = vi.fn()
    const root = await mount(ChangePanel, { formId: 7, change, suggestions: [suggestion], onChanged: changed })
    expect(root.textContent).toContain('ECR-2027-0001：更換電源')
    button(root, '選擇處理方式')!.click()
    await vi.waitFor(() => expect(button(root, '以「改版」加入')).toBeTruthy())
    expect(get).toHaveBeenCalledWith('/changes/7/options', { kind: 'BOM', id: 9, partId: undefined })
    button(root, '以「改版」加入')!.click()
    await vi.waitFor(() => expect(changed).toHaveBeenCalledWith(change))
    expect(post).toHaveBeenCalledWith('/changes/7/items', { kind: 'BOM', id: 9, partId: undefined, action: 'REVISE' })
  })

  it('不能編輯時不列出待確認的項目', async () => {
    const root = await mount(ChangePanel, { formId: 7, change: { ...change, canEdit: false }, suggestions: [suggestion] })
    expect(root.textContent).not.toContain('ECR 提出的項目')
  })
})

describe('ECN 執行項目', () => {
  const task = (id: number, extra: Partial<EcnTask>): EcnTask => ({
    id, description: `工作${id}`, assigneeId: 1, assigneeName: '王小明', assigneeActive: true, dueDate: '2020-01-01', completedAt: null, result: '', ...extra,
  })
  const ecn = (extra: Partial<EcnView>): EcnView => ({
    canEdit: false, canPlan: false, canClose: false, ecrs: [], suggestions: [], impact: { uppers: [], products: [] }, tasks: [], ...extra,
  })

  it('負責人只看到標示完成，逾期的項目有標示', async () => {
    const root = await mount(TaskPanel, { formId: 7, ecn: ecn({ tasks: [{ task: task(1, {}), canComplete: true }] }) })
    expect(root.querySelector('[aria-label="標示完成 工作1"]')).toBeTruthy()
    expect(root.querySelector('[aria-label="編輯 工作1"]')).toBeNull()
    expect(root.textContent).toContain('逾期')
  })

  it('已完成的項目顯示結果且不能修改', async () => {
    const done = task(2, { completedAt: '2027-01-05T02:00:00Z', result: '已公告' })
    const root = await mount(TaskPanel, { formId: 7, ecn: ecn({ canPlan: true, tasks: [{ task: done, canComplete: false }] }) })
    expect(root.textContent).toContain('已公告')
    expect(root.textContent).not.toContain('逾期')
    expect(root.querySelector('[aria-label="編輯 工作2"]')).toBeNull()
  })
})
