import { ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { PartDetail } from '@/api/types'
import { useAutosave } from '@/utils/autosave'
import { notifyError } from '@/utils/notify'

/** 載入零件並自動儲存工作副本；零件頁與單據內的編輯共用。 */
export function usePart(id: () => number) {
  const detail = ref<PartDetail | null>(null)
  const missing = ref(false)
  /** 每次載入後重建編輯畫面與歷程，避免沿用舊內容。 */
  const loaded = ref(0)
  let version = 0

  const autosave = useAutosave<Record<string, unknown>>(async (body) => {
    const saved = await api.put<{ version: number }>(`/parts/${id()}/working-copy`, { ...body, version })
    version = saved.version
  })

  async function load() {
    try {
      const found = await api.get<PartDetail>(`/parts/${id()}`)
      autosave.reset()
      version = found.checkout.version ?? 0
      detail.value = found
      loaded.value++
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) missing.value = true
      else notifyError(e)
    }
  }

  return { detail, missing, loaded, autosave, load }
}
