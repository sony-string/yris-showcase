import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 세션 가드를 지나는 로그인 선행 — 전 라우트가 인증 뒤에 있어 여정이 여기서 시작한다.
 * 계정은 목 인증 대역(handlers.ts)의 것과 같아야 한다.
 */
async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  // 목 세션은 MSW 워커 메모리에 있어 전체 리로드(goto)가 세션을 지운다 —
  // 로그인 뒤에는 클라이언트 라우팅으로만 이동한다.
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

/**
 * 문의 처리 여정 스모크 (SPEC 케이스 41).
 *
 * 사이드바에서 들어가 좁히고, 한 건을 잡아 끝내고, 목록에서 그 결과를 확인하는 **한 줄기**를
 * 본다 — 통합 테스트가 조각마다 초록인데도 이것을 다시 보는 이유는 사이드바·목록·상세·목록
 * 무효화가 각각 자기 쪽 끝만 검증하기 때문이다.
 */
test('사이드바에서 문의로 들어가 좁히고, 한 건을 처리중으로 잡아 완료로 끝낸다', async ({
  page,
}) => {
  await login(page)
  await page.waitForURL(/\/anime$/)

  const sidebar = page.getByRole('navigation', { name: '어드민 전역 메뉴' })
  await sidebar.getByRole('link', { name: /^문의/ }).click()
  await expect(
    page.getByRole('heading', { level: 1, name: '문의' }),
  ).toBeVisible()
  await expect(page.getByRole('table', { name: '문의 목록' })).toBeVisible()

  await page.getByLabel('카테고리').selectOption('guide-error-report')
  await expect(page).toHaveURL(/category=guide-error-report/)

  await page
    .getByRole('link', { name: '5화 이후 사건이 타임라인에 보여요' })
    .click()
  await expect(
    page.getByRole('heading', {
      level: 1,
      name: '5화 이후 사건이 타임라인에 보여요',
    }),
  ).toBeVisible()
  // 신고 맥락은 신고 문의에만 있는 카드다 — 여정이 맞는 문의에 도달했는지의 표시이기도 하다.
  await expect(page.getByRole('region', { name: '신고 맥락' })).toBeVisible()

  const panel = page.getByRole('region', { name: '처리' })
  await panel.getByRole('button', { name: '처리중으로 전환' }).click()
  await expect(panel.getByText('admin-example (나)')).toBeVisible()

  await page.getByLabel('종결 메모 (선택)').fill('메일로 회신함')
  await panel.getByRole('button', { name: '완료로 종결' }).click()
  await expect(
    panel.getByText('종결됨 — 상태를 더 바꿀 수 없습니다.'),
  ).toBeVisible()

  await sidebar.getByRole('link', { name: /^문의/ }).click()
  const row = page.getByRole('row', {
    name: /5화 이후 사건이 타임라인에 보여요/,
  })
  await expect(row.getByText('완료')).toBeVisible()
})
