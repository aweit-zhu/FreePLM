import { type RouterHistory, createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

declare module 'vue-router' {
  interface RouteMeta {
    title?: string
    public?: boolean
    permission?: string
  }
}

export function createAppRouter(history: RouterHistory = createWebHistory()) {
  const router = createRouter({
    history,
    routes: [
      { path: '/login', component: () => import('@/pages/LoginPage.vue'), meta: { public: true, title: '登入' } },
      { path: '/password', component: () => import('@/pages/PasswordPage.vue'), meta: { title: '變更密碼' } },
      {
        path: '/',
        component: () => import('@/layouts/MainLayout.vue'),
        children: [
          { path: '', component: () => import('@/pages/HomePage.vue'), meta: { title: '首頁' } },
          {
            path: 'products',
            component: () => import('@/pages/products/SubjectListPage.vue'),
            props: { kind: 'PRODUCT' },
            meta: { title: '產品' },
          },
          {
            path: 'products/:id(\\d+)',
            component: () => import('@/pages/products/SubjectPage.vue'),
            props: (r) => ({ kind: 'PRODUCT', id: Number(r.params.id) }),
            meta: { title: '產品' },
          },
          {
            path: 'projects',
            component: () => import('@/pages/products/SubjectListPage.vue'),
            props: { kind: 'PROJECT' },
            meta: { title: '專案' },
          },
          {
            path: 'projects/:id(\\d+)',
            component: () => import('@/pages/products/SubjectPage.vue'),
            props: (r) => ({ kind: 'PROJECT', id: Number(r.params.id) }),
            meta: { title: '專案' },
          },
          { path: 'approvals', component: () => import('@/pages/approvals/InboxPage.vue'), meta: { title: '我的簽核' } },
          { path: 'search', component: () => import('@/pages/search/SearchPage.vue'), meta: { title: '搜尋' } },
          { path: 'search/advanced', component: () => import('@/pages/search/AdvancedSearchPage.vue'), meta: { title: '進階搜尋' } },
          { path: 'parts', component: () => import('@/pages/parts/PartListPage.vue'), meta: { title: '零件' } },
          {
            path: 'parts/:id(\\d+)',
            component: () => import('@/pages/parts/PartPage.vue'),
            props: (r) => ({
              id: Number(r.params.id),
              openRevision: Number(r.query.revision) || undefined,
              openTab: r.query.tab === 'mpns' ? 'mpns' : undefined,
            }),
            meta: { title: '零件' },
          },
          { path: 'notifications', component: () => import('@/pages/notifications/NotificationPage.vue'), meta: { title: '通知' } },
          { path: 'suppliers', component: () => import('@/pages/suppliers/CompanyListPage.vue'), meta: { title: '廠商' } },
          {
            path: 'suppliers/:id(\\d+)',
            component: () => import('@/pages/suppliers/CompanyPage.vue'),
            props: (r) => ({ id: Number(r.params.id) }),
            meta: { title: '廠商' },
          },
          { path: 'boms', component: () => import('@/pages/boms/BomListPage.vue'), meta: { title: 'BOM' } },
          {
            path: 'boms/:id(\\d+)',
            component: () => import('@/pages/boms/BomPage.vue'),
            props: (r) => ({ id: Number(r.params.id), openRevision: Number(r.query.revision) || undefined }),
            meta: { title: 'BOM' },
          },
          { path: 'documents', component: () => import('@/pages/documents/DocumentListPage.vue'), meta: { title: '文件' } },
          {
            path: 'documents/:id(\\d+)',
            component: () => import('@/pages/documents/DocumentPage.vue'),
            props: (r) => ({ id: Number(r.params.id), openRevision: Number(r.query.revision) || undefined }),
            meta: { title: '文件' },
          },
          { path: 'forms', component: () => import('@/pages/forms/FormListPage.vue'), meta: { title: '單據' } },
          {
            path: 'forms/:id(\\d+)',
            component: () => import('@/pages/forms/FormPage.vue'),
            props: (r) => ({ id: Number(r.params.id), openTab: ['items', 'sources', 'tasks', 'review', 'approval'].find((t) => t === r.query.tab) }),
            meta: { title: '單據' },
          },
          {
            path: 'settings/users',
            component: () => import('@/pages/settings/UsersPage.vue'),
            meta: { title: '人員', permission: 'access.manage' },
          },
          {
            path: 'settings/roles',
            component: () => import('@/pages/settings/RolesPage.vue'),
            meta: { title: '角色與權限', permission: 'access.manage' },
          },
          {
            path: 'settings/master-data',
            component: () => import('@/pages/settings/MasterDataPage.vue'),
            meta: { title: '分類與單位', permission: 'setting.master_data' },
          },
          {
            path: 'settings/attributes',
            component: () => import('@/pages/settings/AttributesPage.vue'),
            meta: { title: '自訂屬性', permission: 'setting.attribute' },
          },
          {
            path: 'settings/form-types',
            component: () => import('@/pages/settings/FormTypesPage.vue'),
            meta: { title: '單據類型', permission: 'setting.form_type' },
          },
          {
            path: 'settings/form-types/:id(\\d+)',
            component: () => import('@/pages/settings/FormTypePage.vue'),
            props: (route) => ({ id: Number(route.params.id) }),
            meta: { title: '單據類型', permission: 'setting.form_type' },
          },
          {
            path: 'settings/lifecycle',
            component: () => import('@/pages/settings/LifecyclePage.vue'),
            meta: { title: '生命週期與團隊角色', permission: 'setting.lifecycle' },
          },
          {
            path: 'settings/programs',
            component: () => import('@/pages/settings/ProgramsPage.vue'),
            meta: { title: '外部程式', permission: 'setting.program' },
          },
          {
            path: 'settings/flows',
            component: () => import('@/pages/settings/FlowsPage.vue'),
            meta: { title: '簽核流程', permission: 'setting.workflow' },
          },
          {
            path: 'settings/storage',
            component: () => import('@/pages/settings/StoragePage.vue'),
            meta: { title: '儲存位置', permission: 'setting.storage' },
          },
          {
            path: 'settings/audit',
            component: () => import('@/pages/settings/AuditPage.vue'),
            meta: { title: '稽核紀錄', permission: 'audit.view' },
          },
          {
            path: 'forbidden',
            name: 'forbidden',
            component: () => import('@/pages/MessagePage.vue'),
            props: { icon: 'lock', title: '沒有權限', text: '你目前的角色不能使用這個頁面。需要使用時，請聯絡系統管理員。' },
            meta: { title: '沒有權限' },
          },
          {
            path: ':path(.*)*',
            component: () => import('@/pages/MessagePage.vue'),
            props: { icon: 'search_off', title: '找不到頁面', text: '網址可能已變更，請從左側選單重新選擇。' },
            meta: { title: '找不到頁面' },
          },
        ],
      },
    ],
  })

  router.beforeEach(async (to) => {
    const auth = useAuthStore()
    if (!auth.loaded) await auth.load()
    if (to.meta.public) return auth.me ? '/' : true
    if (!auth.me) return { path: '/login', query: to.fullPath === '/' ? {} : { redirect: to.fullPath } }
    if (auth.me.mustChangePassword && to.path !== '/password') return '/password'
    if (to.meta.permission && !auth.can(to.meta.permission)) return { name: 'forbidden' }
    return true
  })
  router.afterEach((to) => {
    document.title = to.meta.title ? `${to.meta.title}｜FreePLM` : 'FreePLM'
  })
  return router
}
