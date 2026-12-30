import { ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { DocumentDetail, StoredFile } from '@/api/types'
import { useAutosave } from '@/utils/autosave'
import { notifyError } from '@/utils/notify'

type SavedFiles = { version: number; files: StoredFile[] }

/** 載入文件、自動儲存工作副本並處理檔案；文件頁與單據內的編輯共用。 */
export function useDocument(id: () => number) {
  const detail = ref<DocumentDetail | null>(null)
  const missing = ref(false)
  const uploading = ref(false)
  /** 每次載入後重建編輯畫面與歷程，避免沿用舊內容。 */
  const loaded = ref(0)
  let version = 0

  /** 自動儲存與檔案異動共用同一個版本，因此依序送出。 */
  let queue: Promise<unknown> = Promise.resolve()
  function inOrder<T>(action: () => Promise<T>): Promise<T> {
    const result = queue.then(action)
    queue = result.catch(() => undefined)
    return result
  }

  const autosave = useAutosave<Record<string, unknown>>((body) =>
    inOrder(async () => {
      const saved = await api.put<{ version: number }>(`/documents/${id()}/working-copy`, { ...body, version })
      version = saved.version
    }),
  )

  async function load(revisionId?: number) {
    try {
      const found = await api.get<DocumentDetail>(`/documents/${id()}`, { revisionId })
      autosave.reset()
      version = found.checkout.version ?? 0
      detail.value = found
      loaded.value++
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) missing.value = true
      else notifyError(e)
    }
  }

  /** 等待上傳與儲存完成，回傳是否已沒有未儲存的內容。 */
  async function settle(): Promise<boolean> {
    await queue
    return autosave.flush()
  }

  async function changeFiles(action: () => Promise<SavedFiles>) {
    try {
      const saved = await inOrder(async () => {
        const result = await action()
        version = result.version
        return result
      })
      detail.value!.files = saved.files
    } catch (e) {
      notifyError(e)
    }
  }

  async function upload(files: File[]) {
    uploading.value = true
    for (const file of files) {
      await changeFiles(() => api.upload<SavedFiles>(`/documents/${id()}/files`, file, { version }))
    }
    uploading.value = false
  }

  const remove = (file: StoredFile) =>
    changeFiles(() => api.delete<SavedFiles>(`/documents/${id()}/files/${file.id}`, { version }))

  return { detail, missing, uploading, loaded, autosave, load, settle, upload, remove }
}
