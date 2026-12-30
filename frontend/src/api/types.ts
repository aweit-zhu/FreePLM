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

export type SearchKind = 'PRODUCT' | 'PROJECT' | 'PART' | 'BOM' | 'DOCUMENT' | 'FORM'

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

/** limited 代表符合的資料過多，只列出前 total 筆。 */
export interface SearchResult extends Page<SearchHit> {
  limited: boolean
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
  history: { id: number; label: string; enteredAt: string }[]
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
}

export interface PartDuplicates {
  matches: {
    part: PartMatch
    waivers: { kind: 'EXACT' | 'SIMILAR'; reason: string; createdByName: string; createdAt: string }[]
  }[]
  pending: { id: number; approvedByName: string; grantedToName: string; reason: string; createdAt: string }[]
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
  document: { id: number; documentNumber: string; type: DocumentType; obsoleteFrom: string | null; obsolete: boolean }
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
  bom: { id: number; partId: number; partNumber: string; name: string; obsoleteFrom: string | null; obsolete: boolean }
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
