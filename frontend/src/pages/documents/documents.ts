import type { DocumentType } from '@/api/types'

export const DOCUMENT_TYPES: Record<DocumentType, string> = {
  DRAWING: '圖面',
  SPECIFICATION: '規格書',
  TEST_REPORT: '測試報告',
  OTHER: '其他',
}
