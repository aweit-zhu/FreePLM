import { Dialog, Notify, Quasar } from 'quasar'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createApp, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { api } from '@/api/client'
import type { PhaseCheck, PhaseReview } from '@/api/types'
import ReviewPanel from '@/pages/phases/ReviewPanel.vue'

const check = (extra: Partial<PhaseCheck>): PhaseCheck => ({
  itemId: 1,
  kind: 'MANUAL',
  description: '試產檢驗已通過',
  required: true,
  passed: false,
  problems: [],
  teamRole: '品保代表',
  confirmedBy: null,
  confirmedAt: null,
  note: null,
  ...extra,
})

const review = (extra: Partial<PhaseReview>): PhaseReview => ({
  fromLabel: '試產',
  toLabel: '量產',
  backward: false,
  toRequiresEc: true,
  checks: [],
  retiring: null,
  ...extra,
})

async function mount(data: PhaseReview) {
  const changed = vi.fn()
  const root = document.createElement('div')
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/:all(.*)*', component: { render: () => null } }] })
  createApp(() => h(ReviewPanel, { formId: 7, review: data, editable: true, onChanged: changed }))
    .use(Quasar, { plugins: { Dialog, Notify } })
    .use(router)
    .mount(root)
  await router.isReady()
  return { root, changed }
}

describe('階段檢查', () => {
  afterEach(() => vi.restoreAllMocks())

  it('列出自動檢查未通過的原因，以及負責確認的角色', async () => {
    const auto = check({ itemId: 2, kind: 'AUTO', description: '成品 BOM 已發行', problems: ['TC-1 的 BOM 尚未發行'], teamRole: null })
    const { root } = await mount(review({ checks: [{ result: auto, canConfirm: false }, { result: check({}), canConfirm: false }] }))
    expect(root.textContent).toContain('TC-1 的 BOM 尚未發行')
    expect(root.textContent).toContain('由品保代表確認')
    expect(root.textContent).toContain('必須走 ECR 與 ECN')
    expect(root.querySelector('button')).toBeNull()
  })

  it('負責的角色可以取消確認', async () => {
    const next = review({ checks: [{ result: check({}), canConfirm: true }] })
    const remove = vi.spyOn(api, 'delete').mockResolvedValue(next)
    const passed = check({ passed: true, confirmedBy: '李國豪', confirmedAt: '2026-12-30T01:00:00Z', note: 'DOC-9' })
    const { root, changed } = await mount(review({ checks: [{ result: passed, canConfirm: true }] }))
    expect(root.textContent).toContain('DOC-9')
    root.querySelector<HTMLButtonElement>('[aria-label="取消確認：試產檢驗已通過"]')!.click()
    await vi.waitFor(() => expect(changed).toHaveBeenCalledWith(next))
    expect(remove).toHaveBeenCalledWith('/phase-reviews/7/checks/1')
  })

  it('停產時列出專用零件並說明須透過 ECN 停用', async () => {
    const part = { id: 3, partNumber: 'CAS-1', name: '上蓋', rev: 'A', released: true, obsoleteFrom: null }
    const { root } = await mount(review({ toLabel: '停產', retiring: [part] }))
    expect(root.textContent).toContain('停用須透過 ECN')
    expect(root.textContent).toContain('CAS-1')
    expect((await mount(review({}))).root.textContent).not.toContain('停用須透過 ECN')
  })
})
