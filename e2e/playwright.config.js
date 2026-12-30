import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: 'tests',
  // 主流程需要依序操作多個帳號，時間較長
  timeout: 180_000,
  expect: { timeout: 10_000 },
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: 'http://localhost:18088',
    // 沒有執行 playwright install 時，可以指定電腦上的瀏覽器，例如 msedge 或 chrome
    channel: process.env.E2E_CHANNEL || undefined,
    viewport: { width: 1366, height: 900 },
    timezoneId: 'Asia/Taipei',
    locale: 'zh-TW',
    actionTimeout: 10_000,
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
})
