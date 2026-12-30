import { expect, test } from '@playwright/test'
import { adminLogin, api, approve, button, editInForm, firstLogin, pick, select, submitForm } from './support.js'

/** 每次執行使用不同的代碼，因此可以在同一個環境重複執行。 */
const RUN = Date.now().toString(36).toUpperCase()
const day = (offset) => new Date(Date.now() + offset * 86_400_000).toLocaleDateString('sv', { timeZone: 'Asia/Taipei' })
const formIdOf = (page) => Number(page.url().match(/forms\/(\d+)/)[1])

/** 姓名、系統角色與團隊角色。 */
const PEOPLE = {
  manager: ['王經理', 'RD_MANAGER', 'PRODUCT_MANAGER'],
  engineer: ['林工程', 'RD_ENGINEER', 'RD_MEMBER'],
  bomOwner: ['陳用料', 'RD_ENGINEER', 'RD_MEMBER'],
  lead: ['張主管', 'VIEWER', 'RD_LEAD'],
  qa: ['吳品保', 'QA', 'QA_REP'],
  maker: ['黃製造', 'MANUFACTURING', 'MANUFACTURING_REP'],
  documents: ['周文管', 'DOC_CONTROL', 'DOC_CONTROL_REP'],
}

test('零件發行、量產、ECR、ECN 到結案', async ({ browser }) => {
  const admin = await adminLogin(browser, 'e2e-initial-admin')
  const pages = {}
  const ids = {}
  let product, bulb, lamp, ecr, ecn, types

  /** 以 API 建立單據。 */
  const createForm = async (page, code, title) =>
    (
      await api(page, 'POST', '/forms', {
        typeId: types.find((t) => t.code === code).id,
        title,
        productId: product.id,
        attributes: { description: '建立初版', planned_effective_date: day(0) },
      })
    ).form
  const item = (page, label) => page.getByRole('region', { name: label, exact: true })

  await test.step('準備人員、產品與團隊', async () => {
    const roles = await api(admin, 'GET', '/settings/roles')
    for (const [key, [name, role]] of Object.entries(PEOPLE)) {
      const username = `${key}-${RUN}`
      const issued = await api(admin, 'POST', '/settings/users', {
        username,
        displayName: name + RUN,
        roleIds: [roles.find((r) => r.code === role).id],
      })
      ids[key] = issued.user.id
      pages[key] = await firstLogin(browser, username, issued.temporaryPassword)
    }
    product = (await api(pages.manager, 'POST', '/products', { code: `LAMP-${RUN}`, name: '檯燈', managerId: ids.manager })).product
    const teamRoles = await api(pages.manager, 'GET', '/teams/PRODUCT/roles')
    for (const [key, [, , role]] of Object.entries(PEOPLE)) {
      if (role === 'PRODUCT_MANAGER') continue
      await api(pages.manager, 'POST', `/teams/PRODUCT/${product.id}/members`, {
        userId: ids[key],
        teamRoleId: teamRoles.find((r) => r.code === role).id,
      })
    }
    types = await api(pages.engineer, 'GET', '/form-types')
  })

  await test.step('ECN 流程加入程式關卡', async () => {
    const program = await api(admin, 'POST', '/settings/programs', {
      name: `庫存檢查 ${RUN}`,
      url: 'http://program:8080/stock',
      secret: 'e2e-program-shared-secret',
      timeoutSeconds: 5,
      maxAttempts: 1,
      outputs: [],
      active: true,
    })
    const flow = (await api(admin, 'GET', '/settings/approval-flows')).find((f) => f.typeCode === 'ECN')
    const steps = flow.published.steps.filter((s) => s.kind === 'MANUAL')
    steps.splice(1, 0, { key: 'stock', name: '庫存檢查', kind: 'PROGRAM', endpointId: program.id, waitMode: 'IMMEDIATE', dueDays: 1 })
    const draft = await api(admin, 'PUT', `/settings/approval-flows/${flow.typeId}/draft`, { steps, version: flow.draftVersion })
    await api(admin, 'POST', `/settings/approval-flows/${flow.typeId}/publish`, { version: draft.draftVersion })
  })

  await test.step('以 Item Change 發行零件', async () => {
    const category = await api(admin, 'POST', '/settings/part-categories', { code: RUN, name: `燈具 ${RUN}` })
    const uom = await api(admin, 'POST', '/settings/uoms', { code: RUN, name: `個 ${RUN}`, decimalPlaces: 0 })
    const createPart = async (name, source) =>
      (
        await api(pages.engineer, 'POST', '/parts', {
          categoryId: category.id,
          uomId: uom.id,
          scope: 'DEDICATED',
          productIds: [product.id],
          // 規格使用隨機文字，避免被一料多號檢查視為相似零件
          name: `${name} ${crypto.randomUUID()}`,
          specification: crypto.randomUUID(),
          source,
          attributes: {},
        })
      ).part
    bulb = await createPart('燈泡', 'BUY')
    lamp = await createPart('檯燈本體', 'MAKE')
    await api(pages.manager, 'POST', `/products/${product.id}/items`, { partId: lamp.id })

    const page = pages.engineer
    const form = await createForm(page, 'IC', '發行檯燈零件')
    await page.goto(`/forms/${form.id}?tab=items`)
    for (const part of [bulb, lamp]) {
      await pick(page, page, '加入零件', part.partNumber)
      await button(page, '以「發行」加入').click()
      await expect(item(page, part.partNumber)).toBeVisible()
    }
    await submitForm(page)
    await approve(pages.lead, form.id)
    await approve(pages.qa, form.id)
    await page.goto(`/forms/${form.id}`)
    await expect(page.getByText('已發行').first()).toBeVisible()
  })

  await test.step('以 BOM Apply 發行 BOM', async () => {
    const page = pages.bomOwner
    const form = await createForm(page, 'BA', '發行檯燈 BOM')
    await page.goto(`/forms/${form.id}?tab=items`)
    await pick(page, page, '加入 BOM', lamp.partNumber)
    await button(page, '以「發行」加入').click()
    await editInForm(page, `${lamp.partNumber} 的 BOM`, async () => {
      await pick(page, page, '加入子零件', bulb.partNumber)
      await expect(page.getByLabel(`${bulb.partNumber} 的用量`)).toBeVisible()
    })
    await submitForm(page)
    await approve(pages.lead, form.id)
    await approve(pages.qa, form.id)
  })

  await test.step('以階段審查推進到量產', async () => {
    const page = pages.manager
    /** 每個階段需要人工確認的項目。 */
    const stages = [
      ['開發', [['lead', '產品需求與規格已確認']]],
      ['試產', [['qa', '設計驗證測試已完成']]],
      ['量產', [['qa', '試產檢驗已通過'], ['maker', '作業指導書與治具已就緒']]],
    ]
    for (const [phase, checks] of stages) {
      await page.goto(`/products/${product.id}`)
      await page.getByRole('tab', { name: '階段' }).click()
      await button(page, '建立階段審查').click()
      const create = button(page.getByRole('dialog'), '建立')
      await expect(create).toBeVisible()
      const target = page.getByRole('radio', { name: `進入「${phase}」` })
      if (await target.count()) await target.click()
      await create.click()
      await page.waitForURL(/forms\/\d+\?tab=review/)
      const review = formIdOf(page)
      for (const [who, check] of checks) {
        await pages[who].goto(`/forms/${review}?tab=review`)
        await button(pages[who], `確認已完成：${check}`).click()
        await button(pages[who].getByRole('dialog'), '確認已完成').click()
        await expect(button(pages[who], `取消確認：${check}`)).toBeVisible()
      }
      await submitForm(page)
      for (const who of ['qa', 'maker', 'lead']) await approve(pages[who], review)
    }
    await page.goto(`/products/${product.id}`)
    await expect(page.getByText('變更必須走 EC')).toBeVisible()
  })

  await test.step('量產零件不能使用 Item Change', async () => {
    const page = pages.engineer
    const form = await createForm(page, 'IC', '直接修改燈泡')
    await page.goto(`/forms/${form.id}?tab=items`)
    await pick(page, page, '加入零件', bulb.partNumber)
    await expect(page.getByRole('alert').filter({ hasText: 'ECR' })).toContainText(product.code)
    await expect(button(page, '以「改版」加入')).toHaveCount(0)
  })

  await test.step('提出 ECR 並核准', async () => {
    const page = pages.engineer
    await page.goto(`/parts/${bulb.id}`)
    await page.getByRole('link', { name: '提出 ECR' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.getByLabel('標題').fill('燈泡過熱改善')
    await pick(page, dialog, '負責的產品', product.code)
    await select(page, dialog, '變更原因類別', '品質改善')
    await select(page, dialog, '緊急程度', '一般')
    for (const [label, text] of Object.entries({
      問題描述: '點亮 4 小時後外殼超過 70 度',
      建議方案: '改用 7W 燈泡',
      成本影響: '每台增加 2 元',
      庫存影響: '舊燈泡用完為止',
      交期影響: '不影響',
      品質影響: '溫度降低 10 度',
    })) {
      await dialog.getByLabel(label).fill(text)
    }
    await button(dialog, '建立').click()
    await page.waitForURL(/forms\/\d+$/)
    ecr = formIdOf(page)
    await page.getByRole('tab', { name: '受影響項目（1）' }).click()
    await expect(item(page, '影響範圍').getByRole('link', { name: lamp.partNumber, exact: true })).toBeVisible()
    await submitForm(page)
    for (const who of ['lead', 'qa', 'maker']) await approve(pages[who], ecr)
  })

  await test.step('由 ECR 建立 ECN，並確認處理方式', async () => {
    const page = pages.engineer
    await page.goto(`/forms/${ecr}`)
    await button(page, '建立 ECN').click()
    const dialog = page.getByRole('dialog')
    await expect(dialog.getByLabel('標題')).toHaveValue('燈泡過熱改善')
    await dialog.getByLabel('變更說明').fill('燈泡由 9W 改為 7W')
    await dialog.getByLabel('計畫生效日').fill(day(1))
    await button(dialog, '建立').click()
    await page.getByRole('tab', { name: '來源 ECR（1）' }).waitFor()
    ecn = formIdOf(page)
    await page.getByRole('tab', { name: '變更項目（0）' }).click()
    await button(page, `選擇 零件 ${bulb.partNumber} 的處理方式`).click()
    await button(page, '以「改版」加入').click()
    await expect(item(page, bulb.partNumber)).toBeVisible()
    await expect(item(page, 'ECR 提出的項目')).toHaveCount(0)
    await expect(item(page, '影響範圍').getByRole('link', { name: product.code })).toBeVisible()
    await page.goto(`/forms/${ecr}`)
    await expect(page.getByText('執行中').first()).toBeVisible()
  })

  await test.step('在 ECN 內出庫修改並入庫，並指派執行項目', async () => {
    const page = pages.engineer
    await page.goto(`/forms/${ecn}?tab=items`)
    const specification = `7W ${crypto.randomUUID()}`
    await editInForm(page, bulb.partNumber, () => page.getByLabel('規格').fill(specification))
    await expect(page.getByText('與 A 版的差異')).toBeVisible()
    await expect(page.getByRole('cell', { name: specification }).first()).toBeVisible()
    await select(page, item(page, bulb.partNumber), '庫存處置', '用完為止')

    await page.getByRole('tab', { name: '執行項目（0）' }).click()
    await button(page, '新增執行項目').click()
    const dialog = page.getByRole('dialog')
    await dialog.getByLabel('要做的事').fill('更新作業指導書')
    await pick(page, dialog, '負責人', `黃製造${RUN}`)
    await dialog.getByLabel('期限').fill(day(7))
    await button(dialog, '儲存').click()
    await expect(page.getByRole('tab', { name: '執行項目（1）' })).toBeVisible()
  })

  await test.step('程式關卡與簽核', async () => {
    await submitForm(pages.engineer)
    await approve(pages.lead, ecn)
    // 程式在背景呼叫，通過後才輪到品保
    await expect(async () => {
      expect((await api(pages.qa, 'GET', `/forms/${ecn}/approval`)).tasks).toHaveLength(1)
    }).toPass({ timeout: 30_000 })
    await pages.qa.goto(`/forms/${ecn}?tab=approval`)
    await expect(pages.qa.getByText('庫存足夠')).toBeVisible()
    await approve(pages.qa, ecn)
    await approve(pages.documents, ecn)
    // 尚待 BOM 採用確認，不會發行
    await pages.engineer.goto(`/forms/${ecn}`)
    await expect(pages.engineer.getByText('簽核中').first()).toBeVisible()
  })

  await test.step('BOM 申請人確認採用後發行', async () => {
    const page = pages.bomOwner
    await page.goto(`/forms/${ecn}`)
    await button(page, '同意採用').click()
    await expect(page.getByText('已發行').first()).toBeVisible()
  })

  await test.step('自生效日起，BOM 使用 B 版', async () => {
    const page = pages.engineer
    const used = async (date) =>
      (await api(page, 'GET', `/parts/${lamp.id}/structure?date=${date}`)).find((r) => r.partNumber === bulb.partNumber).partVersion
    expect(await used(day(0))).toMatch(/^A/)
    expect(await used(day(1))).toMatch(/^B/)
  })

  await test.step('執行項目完成後結案', async () => {
    const page = pages.engineer
    const close = async () => {
      await page.goto(`/forms/${ecn}`)
      await button(page, '結案').click()
      await button(page.getByRole('dialog'), '結案').click()
    }
    await close()
    await expect(page.getByRole('alert').filter({ hasText: '無法結案' })).toContainText('更新作業指導書')

    const maker = pages.maker
    await maker.goto(`/forms/${ecn}?tab=tasks`)
    await button(maker, '標示完成 更新作業指導書').click()
    await maker.getByRole('dialog').getByLabel('執行結果').fill('已更新並公告')
    await button(maker.getByRole('dialog'), '完成').click()
    await expect(maker.getByRole('cell', { name: '已更新並公告' })).toBeVisible()

    await close()
    await expect(page.getByText('已結案').first()).toBeVisible()
    for (const form of [ecn, ecr]) {
      await page.goto(`/forms/${form}`)
      await expect(page.getByText('已結案').first()).toBeVisible()
    }
  })
})
