export interface FieldError {
  field: string
  code: string
  message: string
}

export interface Page<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export type SearchKind = 'PRODUCT' | 'PROJECT' | 'PART' | 'BOM' | 'DOCUMENT' | 'FORM' | 'SUPPLIER'

/** revisionId、version 與 state 在沒有版次的資料為 null；latest 為 false 代表舊版次。 */
export interface SearchHit {
  type: SearchKind
  objectId: number
  revisionId: number | null
  version: string | null
  code: string
  title: string
  content: string
  state: RevisionState | 'OBSOLETE' | null
  latest: boolean
}

/** limited 代表符合的資料過多，只列出前 total 筆。mpns 為結果中的零件符合關鍵字的製造商料號。 */
export interface SearchResult extends Page<SearchHit> {
  limited: boolean
  mpns: { partId: number; manufacturer: string; mpn: string; status: MpnStatus }[]
}

export type SearchOperator =
  | 'CONTAINS' | 'NOT_CONTAINS' | 'EQ' | 'NE' | 'GT' | 'GE' | 'LT' | 'LE' | 'OLDER' | 'WITHIN' | 'EMPTY' | 'NOT_EMPTY'
export type SearchFieldType = 'TEXT' | 'NUMBER' | 'DATE' | 'CHOICE' | 'REFERENCE'
export type SearchReference = 'PERSON' | 'PART' | 'BOM' | 'DOCUMENT' | 'PRODUCT' | 'PROJECT' | 'FORM' | 'COMPANY' | 'CATEGORY'

/** 進階搜尋可以使用的欄位；key 以 a: 開頭的是自訂屬性。 */
export interface SearchField {
  key: string
  label: string
  type: SearchFieldType
  reference: SearchReference | null
  choices: { value: string; label: string }[] | null
}

export interface SearchOptions {
  fields: SearchField[]
  formTypes: { value: string; label: string }[]
}

/** columns 為編號與名稱以外另外顯示的欄位。 */
export interface AdvancedQuery {
  type: SearchKind
  formTypeId: number | null
  match: 'ALL' | 'ANY'
  rules: { field: string; operator: SearchOperator; value: string | null }[]
  includeOld: boolean
  columns: string[]
  sort: string | null
  descending: boolean
}

export interface AdvancedRow {
  id: number
  revisionId: number | null
  version: string | null
  code: string
  name: string
  state: RevisionState | 'OBSOLETE' | null
  latest: boolean
  values: Record<string, string>
}

export interface SavedSearchSummary {
  id: number
  name: string
  type: SearchKind
  ownerName: string
  mine: boolean
  shared: boolean
}

/** labels 為各條件引用的資料名稱，順序與條件相同。 */
export interface SavedSearch {
  id: number
  name: string
  ownerName: string
  mine: boolean
  shared: boolean
  version: number
  query: AdvancedQuery
  labels: (string | null)[]
}

export interface Me {
  id: number
  username: string
  displayName: string
  mustChangePassword: boolean
  permissions: string[]
  expiresAt: string
}

export interface RoleRef {
  id: number
  name: string
}

export interface User {
  id: number
  username: string
  displayName: string
  active: boolean
  lockedUntil: string | null
  mustChangePassword: boolean
  version: number
  roles: RoleRef[]
  teams: string[]
}

export interface IssuedPassword {
  user: User
  temporaryPassword: string
}

export interface Deactivation {
  user: User
  unfinishedWork: { kind: string; label: string }[]
}

export interface Role {
  id: number
  code: string
  name: string
  builtin: boolean
  active: boolean
  userCount: number
  version: number
  permissions: string[]
}

export interface Permission {
  code: string
  group: string
  label: string
}

export interface AuditEntry {
  id: number
  occurredAt: string
  actorId: number | null
  actorName: string | null
  action: string
  subjectType: string
  subjectId: number | null
  subjectLabel: string
  beforeData: Record<string, unknown> | null
  afterData: Record<string, unknown> | null
  reason: string | null
}

/** 選單項目。 */
export interface Option {
  value: number
  label: string
}

export interface Person {
  id: number
  username: string
  displayName: string
}

export interface Ref {
  id: number
  code: string
  name: string
}

export interface Phase {
  id: number
  code: string
  label: string
  category: string
  requiresEc: boolean
}

export interface PhaseProgress {
  currentId: number
  phases: Phase[]
  /** formId 為依據的階段審查單，初始階段為空。 */
  history: { id: number; label: string; enteredAt: string; formId: number | null; formNumber: string | null }[]
}

/** 產品或專案進行中的審查單，以及登入者可以選擇的目標階段。 */
export interface SubjectReview {
  open: { formId: number; formNumber: string; stateLabel: string } | null
  targets: Phase[]
}

export interface PhaseCheck {
  itemId: number
  kind: 'AUTO' | 'MANUAL'
  description: string
  required: boolean
  passed: boolean
  problems: string[]
  teamRole: string | null
  confirmedBy: string | null
  confirmedAt: string | null
  note: string | null
}

export interface PhaseReview {
  fromLabel: string
  toLabel: string
  backward: boolean
  toRequiresEc: boolean
  checks: { result: PhaseCheck; canConfirm: boolean }[]
  retiring: { id: number; partNumber: string; name: string; rev: string; released: boolean; obsoleteFrom: string | null }[] | null
}

export interface Product extends Ref {
  description: string
  phaseId: number
  phaseLabel: string
  requiresEc: boolean
  managers: string | null
  version: number
}

export interface Project extends Ref {
  startDate: string
  endDate: string
  runState: string
  phaseId: number
  phaseLabel: string
  managers: string | null
  version: number
}

/** 產品頁有 product 與 projects，專案頁有 project 與 products。 */
export interface SubjectDetail {
  product?: Product
  project?: Project
  projects?: Ref[]
  products?: Ref[]
  progress: PhaseProgress
  canEdit: boolean
  canDelete?: boolean
  runStates?: string[]
}

export interface TeamRole {
  id: number
  code: string
  label: string
  canEdit: boolean
  canManage: boolean
}

export interface TeamMember {
  id: number
  userId: number
  username: string
  displayName: string
  userActive: boolean
  teamRoleId: number
  roleCode: string
  roleLabel: string
  joinedOn: string
  leftOn: string | null
}

export interface Team {
  members: TeamMember[]
  managerRole: string
  canManage: boolean
  canAssignManager: boolean
}

export interface Category {
  id: number
  parentId: number | null
  code: string
  name: string
  active: boolean
  inUse: boolean
  version: number
}

export interface Uom {
  id: number
  code: string
  name: string
  decimalPlaces: number
  active: boolean
  inUse: boolean
  version: number
}

export type AttributeTarget = 'PART' | 'BOM' | 'BOM_LINE' | 'DOCUMENT'
export type AttributeType = 'TEXT' | 'NUMBER' | 'DATE' | 'SELECT'

/** 編輯與顯示用的自訂屬性；editable 為 false 時只能查看既有內容。 */
export interface AttributeField {
  id: number
  label: string
  dataType: AttributeType
  options: string[]
  required: boolean
  editable: boolean
}

export interface AttributeDefinition {
  id: number
  target: AttributeTarget
  label: string
  dataType: AttributeType
  options: string[]
  required: boolean
  active: boolean
  categories: Ref[]
  inUse: boolean
  version: number
}

export interface AttributeDefinitions {
  builtin: { label: string; dataType: AttributeType; required: boolean }[]
  attributes: AttributeDefinition[]
}

export type PartScope = 'COMMON' | 'DEDICATED'
export type PartSource = 'MAKE' | 'BUY'
export type RevisionState = 'DRAFT' | 'IN_REVIEW' | 'PENDING' | 'CURRENT' | 'SUPERSEDED'

export interface PartRow {
  id: number
  partNumber: string
  name: string
  specification: string
  categoryName: string
  uomCode: string
  source: PartSource
  scope: PartScope
  products: string | null
  rev: string
  iterationNo: number
  state: RevisionState
  currentRev: string | null
  obsolete: boolean
  obsoleteFrom: string | null
  revisionId: number
  checkedOutBy: number | null
  checkedOutByName: string | null
}

export interface PartRevision {
  id: number
  rev: string
  iterationNo: number
  name: string
  specification: string
  source: PartSource
  attributes: Record<string, string | number>
  state: RevisionState
  effectiveFrom: string | null
  changeNote: string
  updatedAt: string
  updatedByName: string | null
  releasedFormId: number | null
  releasedFormNumber: string | null
}

export interface PartDetail {
  part: {
    id: number
    partNumber: string
    categoryId: number
    categoryCode: string
    categoryName: string
    uomId: number
    uomCode: string
    uomName: string
    scope: PartScope
    obsoleteFrom: string | null
    obsolete: boolean
    obsoleteFormId: number | null
    obsoleteFormNumber: string | null
    version: number
  }
  products: Ref[]
  revisions: PartRevision[]
  checkout: Checkout<PartContent>
  attributes: AttributeField[]
  itemOf: Ref | null
  bomId: number | null
  canEdit: boolean
  canDelete: boolean
  canChangeScope: boolean
  canCreateBom: boolean
}

export interface PartMatch {
  id: number
  partNumber: string
  name: string
  specification: string
  categoryName: string
  kind: 'EXACT' | 'SIMILAR'
  /** 雙方共有的製造商與其料號。 */
  sharedMpn: string | null
}

export interface PartDuplicates {
  matches: {
    part: PartMatch
    waivers: { kind: 'EXACT' | 'SIMILAR'; reason: string; createdByName: string; createdAt: string }[]
  }[]
  pending: { id: number; approvedByName: string; grantedToName: string; reason: string; createdAt: string }[]
}

/** row 為 Excel 的列號。 */
export interface ImportIssue {
  row: number
  field: string
  message: string
  blocking: boolean
}

export interface ImportPreview {
  batchId: number
  fileName: string
  total: number
  valid: number
  errors: ImportIssue[]
  warnings: ImportIssue[]
}

/** comparison 在檔案有錯誤時為 null；version 於確認時帶回。 */
export interface BomImportPreview {
  file: ImportPreview
  comparison: Comparison | null
  version: number
}

export type WorkKind = 'APPROVAL' | 'ADOPTION' | 'TASK' | 'CHECKOUT' | 'FORM'

export interface WorkItem {
  kind: WorkKind
  subjectType: 'FORM' | 'PART' | 'BOM' | 'DOCUMENT'
  subjectId: number
  number: string
  title: string
  note: string
  dueDate: string | null
  overdue: boolean
  since: string
}

/** averageDays 為 null 代表期間內沒有核准的單據。 */
export interface DashboardStats {
  types: {
    typeId: number
    typeCode: string
    typeName: string
    states: { state: string; label: string; category: StateCategory; count: number }[]
    approved: number
    averageDays: number | null
  }[]
  months: { month: string; created: number; closed: number }[]
  approved: number
  averageDays: number | null
}

export type NotificationType =
  | 'APPROVAL_PENDING'
  | 'ADOPTION_PENDING'
  | 'FORM_APPROVED'
  | 'FORM_RETURNED'
  | 'FORM_REJECTED'
  | 'FORM_RELEASED'
  | 'FORM_COMMENTED'
  | 'PHASE_CHANGED'
  | 'TASK_ASSIGNED'
  | 'CHECKOUT_CANCELLED'
  | 'WORK_OVERDUE'
  | 'PROGRAM_FAILED'
  | 'DELIVERY_FAILED'
  | 'STORAGE_NEARLY_FULL'

/** readAt 為 null 代表未讀。 */
export interface Notification {
  id: number
  type: NotificationType
  subjectType: string | null
  subjectId: number | null
  message: string
  readAt: string | null
  createdAt: string
}

export interface Company {
  id: number
  code: string
  name: string
  manufacturer: boolean
  supplier: boolean
  contact: string
  active: boolean
  version: number
}

export type MpnStatus = 'EVALUATING' | 'APPROVED' | 'DISABLED'

/** supplied 代表這家廠商有報價。 */
export interface CompanyPart {
  partId: number
  partNumber: string
  partName: string
  manufacturerName: string
  mpn: string
  status: MpnStatus
  supplied: boolean
}

export interface ManufacturerPart {
  id: number
  manufacturerId: number
  manufacturerCode: string
  manufacturerName: string
  manufacturerActive: boolean
  mpn: string
  status: MpnStatus
  priority: number
  statusReason: string
  statusByName: string | null
  statusAt: string | null
  version: number
}

export interface Quote {
  id: number
  supplierId: number
  supplierName: string
  supplierActive: boolean
  unitPrice: string
  currency: string
  minOrderQty: string
  leadTimeDays: number
  validFrom: string
  validTo: string | null
  expired: boolean
  upcoming: boolean
  version: number
}

/** purchased 為 false 時是自製零件，不能新增。 */
export interface PartMpns {
  items: { mpn: ManufacturerPart; quotes: Quote[] }[]
  purchased: boolean
  canManage: boolean
  canApprove: boolean
}

/** 出庫中的完整內容，格式與後端的 PartData 相同。 */
export interface PartContent {
  categoryId: number
  uomId: number
  scope: PartScope
  productIds: number[]
  name: string
  specification: string
  source: PartSource
  attributes: Record<string, string | number>
}

export type VersionKind = 'PART' | 'BOM' | 'DOCUMENT'

/** 出庫狀態。denied 為不能出庫的原因；workingCopy 與 version 只提供給出庫者。 */
export interface Checkout<T = unknown> {
  userId: number | null
  userName: string | null
  checkedOutAt: string | null
  mine: boolean
  denied: string | null
  canForceCancel: boolean
  workingCopy: T | null
  version: number | null
}

export interface Iteration {
  id: number
  revisionId: number
  rev: string
  iterationNo: number
  note: string
  released: boolean
  createdByName: string | null
  createdAt: string
}

export interface FieldChange {
  label: string
  left: string | null
  right: string | null
  changed: boolean
}

export interface Comparison {
  fields: FieldChange[]
  items: { label: string; change: 'SAME' | 'ADDED' | 'REMOVED' | 'CHANGED'; fields: FieldChange[] }[]
  same: boolean
}

export interface PartSide {
  version: string
  released: boolean
  effectiveFrom: string | null
  bom: { id: number; version: string; released: boolean } | null
}

export interface PartComparison {
  left: PartSide
  right: PartSide
  part: Comparison
  bom: Comparison | null
  documents: Comparison
}

export type DocumentType = 'DRAWING' | 'SPECIFICATION' | 'TEST_REPORT' | 'OTHER'

export interface DocumentRow {
  id: number
  documentNumber: string
  type: DocumentType
  name: string
  revisionId: number
  rev: string
  iterationNo: number
  state: RevisionState
  currentRev: string | null
  obsolete: boolean
  checkedOutBy: number | null
  checkedOutByName: string | null
}

export interface DocumentRevision extends BomRevision {
  name: string
}

/** available 為 false 代表檔案所在的儲存位置目前無法使用。 */
export interface StoredFile {
  id: number
  name: string
  size: number
  sha256: string
  previewable: boolean
  available: boolean
  createdAt: string
  createdByName: string | null
}

export interface DocumentContent {
  type: DocumentType
  name: string
  attributes: Record<string, string | number>
  files: number[]
}

export interface DocumentDetail {
  document: {
    id: number
    documentNumber: string
    type: DocumentType
    obsoleteFrom: string | null
    obsolete: boolean
    obsoleteFormId: number | null
    obsoleteFormNumber: string | null
  }
  revisions: DocumentRevision[]
  revisionId: number
  content: DocumentContent
  files: StoredFile[]
  parts: { id: number; partNumber: string; name: string; common: boolean }[]
  checkout: Checkout<DocumentContent>
  attributes: AttributeField[]
  canLink: boolean
}

export interface PartDocument {
  id: number
  documentNumber: string
  type: DocumentType
  name: string
  currentRevisionId: number | null
  currentRev: string | null
  effectiveFrom: string | null
  obsolete: boolean
}

export type StorageStatus = 'WRITABLE' | 'READ_ONLY' | 'DISABLED'

export interface StorageLocation {
  id: number
  name: string
  path: string
  current: boolean
  status: StorageStatus
  warnPercent: number
  available: boolean
  totalBytes: number | null
  usedBytes: number | null
  nearlyFull: boolean
  fileCount: number
  version: number
}

export interface BomRow {
  id: number
  partId: number
  partNumber: string
  name: string
  revisionId: number
  rev: string
  iterationNo: number
  state: RevisionState
  currentRev: string | null
  obsolete: boolean
  checkedOutBy: number | null
  checkedOutByName: string | null
}

export interface BomRevision {
  id: number
  rev: string
  iterationNo: number
  state: RevisionState
  effectiveFrom: string | null
  changeNote: string
  updatedAt: string
  updatedByName: string | null
  releasedFormId: number | null
  releasedFormNumber: string | null
}

export interface BomSubstitute {
  partId: number
  quantity: number
}

export interface BomLine {
  lineNo: number
  partId: number
  quantity: number
  referenceDesignator: string
  attributes: Record<string, string | number>
  remark: string
  substitutes: BomSubstitute[]
}

export interface BomContent {
  description: string
  baseQuantity: number
  attributes: Record<string, string | number>
  lines: BomLine[]
}

export interface BomComponent {
  id: number
  partNumber: string
  name: string
  specification: string
  uomCode: string
  decimalPlaces: number
  obsoleteFrom: string | null
  released: boolean
}

export interface BomWarning {
  partId: number
  message: string
}

export interface BomDetail {
  bom: {
    id: number
    partId: number
    partNumber: string
    name: string
    obsoleteFrom: string | null
    obsolete: boolean
    obsoleteFormId: number | null
    obsoleteFormNumber: string | null
  }
  revisions: BomRevision[]
  revisionId: number
  content: BomContent
  components: BomComponent[]
  warnings: BomWarning[]
  checkout: Checkout<BomContent>
  attributes: AttributeField[]
  lineAttributes: AttributeField[]
}

export interface StructureRow {
  level: number
  partId: number
  partNumber: string
  name: string
  uomCode: string
  partVersion: string | null
  partReleased: boolean
  bomId: number | null
  bomVersion: string | null
  bomReleased: boolean
  baseQuantity: number | null
  lineNo: number | null
  quantity: number | null
  totalQuantity: number
  referenceDesignator: string | null
  remark: string | null
  obsolete: boolean
  substitutes: { partId: number; partNumber: string; name: string; quantity: number }[] | null
}

export interface Usage {
  childId: number
  partId: number
  partNumber: string
  name: string
  bomId: number
  version: string
  state: RevisionState
  quantity: number
  baseQuantity: number
  substitute: boolean
  productItemOf: string | null
}

export type FormFieldType =
  | 'TEXT'
  | 'LONG_TEXT'
  | 'NUMBER'
  | 'DATE'
  | 'SELECT'
  | 'PERSON'
  | 'PART'
  | 'BOM'
  | 'DOCUMENT'
  | 'PRODUCT'
  | 'PROJECT'
  | 'FORM'
  | 'ATTACHMENT'
  | 'CORE'

/** locked 為內建單據的欄位，由各單據的專屬畫面處理。 */
export interface FormField {
  key: string
  label: string
  dataType: FormFieldType
  requiredAt: 'CREATE' | 'SUBMIT' | 'OPTIONAL'
  options: { choices: string[]; maxLength: number | null; min: number | null; max: number | null }
  searchable: boolean
  locked: boolean
}

export type StateCategory = 'DRAFT' | 'IN_REVIEW' | 'APPROVED' | 'IN_PROGRESS' | 'COMPLETED' | 'TERMINATED'

export interface FormState {
  code: string
  label: string
  category: StateCategory
  locked: boolean
}

export interface FormType {
  id: number
  code: string
  name: string
  active: boolean
  canCreate: boolean
  fields: FormField[]
  states: FormState[]
}

export interface FormSummary {
  id: number
  formNumber: string
  typeId: number
  typeCode: string
  typeName: string
  title: string
  stateCode: string
  stateLabel: string
  category: StateCategory
  ownerId: number
  ownerName: string
  ownerActive: boolean
  productId: number | null
  projectId: number | null
  teamCode: string
  teamName: string
  cancelReason: string | null
  /** 只有 ECR 使用；尚未填寫時為空白。 */
  urgency: string | null
  /** 發行後的生效日。 */
  effectiveDate: string | null
  createdAt: string
  updatedAt: string
  closedAt: string | null
  version: number
}

/** value 為儲存的內容，text 為顯示文字；引用的資料已刪除時 text 為 null。 */
export interface FormValue {
  value: string
  text: string | null
}

export type FormValues = Record<string, FormValue>

export interface FormRow {
  form: FormSummary
  values: FormValues
}

/** fieldKey 為附件屬性的代碼，null 為一般附件。 */
export interface FormAttachment {
  fieldKey: string | null
  file: StoredFile
}

export interface FormDetail {
  form: FormSummary
  fields: FormField[]
  values: FormValues
  attachments: FormAttachment[]
  canEdit: boolean
  canCancel: boolean
  manualStates: FormState[]
}

export interface FormComment {
  id: number
  authorName: string
  body: string
  createdAt: string
}

// ---- 簽核 ----

export type ProgramResult = 'PASS' | 'ADD_APPROVAL' | 'RETURN' | 'REJECT'
export type StepKind = 'MANUAL' | 'PROGRAM'
export type StepMode = 'ANY' | 'ALL'

export interface PendingTask {
  taskId: number
  formId: number
  formNumber: string
  title: string
  typeName: string
  ownerName: string
  stepName: string
  /** 被代理人的姓名，自己的任務為 null。 */
  delegator: string | null
  startedAt: string
  dueDate: string
  overdue: boolean
}

export interface ProgramError {
  stepId: number
  formId: number
  formNumber: string
  title: string
  typeName: string
  ownerName: string
  stepName: string
  note: string
}

export interface ApprovalInbox {
  tasks: PendingTask[]
  programErrors: ProgramError[]
}

export type TaskStatus = 'WAITING' | 'PENDING' | 'APPROVED' | 'RETURNED' | 'REJECTED' | 'CANCELLED' | 'REASSIGNED'

export interface ApprovalTask {
  id: number
  assigneeId: number
  assigneeName: string
  assigneeActive: boolean
  status: TaskStatus
  actedBy: number | null
  actedByName: string | null
  actedAt: string | null
  comment: string | null
  reassignedFromId: number | null
  reassignReason: string | null
}

export interface ProgramCall {
  status: 'PENDING' | 'RETRYING' | 'WAITING' | 'SUCCEEDED' | 'FAILED' | 'EXPIRED'
  result: ProgramResult | null
  message: string | null
  outputs: { label: string; value: string }[]
  attempts: number
  createdAt: string
  respondedAt: string | null
  resolvedBy: string | null
  resolveReason: string | null
  lastError: string | null
}

export type StepStatus = 'WAITING' | 'ACTIVE' | 'PASSED' | 'SKIPPED' | 'ERROR' | 'STOPPED'

export interface ApprovalStep {
  id: number
  stepNo: number
  name: string
  kind: StepKind
  mode: StepMode | null
  program: string | null
  status: StepStatus
  note: string | null
  startedAt: string | null
  finishedAt: string | null
  dueDate: string | null
  overdue: boolean
  tasks: ApprovalTask[]
  calls: ProgramCall[]
}

export interface ApprovalRound {
  roundNo: number
  status: 'IN_PROGRESS' | 'APPROVED' | 'RETURNED' | 'REJECTED' | 'WITHDRAWN'
  applicantName: string
  submittedAt: string
  finishedAt: string | null
  steps: ApprovalStep[]
}

export interface MyTask {
  id: number
  stepName: string
  delegator: string | null
}

export interface FormApproval {
  canSubmit: boolean
  canWithdraw: boolean
  canReassign: boolean
  canRetry: boolean
  canResolve: boolean
  tasks: MyTask[]
  rounds: ApprovalRound[]
}

// ---- 發行類單據 ----

export type ChangeAction = 'RELEASE' | 'REVISE' | 'OBSOLETE'
export type StockDisposition = 'USE_UP' | 'REWORK' | 'SCRAP' | 'NO_IMPACT'

/** diff 為與前一個已發行版次的差異，停用時為 null；previous 於首次發行時為 null。 */
export interface ChangeItem {
  id: number
  kind: VersionKind
  subjectId: number
  number: string
  name: string
  action: ChangeAction
  revisionId: number | null
  status: 'DRAFT' | 'IN_REVIEW' | 'RELEASED' | null
  heldBy: string | null
  stockDisposition: StockDisposition | null
  diff: { previous: string | null; version: string; comparison: Comparison } | null
}

/** effectiveDate 發行後為生效日，發行前為現在完成簽核時的生效日，否決或取消後為 null。 */
export interface ChangeView {
  kinds: VersionKind[]
  canEdit: boolean
  released: boolean
  effectiveDate: string | null
  items: ChangeItem[]
}

export interface EcrItem {
  id: number
  kind: VersionKind
  subjectId: number
  number: string
  name: string
  note: string
}

/** uppers 為使用受影響項目的上層零件，其 products 為以它為成品的產品代碼。 */
export interface Impact {
  uppers: { partId: number; partNumber: string; name: string; via: string; products: string | null; draftOnly: boolean }[]
  products: Ref[]
}

/** ecn 為目前歸屬的 ECN。 */
export interface EcrView {
  canEdit: boolean
  ecn: { id: number; formNumber: string } | null
  items: EcrItem[]
  impact: Impact
}

export interface EcrRef {
  id: number
  formNumber: string
  title: string
  urgency: string
}

/** ECR 提出、尚未加入 ECN 的項目。 */
export interface EcnSuggestion {
  kind: VersionKind
  subjectId: number
  number: string
  name: string
  ecrs: string
  note: string
}

export interface EcnTask {
  id: number
  description: string
  assigneeId: number
  assigneeName: string
  assigneeActive: boolean
  dueDate: string
  completedAt: string | null
  result: string
}

/** canEdit 為可以增減 ECR，canPlan 為可以增減執行項目，canClose 為有權結案。 */
export interface EcnView {
  canEdit: boolean
  canPlan: boolean
  canClose: boolean
  ecrs: EcrRef[]
  suggestions: EcnSuggestion[]
  impact: Impact
  tasks: { task: EcnTask; canComplete: boolean }[]
}

/** 如何出庫：DRAFT 直接出庫、CHANGE 建立變更單據、ECR 須先提出 ECR、DENIED 不能出庫。 */
export interface CheckoutOptions {
  mode: 'DRAFT' | 'CHANGE' | 'ECR' | 'DENIED'
  message: string | null
  formId: number | null
  formNumber: string | null
  typeCode: string
  products: Ref[]
  ecrTypeId: number | null
}

export interface AdoptionConfirm {
  id: number
  roundNo: number
  partId: number
  partNumber: string
  bomId: number
  bomPartNumber: string
  bomPartName: string
  assigneeId: number
  assigneeName: string
  assigneeActive: boolean
  result: 'PENDING' | 'AGREED' | 'DISAGREED' | 'CANCELLED' | 'REASSIGNED'
  actedBy: number | null
  actedByName: string | null
  actedAt: string | null
  comment: string
  createdAt: string
}

/** tasks 為登入者可以處理的確認；delegator 為被代理人，自己的待辦為 null。 */
export interface Adoption {
  tasks: { assigneeId: number; delegator: string | null; boms: number }[]
  canReassign: boolean
  confirms: AdoptionConfirm[]
}

export interface AdoptionTask {
  formId: number
  formNumber: string
  title: string
  typeName: string
  ownerName: string
  assigneeId: number
  assigneeName: string
  boms: number
  createdAt: string
  dueDate: string
  overdue: boolean
}

export interface Delegation {
  id: number
  delegatorName: string
  delegateName: string
  startDate: string
  endDate: string
}

export interface Delegations {
  mine: Delegation[]
  forMe: Delegation[]
}

// ---- 簽核流程設定 ----

export type RuleSource = 'FIELD' | 'FACT' | 'ADD_APPROVAL' | 'OUTPUT'
export type RuleOperator = 'EQ' | 'NE' | 'GT' | 'GE' | 'LT' | 'LE' | 'CONTAINS' | 'EMPTY' | 'NOT_EMPTY'

export interface FlowRule {
  source: RuleSource
  step: string | null
  key: string | null
  operator: RuleOperator | null
  value: string | null
}

export interface FlowAssignee {
  teamRoleId: number | null
  userId: number | null
  userName: string | null
}

export interface FlowStep {
  key: string
  name: string
  kind: StepKind
  mode: StepMode | null
  assignees: FlowAssignee[]
  handler: string | null
  endpointId: number | null
  waitMode: 'IMMEDIATE' | 'CALLBACK' | null
  dueDays: number
  condition: { match: 'ALL' | 'ANY'; rules: FlowRule[] } | null
}

export interface ApprovalFlow {
  typeId: number
  typeCode: string
  typeName: string
  typeActive: boolean
  published: { versionNo: number; publishedAt: string; steps: FlowStep[] } | null
  draft: FlowStep[] | null
  draftVersion: number
  fields: FormField[]
  facts: { key: string; label: string }[]
}

export interface ProgramOutput {
  key: string
  label: string
  type: 'NUMBER' | 'TEXT' | 'BOOLEAN'
}

export interface FlowOptions {
  teamRoles: { id: number; label: string }[]
  builtins: { code: string; label: string; description: string; outputs: ProgramOutput[] }[]
  endpoints: { id: number; name: string; active: boolean; outputs: ProgramOutput[] }[]
}

export type FormActionEvent = 'SUBMIT' | 'APPROVE' | 'RETURN' | 'REJECT' | 'CLOSE'
export type FormEvent = 'SUBMIT' | 'APPROVE' | 'RETURN' | 'REJECT' | 'WITHDRAW' | 'CANCEL' | 'MANUAL' | 'SYSTEM'
export type NumberReset = 'YEARLY' | 'MONTHLY' | 'NEVER'

export interface FormTransition {
  from: string
  to: string
  event: FormEvent
  /** 只用於手動切換。 */
  teamRoleId: number | null
  locked: boolean
}

/** handler 為內建動作，endpointId 為外部程式，恰有一個。 */
export interface FormAction {
  event: FormActionEvent
  handler: string | null
  endpointId: number | null
  settings: Record<string, unknown>
  locked: boolean
}

/** 尚未儲存的新屬性沒有 key。 */
export type FormFieldConfig = Omit<FormField, 'key'> & { key: string | null }

export interface FormConfig {
  name: string
  numberPattern: string
  numberReset: NumberReset
  fields: FormFieldConfig[]
  states: FormState[]
  transitions: FormTransition[]
  actions: FormAction[]
}

/** published 為空代表尚未發布；draft 為空代表沒有尚未發布的修改。 */
export interface FormTypeSettings {
  id: number
  code: string
  builtin: boolean
  active: boolean
  published: { versionNo: number; publishedAt: string; config: FormConfig } | null
  draft: FormConfig | null
  version: number
}

export interface FormTypeOptions {
  handlers: { code: string; label: string; typeCodes: string[] }[]
  teamRoles: { id: number; label: string }[]
  endpoints: { id: number; label: string }[]
}

/** 金鑰只會寫入，不會傳回。 */
export interface Program {
  id: number
  name: string
  url: string
  timeoutSeconds: number
  maxAttempts: number
  outputs: ProgramOutput[]
  active: boolean
  secretConfigured: boolean
  version: number
}

export interface ProgramSettings {
  available: boolean
  allowedHosts: string[]
  programs: Program[]
}

export type DeliveryStatus = 'PENDING' | 'RETRYING' | 'SUCCEEDED' | 'FAILED'

export interface Delivery {
  id: number
  /** 重試與重送時不變。 */
  eventId: string
  formId: number
  formNumber: string
  title: string
  endpointId: number
  endpointName: string
  event: FormActionEvent
  status: DeliveryStatus
  attempts: number
  responseCode: number | null
  lastError: string | null
  nextAttemptAt: string | null
  createdAt: string
  finishedAt: string | null
}

export type SubjectKind = 'PRODUCT' | 'PROJECT'
export type PhaseCategory = 'PLANNING' | 'DEVELOPMENT' | 'PILOT' | 'PRODUCTION' | 'DISCONTINUED' | 'CLOSED'

/** 自動檢查使用 checkCode，人工確認使用 teamRoleId。 */
export interface GateConfig {
  kind: 'AUTO' | 'MANUAL'
  checkCode: string | null
  description: string
  teamRoleId: number | null
  required: boolean
}

/** 尚未儲存的新階段沒有 code。 */
export interface PhaseConfig {
  code: string | null
  label: string
  category: PhaseCategory
  requiresEc: boolean
  gates: GateConfig[]
}

export interface LifecycleSetting {
  kind: SubjectKind
  published: { versionNo: number; publishedAt: string; config: { phases: PhaseConfig[] } }
  draft: { phases: PhaseConfig[] } | null
  draftVersion: number
  checks: { code: string; label: string }[]
  teamRoles: { id: number; label: string }[]
}

export interface TeamRoleSetting {
  role: {
    id: number
    code: string
    label: string
    canEdit: boolean
    canManage: boolean
    active: boolean
    builtin: boolean
    members: number
    version: number
  }
  /** 產品經理與專案經理不能改名、停用或取消管理團隊。 */
  manager: boolean
}
