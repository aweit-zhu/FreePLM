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
  { label: '我的簽核', icon: 'task_alt', to: '/approvals' },
  { label: '進階搜尋', icon: 'manage_search', to: '/search/advanced' },
  {
    label: '工程資料',
    icon: 'precision_manufacturing',
    children: [
      { label: '產品', icon: 'inventory_2', to: '/products' },
      { label: '專案', icon: 'event_note', to: '/projects' },
      { label: '零件', icon: 'settings_input_component', to: '/parts' },
      { label: 'BOM', icon: 'account_tree', to: '/boms' },
      { label: '文件', icon: 'description', to: '/documents' },
      { label: '廠商', icon: 'factory', to: '/suppliers' },
    ],
  },
  {
    label: '變更單據',
    icon: 'approval',
    children: [{ label: '單據', icon: 'assignment', to: '/forms' }],
  },
  {
    label: '系統設定',
    icon: 'tune',
    children: [
      { label: '人員', icon: 'group', to: '/settings/users', permission: 'access.manage' },
      { label: '角色與權限', icon: 'admin_panel_settings', to: '/settings/roles', permission: 'access.manage' },
      { label: '分類與單位', icon: 'category', to: '/settings/master-data', permission: 'setting.master_data' },
      { label: '自訂屬性', icon: 'playlist_add', to: '/settings/attributes', permission: 'setting.attribute' },
      { label: '單據類型', icon: 'dynamic_form', to: '/settings/form-types', permission: 'setting.form_type' },
      { label: '簽核流程', icon: 'route', to: '/settings/flows', permission: 'setting.workflow' },
      { label: '生命週期與團隊角色', icon: 'timeline', to: '/settings/lifecycle', permission: 'setting.lifecycle' },
      { label: '外部程式', icon: 'webhook', to: '/settings/programs', permission: 'setting.program' },
      { label: '儲存位置', icon: 'storage', to: '/settings/storage', permission: 'setting.storage' },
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
