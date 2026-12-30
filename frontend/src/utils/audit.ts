import type { AuditEntry } from '@/api/types'

export const ACTION_LABELS: Record<string, string> = {
  CREATE: '新增',
  UPDATE: '修改',
  ACTIVATE: '啟用',
  DEACTIVATE: '停用',
  DELETE: '刪除',
  MEMBER_ADDED: '加入成員',
  MEMBER_REMOVED: '移出成員',
  CHECKED_OUT: '出庫',
  CHECKED_IN: '入庫',
  CHECKOUT_CANCELLED: '取消出庫',
  CHECKOUT_FORCE_CANCELLED: '強制取消出庫',
  SCOPE_CHANGED: '變更歸屬',
  DUPLICATE_EXPLAINED: '說明相似零件',
  DUPLICATE_WAIVED: '放行重複料號',
  FILE_DOWNLOADED: '下載檔案',
  FILE_PREVIEWED: '預覽檔案',
  STATE_CHANGED: '變更狀態',
  FORM_TRANSFERRED: '移交單據',
  PUBLISHED: '發布',
  TASK_REASSIGNED: '改派簽核',
  PROGRAM_RETRIED: '重新呼叫程式',
  PROGRAM_RESOLVED: '人工判定程式關卡',
  DELIVERY_RESENT: '重送外部呼叫',
  REVISED: '改版',
  REVISION_DELETED: '刪除草稿版次',
  RELEASED: '發行',
  OBSOLETED: '排定停用',
  ADOPTION_REASSIGNED: '改派 BOM 採用確認',
  CHECK_CONFIRMED: '確認檢查項目',
  CHECK_UNCONFIRMED: '取消確認檢查項目',
  LOGIN: '登入成功',
  LOGIN_FAILED: '登入失敗',
  PASSWORD_CHANGED: '變更密碼',
  PASSWORD_RESET: '重設密碼',
}

export const SUBJECT_LABELS: Record<string, string> = {
  USER: '人員',
  ROLE: '角色',
  PRODUCT: '產品',
  PROJECT: '專案',
  PART: '零件',
  SUPPLIER: '廠商',
  BOM: 'BOM',
  DOCUMENT: '文件',
  FORM: '單據',
  FORM_TYPE: '單據類型',
  APPROVAL_FLOW: '簽核流程',
  APPROVAL_DELEGATION: '簽核代理',
  PROGRAM: '外部程式',
  LIFECYCLE: '生命週期',
  TEAM_ROLE: '團隊角色',
  PART_CATEGORY: '零件分類',
  UOM: '計量單位',
  CUSTOM_ATTRIBUTE: '自訂屬性',
  STORAGE_LOCATION: '儲存位置',
}

const FIELD_LABELS: Record<string, string> = {
  username: '帳號',
  displayName: '姓名',
  active: '啟用',
  roles: '角色',
  name: '名稱',
  code: '代碼',
  permissions: '權限',
  description: '說明',
  phase: '階段',
  runState: '專案狀態',
  gateItem: '檢查項目',
  startDate: '開始日期',
  endDate: '結束日期',
  products: '產品',
  member: '成員',
  teamRole: '團隊角色',
  items: '成品料號',
  partNumber: '料號',
  specification: '規格',
  category: '分類',
  uom: '單位',
  source: '來源',
  scope: '歸屬',
  attributes: '自訂屬性',
  similarPart: '相似零件',
  grantedTo: '放行對象',
  version: '版本',
  checkedOutBy: '原出庫者',
  baseQuantity: '基準數量',
  lines: '明細',
  parent: '上層分類',
  decimalPlaces: '小數位數',
  target: '套用到',
  dataType: '類型',
  options: '選項',
  required: '送簽時必填',
  categories: '適用分類',
  order: '順序',
  documentNumber: '文件編號',
  type: '類型',
  files: '檔案',
  parts: '關聯零件',
  fileName: '檔名',
  path: '路徑',
  current: '新檔案的存放處',
  status: '狀態',
  formNumber: '單據編號',
  formType: '單據類型',
  title: '標題',
  state: '狀態',
  owner: '申請人',
  team: '負責團隊',
  attachments: '附件',
  numberPattern: '編號格式',
  numberReset: '流水號重新計算',
  fields: '屬性',
  states: '狀態',
  transitions: '狀態切換',
  actions: '流程動作',
  phases: '階段',
  canEdit: '可編輯資料',
  canManage: '可管理團隊',
  program: '外部程式',
  eventId: '識別碼',
  versionNo: '設定版本',
  warnPercent: '提醒比例（%）',
  step: '關卡',
  steps: '關卡',
  assignee: '簽核人',
  result: '判定結果',
  delegate: '代理人',
  url: '網址',
  timeoutSeconds: '等候秒數',
  maxAttempts: '最多嘗試次數',
  outputs: '回傳值',
  secretChanged: '更換金鑰',
  effectiveFrom: '生效日',
  obsoleteFrom: '停用日',
  changeItems: '變更項目',
  affectedItems: '受影響項目',
  sourceEcrs: '來源 ECR',
  manufacturer: '製造商',
  supplier: '供應商',
  contact: '聯絡資訊',
  manufacturerPart: '製造商料號',
  approvalStatus: '核准狀態',
  priority: '優先順序',
  quote: '報價',
  tasks: '執行項目',
}

function text(value: unknown): string {
  if (value === null || value === undefined || value === '') return '（空白）'
  if (typeof value === 'boolean') return value ? '是' : '否'
  if (Array.isArray(value)) return value.length ? value.map(text).join('、') : '（無）'
  if (typeof value !== 'object') return String(value)
  const entries = Object.entries(value)
  return entries.length ? entries.map(([k, v]) => `${k} ${text(v)}`).join('、') : '（無）'
}

export interface Change {
  field: string
  before: string | null
  after: string | null
}

/** 整理為逐欄的前後值；新增或刪除只有一側。 */
export function changesOf(entry: Pick<AuditEntry, 'beforeData' | 'afterData'>): Change[] {
  const { beforeData: before, afterData: after } = entry
  const fields = [...new Set([...Object.keys(before ?? {}), ...Object.keys(after ?? {})])]
  return fields.map((f) => ({
    field: FIELD_LABELS[f] ?? f,
    before: before ? text(before[f]) : null,
    after: after ? text(after[f]) : null,
  }))
}

const FORMAT = new Intl.DateTimeFormat('zh-TW', {
  timeZone: 'Asia/Taipei',
  dateStyle: 'medium',
  timeStyle: 'medium',
  hourCycle: 'h23',
})

export const formatTime = (iso: string) => FORMAT.format(new Date(iso))

/** 台北時間某日 00:00；addDays 用於取得「不含」的結束時間。 */
export function dayStart(date: string, addDays = 0): string | undefined {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return undefined
  const day = new Date(`${date}T00:00:00+08:00`)
  if (Number.isNaN(day.getTime())) return undefined
  day.setUTCDate(day.getUTCDate() + addDays)
  return day.toISOString()
}
