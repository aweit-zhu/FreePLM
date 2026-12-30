import type { GateConfig, PhaseCategory, PhaseConfig, SubjectKind } from '@/api/types'
import { freeName } from './formTypes'

const CATEGORIES: Record<PhaseCategory, string> = {
  PLANNING: '規劃',
  DEVELOPMENT: '開發',
  PILOT: '試產',
  PRODUCTION: '量產',
  DISCONTINUED: '停產',
  CLOSED: '結案',
}

/** 停產只用於產品，結案只用於專案。 */
export const categoriesOf = (kind: SubjectKind) =>
  Object.entries(CATEGORIES)
    .filter(([value]) => value !== (kind === 'PRODUCT' ? 'CLOSED' : 'DISCONTINUED'))
    .map(([value, label]) => ({ value: value as PhaseCategory, label }))

export const newPhase = (phases: PhaseConfig[]): PhaseConfig => ({
  code: null,
  label: freeName(
    '新階段',
    phases.map((p) => p.label),
  ),
  category: 'DEVELOPMENT',
  requiresEc: false,
  gates: [],
})

export const newGate = (kind: GateConfig['kind']): GateConfig => ({ kind, checkCode: null, description: '', teamRoleId: null, required: true })

/** 從第幾個階段開始必須走 EC；-1 代表都不需要。 */
export const ecStart = (phases: PhaseConfig[]) => phases.findIndex((p) => p.requiresEc)

export const setEcStart = (phases: PhaseConfig[], start: number) =>
  phases.forEach((p, i) => (p.requiresEc = start >= 0 && i >= start))

/** 調整順序或增減階段後，維持「開始之後都必須走 EC」。 */
export function keepEcOrder(phases: PhaseConfig[]) {
  setEcStart(phases, ecStart(phases))
}

/** 發布前可以立即發現的問題；完整的檢查由伺服器執行。 */
export function problemsOf(kind: SubjectKind, phases: PhaseConfig[]): string[] {
  const problems: string[] = []
  if (phases.length < 2) problems.push('至少需要兩個階段')
  const labels = phases.map((p) => p.label.trim())
  phases.forEach((p, i) => {
    if (!labels[i]) problems.push(`第 ${i + 1} 個階段沒有名稱`)
    else if (labels.indexOf(labels[i]!) !== i) problems.push(`階段名稱「${labels[i]}」重複`)
    p.gates.forEach((g, n) => {
      const name = `「${p.label}」的第 ${n + 1} 個檢查項目`
      if (!g.description.trim()) problems.push(`${name}沒有說明`)
      if (g.kind === 'AUTO' && !g.checkCode) problems.push(`${name}需要選擇自動檢查`)
      if (g.kind === 'MANUAL' && g.teamRoleId === null) problems.push(`${name}需要選擇確認的團隊角色`)
    })
  })
  if (kind === 'PROJECT' && phases.length && phases.findIndex((p) => p.category === 'CLOSED') !== phases.length - 1) {
    problems.push('專案的最後一個階段須為「結案」分類，且只能有一個')
  }
  return problems
}
