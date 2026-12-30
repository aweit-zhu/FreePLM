import { api } from '@/api/client'
import type { Option, Page, Person, Product, Project } from '@/api/types'

/** 產品與專案共用畫面，差異集中在這裡。 */
export type Kind = 'PRODUCT' | 'PROJECT'

export const KINDS = {
  PRODUCT: { label: '產品', path: '/products', manager: '產品經理', caption: '專用零件屬於產品，由產品團隊維護。' },
  PROJECT: { label: '專案', path: '/projects', manager: '專案經理', caption: '一個專案可以對應多個產品。' },
} as const

export const RUN_STATES: Record<string, { label: string; color: string }> = {
  ACTIVE: { label: '進行中', color: 'positive' },
  PAUSED: { label: '暫停', color: 'warning' },
  CANCELLED: { label: '已取消', color: 'grey-7' },
  CLOSED: { label: '已結案', color: 'grey-7' },
}

export const searchPeople = async (keyword: string): Promise<Option[]> =>
  (await api.get<Person[]>('/people', { keyword })).map((p) => ({ value: p.id, label: `${p.displayName}（${p.username}）` }))

export const searchProducts = async (keyword: string): Promise<Option[]> =>
  (await api.get<Page<Product>>('/products', { keyword })).items.map((p) => ({ value: p.id, label: `${p.code} ${p.name}` }))

export const searchProjects = async (keyword: string): Promise<Option[]> =>
  (await api.get<Page<Project>>('/projects', { keyword })).items.map((p) => ({ value: p.id, label: `${p.code} ${p.name}` }))
