import { Quasar } from 'quasar'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createApp, h, type App } from 'vue'
import type { Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'

type Filter = (keyword: string, update: (fn: () => void) => void, abort: () => void) => Promise<void>
let app: App

/** 掛載元件，並取得傳給 q-select 的事件處理函式。 */
function mount(multiple = false) {
  const replies: ((found: Option[]) => void)[] = []
  const search = () => new Promise<Option[]>((resolve) => replies.push(resolve))
  const node = h(RemoteSelect, { label: '人員', search, multiple, modelValue: multiple ? [] : null })
  app = createApp({ render: () => node })
  app.use(Quasar, {}).mount(document.createElement('div'))
  const handlers = node.component!.subTree.props as unknown as { onFilter: Filter; 'onUpdate:modelValue': unknown }
  const select = (value: unknown) => [handlers['onUpdate:modelValue']].flat().forEach((f) => (f as (v: unknown) => void)(value))
  return { replies, select, filter: handlers.onFilter }
}

const typingPause = () => vi.advanceTimersByTimeAsync(250)

beforeEach(() => vi.useFakeTimers())
afterEach(() => {
  app.unmount()
  vi.useRealTimers()
})

describe('遠端搜尋選單', () => {
  const option = { label: '王志明', value: 1 }

  it('選定後放棄進行中的搜尋，不再打開選單', async () => {
    const { replies, select, filter } = mount()
    const update = vi.fn(), abort = vi.fn()
    const pending = filter('王', update, abort)
    await typingPause()
    select(option)
    expect(abort).toHaveBeenCalledOnce()
    replies[0]!([option])
    await pending
    expect(update).not.toHaveBeenCalled()
  })

  it('輸入停頓前就選定時，不送出搜尋', async () => {
    const { replies, select, filter } = mount()
    const abort = vi.fn()
    const pending = filter('王', vi.fn(), abort)
    select(option)
    await typingPause()
    await pending
    expect(replies).toHaveLength(0)
    expect(abort).toHaveBeenCalledOnce()
  })

  it('較早的搜尋較晚回應時，不影響新的結果', async () => {
    const { replies, filter } = mount()
    const oldUpdate = vi.fn(), oldAbort = vi.fn(), update = vi.fn()
    const first = filter('王', oldUpdate, oldAbort)
    await typingPause()
    const second = filter('王志', update, vi.fn())
    await typingPause()
    replies[1]!([option])
    await second
    replies[0]!([])
    await first
    expect(update).toHaveBeenCalledOnce()
    expect(oldUpdate).not.toHaveBeenCalled()
    expect(oldAbort).not.toHaveBeenCalled()
  })

  it('多選時選取一項不中斷搜尋', async () => {
    const { replies, select, filter } = mount(true)
    const update = vi.fn()
    const pending = filter('王', update, vi.fn())
    await typingPause()
    select([option])
    replies[0]!([option])
    await pending
    expect(update).toHaveBeenCalledOnce()
  })
})
