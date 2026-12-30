import { ApiError } from '@/api/client'
import { notifyError } from './notify'

/** 欄位錯誤整理為「欄位 → 說明」；沒有對應欄位的錯誤以訊息顯示。 */
export function fieldErrors(error: unknown): Record<string, string> {
  if (error instanceof ApiError && error.errors.length && error.errors.every((e) => e.field) && error.code !== 'duplicate_part') {
    return Object.fromEntries(error.errors.map((e) => [e.field, e.message]))
  }
  notifyError(error)
  return {}
}
