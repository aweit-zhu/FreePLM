import { ApiError, api } from '@/api/client'
import type { StoredFile } from '@/api/types'

export const ACCEPTED = ['pdf', 'png', 'jpg', 'jpeg', 'dwg', 'dxf', 'step', 'stp', 'docx', 'xlsx', 'zip']
const MAX_MB = 50

/** 上傳前先檢查，避免傳完才被拒絕；伺服器仍會檢查內容。沒有問題時回傳 null。 */
export function fileProblem(file: Pick<File, 'name' | 'size'>): string | null {
  const extension = file.name.includes('.') ? file.name.split('.').pop()!.toLowerCase() : ''
  if (!ACCEPTED.includes(extension)) {
    return `不支援「${file.name}」的檔案類型，可以上傳：PDF、PNG、JPG、DWG、DXF、STEP、STP、DOCX、XLSX、ZIP`
  }
  if (file.size > MAX_MB * 1024 * 1024) return `「${file.name}」過大，單檔上限為 ${MAX_MB} MB`
  if (file.size === 0) return `「${file.name}」是空的檔案`
  return null
}

export function formatBytes(bytes: number): string {
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let value = bytes
  let unit = 0
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024
    unit++
  }
  return `${unit === 0 || value >= 100 ? Math.round(value) : value.toFixed(1)} ${units[unit]}`
}

/** source 為檔案所在的 API 路徑，例如 /document-revisions/3/files。 */
export const previewFile = (source: string, file: StoredFile) => api.blob(`${source}/${file.id}`, { preview: true })

/** 不是現行版次時由 confirm 詢問，同意後才下載。 */
export async function downloadFile(source: string, file: StoredFile, confirm: (reason: string) => Promise<boolean>) {
  let blob: Blob
  try {
    blob = await api.blob(`${source}/${file.id}`)
  } catch (e) {
    if (!(e instanceof ApiError) || e.code !== 'not_current') throw e
    if (!(await confirm(e.message))) return
    blob = await api.blob(`${source}/${file.id}`, { confirmed: true })
  }
  saveBlob(blob, file.name)
}

/** 由瀏覽器下載已取得的內容。 */
export function saveBlob(blob: Blob, name: string) {
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = name
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 60_000)
}

/** 匯出檔的檔名，加上台北日期。 */
export const exportName = (title: string, today = new Date()) =>
  `${title.replace(/[\\/:*?"<>|]/g, '_')}_${today.toLocaleDateString('sv-SE', { timeZone: 'Asia/Taipei' }).replaceAll('-', '')}.xlsx`
