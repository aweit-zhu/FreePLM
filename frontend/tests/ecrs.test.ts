import { Dialog, Notify, Quasar } from 'quasar'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createApp, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { api } from '@/api/client'
import type { EcrView } from '@/api/types'
import EcrPanel from '@/pages/ecrs/EcrPanel.vue'

const view = (extra: Partial<EcrView>): EcrView => ({
  canEdit: true,
  ecn: null,
  items: [{ id: 5, kind: 'BOM', subjectId: 9, number: 'P-1', name: '主機', note: '更換電源' }],
  impact: {
    uppers: [{ partId: 3, partNumber: 'P-9', name: '整機', via: 'P-1', products: 'TC-100', draftOnly: false }],
    products: [{ id: 1, code: 'TC-100', name: '溫控器' }],
  },
  ...extra,
})

async function mount(ecr: EcrView) {
  const changed = vi.fn()
  const root = document.createElement('div')
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/:all(.*)*', component: { render: () => null } }] })
  createApp(() => h(EcrPanel, { formId: 7, ecr, onChanged: changed }))
    .use(Quasar, { plugins: { Dialog, Notify } })
    .use(router)
    .mount(root)
  await router.isReady()
  return { root, changed }
}

describe('ECR 受影響項目', () => {
  afterEach(() => vi.restoreAllMocks())

  it('列出項目、上層零件與受影響產品', async () => {
    const { root } = await mount(view({}))
    expect(root.querySelector('a[href="/boms/9"]')?.textContent).toBe('P-1')
    expect(root.querySelector('a[href="/parts/3"]')?.textContent).toBe('P-9')
    expect(root.querySelector('a[href="/products/1"]')?.textContent).toContain('TC-100')
  })

  it('移除項目後傳回最新內容', async () => {
    const next = view({ items: [] })
    const remove = vi.spyOn(api, 'delete').mockResolvedValue(next)
    const { root, changed } = await mount(view({}))
    root.querySelector<HTMLButtonElement>('[aria-label="移除 P-1"]')!.click()
    await vi.waitFor(() => expect(changed).toHaveBeenCalledWith(next))
    expect(remove).toHaveBeenCalledWith('/ecrs/7/items/5')
  })

  it('不能編輯時沒有操作按鈕，並顯示歸屬的 ECN', async () => {
    const { root } = await mount(view({ canEdit: false, ecn: { id: 12, formNumber: 'ECN-2027-0001' } }))
    expect(root.querySelector('button')).toBeNull()
    expect(root.querySelector('a[href="/forms/12"]')?.textContent).toBe('ECN-2027-0001')
  })
})
