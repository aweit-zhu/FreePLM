import { ApiError, api } from '@/api/client'
import type { DocumentType, StoredFile } from '@/api/types'

export const DOCUMENT_TYPES: Record<DocumentType, string> = {
  DRAWING: '圖面',
  SPECIFICATION: '規格書',
  TEST_REPORT: '測試報告',
  OTHER: '其他',
}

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

const uri = (revisionId: number, file: StoredFile) => `/document-revisions/${revisionId}/files/${file.id}`

export const previewFile = (revisionId: number, file: StoredFile) => api.blob(uri(revisionId, file), { preview: true })

/** 不是現行版次時由 confirm 詢問，同意後才下載。 */
export async function downloadFile(revisionId: number, file: StoredFile, confirm: (reason: string) => Promise<boolean>) {
  let blob: Blob
  try {
    blob = await api.blob(uri(revisionId, file))
  } catch (e) {
    if (!(e instanceof ApiError) || e.code !== 'not_current') throw e
    if (!(await confirm(e.message))) return
    blob = await api.blob(uri(revisionId, file), { confirmed: true })
  }
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = file.name
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 60_000)
}
