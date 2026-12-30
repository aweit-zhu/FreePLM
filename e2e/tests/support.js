import { expect } from '@playwright/test'

const PASSWORD = 'e2e-password-1'

export const button = (scope, name) => scope.getByRole('button', { name, exact: true })

/** 以頁面目前的登入身分呼叫 API，用於準備資料。 */
export async function api(page, method, path, body) {
  return page.evaluate(
    async ([method, path, body]) => {
      const token = decodeURIComponent(document.cookie.match(/XSRF-TOKEN=([^;]+)/)?.[1] ?? '')
      const response = await fetch('/api' + path, {
        method,
        headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token },
        body: body === undefined ? undefined : JSON.stringify(body),
      })
      const text = await response.text()
      if (!response.ok) throw new Error(`${method} ${path} ${response.status} ${text}`)
      return text ? JSON.parse(text) : null
    },
    [method, path, body],
  )
}

async function submitLogin(page, username, password) {
  await page.goto('/login')
  await page.getByLabel('帳號').fill(username)
  await page.getByLabel('密碼').fill(password)
  await button(page, '登入').click()
}

/** 以初始或臨時密碼登入，並更換為測試用的密碼。每個帳號使用獨立的瀏覽器環境。 */
export async function firstLogin(browser, username, password) {
  const page = await (await browser.newContext()).newPage()
  await submitLogin(page, username, password)
  await page.getByLabel('目前密碼').fill(password)
  await page.getByLabel('新密碼（至少 8 個字元）').fill(PASSWORD)
  await page.getByLabel('再次輸入新密碼').fill(PASSWORD)
  await button(page, '變更密碼').click()
  await page.waitForURL((url) => url.pathname === '/')
  return page
}

/** 初始管理員。重複執行測試時密碼已經更換過。 */
export async function adminLogin(browser, initialPassword) {
  const page = await (await browser.newContext()).newPage()
  await submitLogin(page, 'admin', PASSWORD)
  const failed = page.getByText('帳號或密碼錯誤')
  await expect(failed.or(page.getByRole('link', { name: '人員' }))).toBeVisible()
  if (!(await failed.isVisible())) return page
  await page.context().close()
  return firstLogin(browser, 'admin', initialPassword)
}

/** 建立人員、產品與團隊，並登入每個帳號。people 為姓名、系統角色與團隊角色，必須包含產品經理 manager。 */
export async function createTeam(browser, admin, run, people, productName) {
  const pages = {}
  const ids = {}
  const roles = await api(admin, 'GET', '/settings/roles')
  for (const [key, [name, role]] of Object.entries(people)) {
    const username = `${key}-${run}`
    const issued = await api(admin, 'POST', '/settings/users', {
      username,
      displayName: name + run,
      roleIds: [roles.find((r) => r.code === role).id],
    })
    ids[key] = issued.user.id
    pages[key] = await firstLogin(browser, username, issued.temporaryPassword)
  }
  const { product } = await api(pages.manager, 'POST', '/products', { code: `P-${run}`, name: productName, managerId: ids.manager })
  const teamRoles = await api(pages.manager, 'GET', '/teams/PRODUCT/roles')
  for (const [key, [, , role]] of Object.entries(people)) {
    if (role === 'PRODUCT_MANAGER') continue
    await api(pages.manager, 'POST', `/teams/PRODUCT/${product.id}/members`, {
      userId: ids[key],
      teamRoleId: teamRoles.find((r) => r.code === role).id,
    })
  }
  return { pages, ids, product, types: await api(pages.engineer, 'GET', '/form-types') }
}

/** 在可搜尋的選單輸入文字並選取第一個符合的項目。 */
export async function pick(page, scope, label, text) {
  const input = scope.getByLabel(label).last()
  await input.click()
  await input.fill(text)
  await page.getByRole('option', { name: text }).first().click()
}

export async function select(page, scope, label, option) {
  await scope.getByLabel(label).last().click()
  await page.getByRole('option', { name: option, exact: true }).click()
}

export async function submitForm(page) {
  await button(page, '送簽').click()
  await button(page.getByRole('dialog'), '確定').click()
  await expect(button(page, '撤回')).toBeVisible()
}

/** 開啟單據並核准自己的關卡。 */
export async function approve(page, formId) {
  await page.goto(`/forms/${formId}`)
  await button(page, '核准').click()
  await expect(button(page, '核准')).toBeHidden()
}

/** 在單據中出庫、執行修改並入庫。 */
export async function editInForm(page, label, change) {
  await button(page, `修改內容 ${label}`).click()
  await button(page, '出庫').click()
  await expect(page.getByText('你已出庫')).toBeVisible()
  await change()
  await expect(page.getByText('內容已儲存')).toBeVisible()
  await button(page, '入庫').click()
  await button(page.getByRole('dialog'), '入庫').click()
  await expect(button(page, '出庫')).toBeVisible()
}
