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
 * 자막 매핑 탭 핵심 여정 스모크 (SPEC-FDH-142-web 케이스 14).
 *
 * dev 서버 + MSW 목을 대상으로 돈다 — 진입해서 자막 없는 회차에 주소를 매달고, 무효화
 * 재조회가 수기 행을 그리는 한 줄기만 본다. 분기·엣지는 단위 테스트 몫이다.
 */
test('자막 매핑 탭에서 없음 회차에 주소를 매달면 수기 행으로 갱신된다', async ({
  page,
}) => {
  await login(page)
  await page.waitForURL(/\/anime$/)
  await page.getByRole('link', { name: '스파이 패밀리' }).click()
  await page.waitForURL(/\/anime\/23\/overviews$/)
  await page.getByRole('link', { name: '자막 매핑' }).click()
  await page.waitForURL(/\/anime\/23\/subtitles$/)

  // ① 표가 서고 머리 요약이 미매핑 잔량을 말한다.
  await expect(page.getByText(/소스 subs · 미매핑/)).toBeVisible()

  // ② 자막 없는 2화에 https 주소를 매단다 — 즉시 쓰기라 재조회가 곧 반영 확인이다.
  const fileUrl = 'https://subs.example/entry/1001/files/one-piece-02.ja.srt'
  // 「12화 주소」에도 부분 일치하므로 정확 일치로 지목한다.
  await page.getByLabel('2화 주소', { exact: true }).fill(fileUrl)
  await page.getByRole('button', { name: '2화 매핑', exact: true }).click()

  // ③ 그 행이 수기 매핑으로 갱신되고, 매단 주소가 육안 확인 링크로 선다(US-1.7).
  const mappedLink = page.getByRole('link', { name: 'one-piece-02.ja.srt' })
  await expect(mappedLink).toBeVisible()
  await expect(mappedLink).toHaveAttribute('href', fileUrl)
})
