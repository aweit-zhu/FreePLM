import { expect, test } from '@playwright/test'
import { adminLogin, api, approve, button, createTeam, pick, select, submitForm } from './support.js'
import { xlsx } from './xlsx.js'

/** 每次執行使用不同的代碼，因此可以在同一個環境重複執行。 */
const RUN = `X${Date.now().toString(36).toUpperCase()}`
const today = new Date().toLocaleDateString('sv', { timeZone: 'Asia/Taipei' })

const PEOPLE = {
  manager: ['王經理', 'RD_MANAGER', 'PRODUCT_MANAGER'],
  engineer: ['林工程', 'RD_ENGINEER', 'RD_MEMBER'],
  lead: ['張主管', 'VIEWER', 'RD_LEAD'],
  qa: ['吳品保', 'QA', 'QA_REP'],
  documents: ['周文管', 'DOC_CONTROL', 'DOC_CONTROL_REP'],
}

test.describe.configure({ mode: 'serial' })

test.describe('例外情況', () => {
  let admin, pages, ids, product, types, category, uom

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(120_000)
    admin = await adminLogin(browser, 'e2e-initial-admin')
    ;({ pages, ids, product, types } = await createTeam(browser, admin, RUN, PEOPLE, '夜燈'))
    category = await api(admin, 'POST', '/settings/part-categories', { code: RUN, name: `夜燈零件 ${RUN}` })
    uom = await api(admin, 'POST', '/settings/uoms', { code: RUN, name: `個 ${RUN}`, decimalPlaces: 0 })
  })

  const createForm = async (code, title) =>
    (
      await api(pages.engineer, 'POST', '/forms', {
        typeId: types.find((t) => t.code === code).id,
        title,
        productId: product.id,
        attributes: { description: '建立初版', planned_effective_date: today },
      })
    ).form

  /** 建立含有一個新零件的 Item Change。 */
  const partForm = async (title) => {
    const { part } = await api(pages.engineer, 'POST', '/parts', {
      categoryId: category.id,
      uomId: uom.id,
      scope: 'DEDICATED',
      productIds: [product.id],
      name: crypto.randomUUID(),
      specification: '',
      source: 'BUY',
      attributes: {},
    })
    const form = await createForm('IC', title)
    await api(pages.engineer, 'POST', `/changes/${form.id}/items`, { kind: 'PART', id: part.id, action: 'RELEASE' })
    return form
  }

  test('退回後修改並重新送簽', async () => {
    const form = await partForm('發行夜燈外殼')
    const { engineer, lead, qa } = pages
    await engineer.goto(`/forms/${form.id}`)
    await submitForm(engineer)

    await lead.goto(`/forms/${form.id}`)
    await button(lead, '退回').click()
    await expect(lead.getByRole('region', { name: '簽核' }).getByRole('alert')).toBeVisible()
    await lead.getByLabel('意見（退回或否決時必填）').fill('請補充變更原因')
    await button(lead, '退回').click()
    await expect(button(lead, '退回')).toBeHidden()

    await engineer.goto(`/forms/${form.id}?tab=approval`)
    await expect(engineer.getByRole('heading', { name: '第 1 次送簽：已退回' })).toBeVisible()
    await expect(engineer.getByText('請補充變更原因').first()).toBeVisible()
    await engineer.goto(`/forms/${form.id}`)
    await button(engineer, '編輯').click()
    const dialog = engineer.getByRole('dialog')
    await dialog.getByLabel('變更原因').fill('外殼改為霧面，減少刮痕')
    await button(dialog, '儲存').click()
    await expect(engineer.getByText('已儲存').first()).toBeVisible()
    await submitForm(engineer)

    // 重新由第一關開始
    await approve(lead, form.id)
    await approve(qa, form.id)
    await engineer.goto(`/forms/${form.id}`)
    await expect(engineer.getByText('已發行').first()).toBeVisible()
  })

  test('主管休假時由代理人簽核', async () => {
    const { engineer, lead, manager, qa } = pages
    await lead.goto('/approvals')
    await lead.getByRole('tab', { name: '代理人' }).click()
    await pick(lead, lead, '代理人', `王經理${RUN}`)
    await lead.getByLabel('開始日期').fill(today)
    await lead.getByLabel('結束日期').fill(today)
    await button(lead, '新增').click()
    await expect(button(lead, `移除代理人 王經理${RUN}`)).toBeVisible()

    const form = await partForm('發行夜燈底座')
    await engineer.goto(`/forms/${form.id}`)
    await submitForm(engineer)
    await manager.goto('/approvals')
    await manager.getByRole('link', { name: `${form.formNumber} 發行夜燈底座` }).click()
    await expect(manager.getByText(`（代 張主管${RUN}）`).first()).toBeVisible()
    await button(manager, '核准').click()
    await expect(button(manager, '核准')).toBeHidden()

    await approve(qa, form.id)
    await engineer.goto(`/forms/${form.id}?tab=approval`)
    await expect(engineer.getByText(`王經理${RUN}（代 張主管${RUN}）`)).toBeVisible()
    await engineer.goto(`/forms/${form.id}`)
    await expect(engineer.getByText('已發行').first()).toBeVisible()

    await button(lead, `移除代理人 王經理${RUN}`).click()
    await expect(button(lead, `移除代理人 王經理${RUN}`)).toBeHidden()
  })

  test('程式關卡異常後由管理員處理', async () => {
    const { engineer, lead, documents } = pages
    // 沒有服務的位址，呼叫後會失敗
    const program = await api(admin, 'POST', '/settings/programs', {
      name: `圖面檢查 ${RUN}`,
      url: 'http://program:8080/broken',
      secret: 'e2e-program-shared-secret',
      timeoutSeconds: 5,
      maxAttempts: 1,
      outputs: [],
      active: true,
    })
    const flow = (await api(admin, 'GET', '/settings/approval-flows')).find((f) => f.typeCode === 'DC')
    const steps = flow.published.steps.filter((s) => s.kind === 'MANUAL')
    steps.splice(1, 0, { key: 'check', name: '圖面檢查', kind: 'PROGRAM', endpointId: program.id, waitMode: 'IMMEDIATE', dueDays: 1 })
    const draft = await api(admin, 'PUT', `/settings/approval-flows/${flow.typeId}/draft`, { steps, version: flow.draftVersion })
    await api(admin, 'POST', `/settings/approval-flows/${flow.typeId}/publish`, { version: draft.draftVersion })

    const { document: file } = await api(engineer, 'POST', '/documents', { type: 'DRAWING', name: `外殼圖 ${RUN}` })
    const revision = (await api(engineer, 'GET', `/documents/${file.id}`)).revisions[0].id
    await api(engineer, 'POST', `/versions/DOCUMENT/${revision}/checkout`)
    await engineer.goto(`/documents/${file.id}`)
    await engineer
      .locator('input[type=file]')
      .first()
      .setInputFiles({ name: '外殼圖.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4 示範圖面') })
    await expect(engineer.getByText('外殼圖.pdf').first()).toBeVisible()
    await api(engineer, 'POST', `/versions/DOCUMENT/${revision}/checkin`, { note: '初版' })
    const form = await createForm('DC', '發行夜燈外殼圖')
    await api(engineer, 'POST', `/changes/${form.id}/items`, { kind: 'DOCUMENT', id: file.id, action: 'RELEASE' })
    await engineer.goto(`/forms/${form.id}`)
    await submitForm(engineer)
    await approve(lead, form.id)

    // 不會自動通過，由管理員處理
    await expect(async () => {
      expect((await api(admin, 'GET', '/approvals')).programErrors.map((e) => e.formId)).toContain(form.id)
    }).toPass({ timeout: 30_000 })
    await admin.goto('/approvals')
    await admin.getByRole('tab', { name: /程式關卡異常/ }).click()
    await admin.getByRole('link', { name: `${form.formNumber} 發行夜燈外殼圖` }).click()
    await expect(admin.getByText('異常', { exact: true }).first()).toBeVisible()
    await button(admin, '人工判定').click()
    const dialog = admin.getByRole('dialog')
    await select(admin, dialog, '判定結果', '通過')
    await dialog.getByLabel('原因').fill('已由文管以人工檢查圖面')
    await button(dialog, '送出判定').click()
    await expect(dialog).toBeHidden()

    await approve(documents, form.id)
    await engineer.goto(`/forms/${form.id}`)
    await expect(engineer.getByText('已發行').first()).toBeVisible()
  })

  test('以 Excel 匯入零件', async () => {
    const page = pages.engineer
    const header = ['料號', '名稱*', '規格', '分類代碼*', '單位代碼*', '來源*', '歸屬*', '適用產品代碼']
    const row = (name, source) => [`${RUN}-${name}`, `${name} ${crypto.randomUUID()}`, '', RUN, RUN, source, '產品專用', product.code]
    const file = (...rows) => ({
      name: '零件.xlsx',
      mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
      buffer: xlsx([header, ...rows]),
    })
    await page.goto('/parts')
    await button(page, '匯入').click()
    const dialog = page.getByRole('dialog')
    const choose = (content) => dialog.locator('input[type=file]').setInputFiles(content)

    // 有錯誤時整份不匯入
    await choose(file(row('LENS', '外購'), row('PLATE', '租用')))
    await expect(dialog.getByRole('status').first()).toContainText('有 1 個錯誤')
    await expect(dialog.getByRole('cell', { name: '來源' })).toBeVisible()
    await expect(button(dialog, '匯入')).toBeDisabled()

    await choose(file(row('LENS', '外購'), row('PLATE', '自製')))
    await expect(dialog.getByRole('status').first()).toContainText('2 列可以匯入')
    await button(dialog, '匯入 2 個零件').click()
    await expect(dialog).toBeHidden()
    const found = await api(page, 'GET', `/parts?keyword=${RUN}-&size=10`)
    expect(found.items.map((p) => p.partNumber)).toEqual(expect.arrayContaining([`${RUN}-LENS`, `${RUN}-PLATE`]))
    await expect(page.getByText(`${RUN}-PLATE`)).toBeVisible()
  })

  test.afterAll(async () => {
    expect(ids.manager).toBeTruthy()
    for (const page of [admin, ...Object.values(pages)]) await page.context().close()
  })
})
