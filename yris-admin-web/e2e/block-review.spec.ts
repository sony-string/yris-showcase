import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 검수 작업대 핵심 여정 스모크 (SPEC 케이스 37).
 *
 * dev 서버 + MSW 목을 대상으로 돈다 — 진입해서 블록을 고르고, 판단 재료를 확인한 뒤 승인하고,
 * 판 이력에서 과거 판으로 프리뷰를 갈아 끼워 보는 한 줄기만 본다. 분기·엣지는 통합 테스트 몫이다.
 */

/**
 * 세션 가드를 지나 검수 작업대에 들어간다 — 전 라우트가 인증 뒤에 있어 여정이 로그인에서
 * 시작한다. 목 세션은 MSW 워커 메모리에 있어 전체 리로드(goto)가 세션을 지우므로, 로그인
 * 뒤에는 클라이언트 라우팅으로만 이동한다.
 */
async function openReviewWorkbench(page: Page) {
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

test('작업대에 들어가 블록을 고르고 판단을 확인해 승인한 뒤 판 이력을 연다', async ({
  page,
}) => {
  await openReviewWorkbench(page)

  // 축을 생략한 진입은 최대 경계·ko·첫 블록으로 착지한다.
  await expect(page.getByText('12:12:ko:episode-summary')).toBeVisible()
  await expect(
    page.getByRole('button', { name: '회차별 요약 — 신호 2건' }),
  ).toHaveAttribute('aria-current', 'true')

  const verdict = page.getByRole('region', { name: '검수 판단' })
  await expect(verdict.getByText('번역·요약 품질 지적')).toBeVisible()
  await expect(page.getByRole('button', { name: '승인 (A)' })).toBeDisabled()

  await page.getByRole('checkbox', { name: '위 2건을 확인했습니다' }).check()
  await page.getByRole('button', { name: '승인 (A)' }).click()

  const header = page.getByRole('region', { name: '뷰 식별' })
  await expect(header.getByText('approved')).toBeVisible()
  await expect(header.getByText('12:12:ko:episode-summary')).toBeVisible()

  const history = page.getByRole('region', { name: '판 이력' })
  const preview = page.getByRole('region', { name: '블록 프리뷰' })
  await history.getByRole('button', { name: 'v5 판 보기' }).click()

  // 판 이력 카드가 아니라 메인 프리뷰가 그 판의 본문으로 다시 선다.
  await expect(preview.getByText('v5 판의 서술.')).toBeVisible()
  await expect(preview.getByText(/과거 판 열람 중/)).toBeVisible()

  await preview.getByRole('button', { name: '대표 판 보기' }).click()

  await expect(preview.getByText('기록소 개방')).toBeVisible()
})
