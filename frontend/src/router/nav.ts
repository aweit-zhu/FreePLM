/** 左側樹狀選單。permission 省略時所有登入者皆可使用。 */
export interface NavItem {
  label: string
  icon: string
  to?: string
  permission?: string
  children?: NavItem[]
}

export const NAV: NavItem[] = [
  { label: '首頁', icon: 'home', to: '/' },
  {
    label: '系統設定',
    icon: 'tune',
    children: [
      { label: '人員', icon: 'group', to: '/settings/users', permission: 'access.manage' },
      { label: '角色與權限', icon: 'admin_panel_settings', to: '/settings/roles', permission: 'access.manage' },
      { label: '稽核紀錄', icon: 'history', to: '/settings/audit', permission: 'audit.view' },
    ],
  },
]

/** 移除沒有權限的項目，以及因此變空的群組。 */
export function visibleNav(items: NavItem[], can: (permission: string) => boolean): NavItem[] {
  return items.flatMap((item) => {
    if (item.permission && !can(item.permission)) return []
    if (!item.children) return [item]
    const children = visibleNav(item.children, can)
    return children.length ? [{ ...item, children }] : []
  })
}
