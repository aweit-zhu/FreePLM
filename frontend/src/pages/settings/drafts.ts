import { useQuasar } from 'quasar'
import { ref } from 'vue'
import { ApiError } from '@/api/client'
import { notifyError } from '@/utils/notify'

/** 「先存草稿、再發布」的設定頁共用的操作。 */
export function useDraftActions(isChanged: () => boolean) {
  const $q = useQuasar()
  const busy = ref(false)
  /** 儲存或發布時由伺服器回報的問題。 */
  const rejected = ref<string[]>([])

  const confirm = (title: string, message: string, ok: string) =>
    new Promise<boolean>((resolve) =>
      $q
        .dialog({ title, message, cancel: { flat: true, label: '返回' }, ok: { label: ok, color: 'primary' } })
        .onOk(() => resolve(true))
        .onDismiss(() => resolve(false)),
    )
  const canLeave = async () => !isChanged() || (await confirm('尚未儲存', '離開後，還沒儲存的修改會消失。', '不儲存'))

  async function run(action: () => Promise<void>) {
    busy.value = true
    rejected.value = []
    try {
      await action()
    } catch (e) {
      if (e instanceof ApiError && e.errors.length) rejected.value = e.errors.map((p) => p.message)
      else notifyError(e)
    } finally {
      busy.value = false
    }
  }

  return { busy, rejected, confirm, canLeave, run }
}
