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
