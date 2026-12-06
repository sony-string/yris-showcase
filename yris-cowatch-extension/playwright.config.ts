import { defineConfig } from '@playwright/test'

/**
 * e2e — 빌드한 확장(`.output/chrome-mv3`)을 Chromium에 올려 본다(SPEC-FDH-234-ext-shell §4).
 * 확장은 영구 프로필에서만 올라가므로 브라우저는 `e2e/fixtures.ts`가 띄운다. 서버는 없다.
 */
export default defineConfig({
  testDir: './e2e',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 2 : 0,
  workers: process.env.CI ? 1 : undefined,
  reporter: 'html',
  use: {
    trace: 'on-first-retry',
  },
})
