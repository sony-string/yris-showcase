import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/** 목 인증 대역(handlers.ts)의 계정. */
async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

function reviewTable(page: Page) {
  return page.getByRole('table', { name: '닉네임 검토 목록' })
}

/**
 * 닉네임 검토 여정 스모크 (SPEC-FDH-327-admin-web 케이스 51).
 *
 * 화면 테스트가 거르기·확인·상세 이동을 각각 보므로 실제 브라우저에서 한 줄기로 다시 본다. 목 세션은
 * 탭 메모리라 로그인 뒤에는 클라이언트 라우팅으로만 옮긴다(회원 여정과 같은 전제).
 */
test('사이드바에서 닉네임 검토로 들어가 문제없음을 확인하고, 확인됨에서 회원 상세로 갔다 돌아온다', async ({
  page,
}) => {
  await login(page)

  await page
    .getByRole('navigation', { name: '어드민 전역 메뉴' })
    .getByRole('link', { name: '닉네임 검토', exact: true })
    .click()
  await expect(
    page.getByRole('heading', { level: 1, name: '닉네임 검토' }),
  ).toBeVisible()
  await expect(page).toHaveURL(/\/nickname-reviews$/)

  const firstRow = reviewTable(page).getByRole('row').nth(1)
  await expect(firstRow).toContainText('Phantom #301956')
  await expect(firstRow).toContainText('0.66')
  await expect(page.getByText('10건', { exact: true })).toBeVisible()
  await expect(
    page.getByText('색은 판정 당시 그 질문 기준값 대비예요'),
  ).toBeVisible()
  // 사칭 기준값만 0.20인 판정 — 사칭 칸이 높음이고 툴팁이 판정 당시 기준값이다.
  const gildongImpersonation = reviewTable(page)
    .getByRole('row')
    .filter({ hasText: '길동01012345678 #507311' })
    .getByRole('cell')
    .nth(3)
    .locator('[data-tier]')
  await expect(gildongImpersonation).toHaveAttribute('data-tier', 'high')
  await expect(gildongImpersonation).toHaveAttribute(
    'title',
    '판정 당시 기준값 0.20',
  )

  await page
    .getByRole('button', { name: 'Phantom #301956 문제없음 확인' })
    .click()
  await expect(page.getByText('문제없음으로 확인했어요')).toBeVisible()
  await expect(
    reviewTable(page).getByRole('link', { name: 'Phantom #301956' }),
  ).toHaveCount(0)
  await expect(page.getByText('9건', { exact: true })).toBeVisible()

  await page.getByRole('radio', { name: '확인됨' }).click()
  await expect(page).toHaveURL(/\/nickname-reviews\?status=REVIEWED$/)
  const shadowRow = reviewTable(page)
    .getByRole('row')
    .filter({ hasText: 'Phantom #301956' })
  await expect(shadowRow).toContainText(/admin-example · .+ · 확인/)

  const arisRow = reviewTable(page)
    .getByRole('row')
    .filter({ hasText: '아리스 #184233' })
  await expect(arisRow).toContainText('판정 당시: 아리스01098765432')
  await arisRow.getByRole('link', { name: '아리스 #184233' }).click()
  await expect(
    page.getByRole('heading', { level: 1, name: '아리스 #184233' }),
  ).toBeVisible()

  await page.goBack()
  await expect(page).toHaveURL(/\/nickname-reviews\?status=REVIEWED$/)
  await expect(page.getByRole('radio', { name: '확인됨' })).toBeChecked()
  await expect(shadowRow).toBeVisible()
})
