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
