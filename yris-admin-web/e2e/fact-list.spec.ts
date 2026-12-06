import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 원천 사실 목록 핵심 여정 스모크 (SPEC 케이스 50).
 *
 * dev 서버 + MSW 목을 대상으로 돈다 — 블록 뷰에서 그 블록의 사실 목록으로 가서 위험 필터를 걸고,
 * 대상을 펼쳐 쓰인 뷰 링크로 블록 뷰에 돌아오는 한 줄기만 본다. 분기·엣지는 통합 테스트 몫이다.
 */

/**
 * 세션 가드를 지나 블록 뷰 탭에 들어간다. 목 세션은 MSW 워커 메모리에 있어 전체 리로드(goto)가
 * 세션을 지우므로, 로그인 뒤에는 클라이언트 라우팅으로만 이동한다.
 */
async function openBlockViews(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))

  await page.getByRole('link', { name: '주술회전' }).click()
  await page.waitForURL(/\/anime\/12\/overviews$/)
  await page.getByRole('link', { name: '블록 뷰' }).click()
  await page.waitForURL(/\/anime\/12\/blocks\/views$/)
}

test('블록 뷰에서 그 블록의 사실 목록으로 가 위험 필터로 대상을 펼치고 쓰인 뷰 링크로 돌아온다', async ({
  page,
}) => {
  await openBlockViews(page)
  await page.getByRole('button', { name: '세계관 메모' }).click()
  await expect(page.getByText('12:12:ko:world-memo')).toBeVisible()

  await page
    .getByRole('region', { name: '블록 프리뷰' })
    .getByRole('link', { name: '이 블록의 사실 목록' })
    .click()
  await page.waitForURL(/\/anime\/12\/facts\?block=world-memo$/)
  // 사실 목록은 작품 워크스페이스의 제 탭이다.
  await expect(
    page.getByRole('link', { name: '사실 목록', exact: true }),
  ).toHaveAttribute('aria-current', 'page')

  await page.getByRole('combobox', { name: '위험' }).selectOption('flagged')
  await expect(page.getByRole('region', { name: / 대상$/ })).toHaveCount(1)

  // 회차 칸은 Enter로 확정된다.
  await page.getByRole('spinbutton', { name: /회차/ }).fill('4')
  await page.getByRole('spinbutton', { name: /회차/ }).press('Enter')
  await page.waitForURL(/episode=4/)

  const subject = page.getByRole('region', { name: 'The three walls 대상' })
  await subject
    .getByRole('button', { name: 'The three walls 사실 1건 펼치기' })
    .click()
  const card = subject.getByRole('article', {
    name: '4화 · 세계관 메모 · The three walls 사실',
  })
  await expect(
    card.getByRole('group', { name: '위험 표시' }).getByText('환각 의심'),
  ).toBeVisible()

  await card
    .getByRole('button', { name: '4화 The three walls 쓰인 뷰 보기' })
    .click()
  await card.getByRole('link', { name: '12화 KO 세계관 메모 뷰 열기' }).click()

  await page.waitForURL(/\/anime\/12\/blocks\/views\?/)
  await expect(page.getByText('12:12:ko:world-memo')).toBeVisible()
  await expect(
    page.getByRole('button', { name: '세계관 메모' }),
  ).toHaveAttribute('aria-current', 'true')
})
