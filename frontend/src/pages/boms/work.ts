import { ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { BomDetail, BomWarning } from '@/api/types'
import { useAutosave } from '@/utils/autosave'
import { notifyError } from '@/utils/notify'

/** 載入 BOM 並自動儲存工作副本；BOM 頁與單據內的編輯共用。 */
export function useBom(id: () => number) {
  const detail = ref<BomDetail | null>(null)
  const missing = ref(false)
  const warnings = ref<BomWarning[]>([])
  /** 每次載入後重建編輯畫面與歷程，避免沿用舊內容。 */
  const loaded = ref(0)
  let version = 0

  const autosave = useAutosave<Record<string, unknown>>(async (body) => {
    const saved = await api.put<{ version: number; warnings: BomWarning[] }>(`/boms/${id()}/working-copy`, { ...body, version })
    version = saved.version
    warnings.value = saved.warnings
  })

  async function load(revisionId?: number) {
    try {
      const found = await api.get<BomDetail>(`/boms/${id()}`, { revisionId })
      autosave.reset()
      version = found.checkout.version ?? 0
      warnings.value = found.warnings
      detail.value = found
      loaded.value++
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) missing.value = true
      else notifyError(e)
    }
  }

  return { detail, missing, warnings, loaded, autosave, load }
}
