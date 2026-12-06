import { expect, sidepanelUrl, test } from './fixtures'

test('빌드한 확장을 올리면 서비스 워커가 등록되고 패널이 열린다 — #66', async ({
  page,
  serviceWorker,
  extensionId,
}) => {
  expect(serviceWorker.url()).toBe(
    `chrome-extension://${extensionId}/background.js`,
  )

  await page.goto(sidepanelUrl(extensionId))

  await expect(page.getByRole('region', { name: 'P00' })).toBeVisible()
})

test('쿠키 없는 새 프로필에서 패널을 열면 서버 없이 P00 자리가 보인다 — #67', async ({
  page,
  extensionId,
}) => {
  await page.goto(sidepanelUrl(extensionId))

  await expect(page.getByRole('region', { name: 'P00' })).toBeVisible()
})
