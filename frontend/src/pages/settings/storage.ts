import type { StorageStatus } from '@/api/types'

export const STORAGE_STATUSES: Record<StorageStatus, { label: string; hint: string }> = {
  WRITABLE: { label: '可寫入', hint: '可以設為新檔案的存放處' },
  READ_ONLY: { label: '唯讀', hint: '既有檔案可以下載，不存放新檔案' },
  DISABLED: { label: '停用', hint: '這個位置的檔案暫時無法下載，例如維修硬碟時' },
}
