import { useQuasar } from 'quasar'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { fieldErrors } from './form'

/** SAVED 已儲存、PENDING 等待或正在儲存、INCOMPLETE 必填欄位未填、FAILED 內容有錯誤而未儲存。 */
export type SaveState = 'SAVED' | 'PENDING' | 'INCOMPLETE' | 'FAILED'

/**
 * 停止輸入後自動儲存，同時只送出一個請求，並以最後的內容為準。
 *
 * @param save 儲存內容；失敗時拋出錯誤，並轉為欄位說明
 */
export function createAutosave<T>(save: (content: T) => Promise<void>, delay = 700) {
  const state = ref<SaveState>('SAVED')
  const errors = ref<Record<string, string>>({})
  let pending: { content: T } | null = null
  let timer: ReturnType<typeof setTimeout> | undefined
  let running: Promise<void> | null = null

  async function run() {
    while (pending) {
      const { content } = pending
      pending = null
      try {
        await save(content)
        if (!pending) {
          errors.value = {}
          if (state.value === 'PENDING') state.value = 'SAVED'
        }
      } catch (e) {
        if (!pending) {
          errors.value = fieldErrors(e)
          state.value = 'FAILED'
        }
      }
    }
  }

  function start() {
    clearTimeout(timer)
    running ??= run().finally(() => (running = null))
    return running
  }

  return {
    state,
    errors,
    /** content 為 null 代表必填欄位尚未填寫，先不儲存。 */
    change(content: T | null) {
      clearTimeout(timer)
      if (!content) {
        pending = null
        state.value = 'INCOMPLETE'
        return
      }
      pending = { content }
      state.value = 'PENDING'
      timer = setTimeout(start, delay)
    },
    /** 立即儲存，並回傳是否已沒有未儲存的內容。 */
    async flush(): Promise<boolean> {
      while (pending || running) await start()
      return state.value === 'SAVED'
    },
    /** 放棄未儲存的內容，用於重新載入。 */
    reset() {
      clearTimeout(timer)
      pending = null
      state.value = 'SAVED'
      errors.value = {}
    },
  }
}

/** 頁面使用的自動儲存：離開頁面前先儲存，無法儲存時詢問是否放棄。 */
export function useAutosave<T>(save: (content: T) => Promise<void>) {
  const $q = useQuasar()
  const autosave = createAutosave(save)
  const warn = (e: BeforeUnloadEvent) => {
    if (autosave.state.value !== 'SAVED') e.preventDefault()
  }
  onMounted(() => window.addEventListener('beforeunload', warn))
  onBeforeUnmount(() => {
    window.removeEventListener('beforeunload', warn)
    autosave.reset()
  })
  onBeforeRouteLeave(async () => {
    if (await autosave.flush()) return true
    return new Promise<boolean>((resolve) => {
      $q.dialog({
        title: '有內容尚未儲存',
        message: '最後的修改有錯誤或未填完，離開後會遺失。先前已儲存的內容不受影響。',
        cancel: { flat: true, label: '繼續編輯' },
        ok: { label: '離開', color: 'negative' },
      })
        .onOk(() => resolve(true))
        .onCancel(() => resolve(false))
    })
  })
  return { ...autosave, label: computed(() => LABELS[autosave.state.value]) }
}

const LABELS: Record<SaveState, string> = {
  SAVED: '內容已儲存，入庫後其他人才看得到。',
  PENDING: '儲存中…',
  INCOMPLETE: '還有必填欄位未填，尚未儲存。',
  FAILED: '內容有錯誤，尚未儲存。',
}
