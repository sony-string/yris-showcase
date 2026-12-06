import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 세션 가드를 지나는 로그인 선행 — 계정은 목 인증 대역(handlers.ts)의 것과 같아야 한다.
 * 목 상태는 MSW 워커 메모리에 있어 전체 리로드(goto)가 지운다 — 뒤로는 클라이언트 라우팅만 쓴다.
 */
async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

function itemTable(page: Page) {
  return page.getByRole('table', { name: '작품 풀' })
}

/**
 * 티어리스트 설정 여정 (SPEC-FDH-392-admin-web §4 케이스 3·7) — 손잡이 끌기와 포스터 자르기는 jsdom이
 * 그리지 못해 브라우저에서 본다. 목 처음 순서: 장송의 프리렌 · 약사의 혼잣말 2기 · 던전밥 · ….
 */
test('케이스 3·7 — 손잡이를 끌어 놓으면 순서를 저장하고, TMDB 포스터를 잘라 작품을 추가하면 표 끝에 포스터와 함께 선다', async ({
  page,
}) => {
  await login(page)
  await page
    .getByRole('navigation', { name: '어드민 전역 메뉴' })
    .getByRole('link', { name: '티어리스트 설정' })
    .click()
  await expect(itemTable(page)).toBeVisible()

  const saved = page.waitForRequest(
    (request) =>
      request.method() === 'PUT' &&
      request.url().endsWith('/v1/tier-list/items/order'),
  )
  await page
    .getByRole('button', { name: '던전밥 순서 바꾸기' })
    .dragTo(itemTable(page).getByRole('row', { name: '장송의 프리렌' }))
  expect((await saved).postDataJSON()).toStrictEqual({
    itemIds: [3, 1, 2, 4, 5, 6, 7, 8],
  })
  await expect(itemTable(page).getByRole('row').nth(1)).toHaveAccessibleName(
    '던전밥',
  )

  await page.getByRole('button', { name: '작품 추가' }).click()
  const dialog = page.getByRole('dialog', { name: '작품 추가' })
  await dialog.getByLabel('제목').fill('던전밥 2기')
  await dialog.getByRole('searchbox', { name: 'TMDB 검색' }).fill('던전밥')
  await dialog.getByRole('button', { name: '던전밥 포스터 2' }).click()
  const crop = page.getByRole('dialog', { name: '포스터 자르기' })
  await crop.getByRole('button', { name: '적용' }).click()
  await expect(dialog.getByRole('img', { name: '올릴 포스터' })).toBeVisible()
  await dialog.getByRole('button', { name: '추가' }).click()

  const added = itemTable(page).getByRole('row', { name: '던전밥 2기' })
  await expect(added.locator('img')).toHaveAttribute('src', /^blob:/)
  await expect(itemTable(page).getByRole('row').last()).toHaveAccessibleName(
    '던전밥 2기',
  )
})
