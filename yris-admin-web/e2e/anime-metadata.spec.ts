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
 * 작품 회차 메타 탭 핵심 여정 스모크 (SPEC-FDH-139-web 케이스 26).
 *
 * dev 서버 + MSW 목을 대상으로 돈다 — 진입해서 회차 제목을 교정하고, 소스 매핑을 확정한 뒤
 * 수집분을 반영하는 한 줄기만 본다. 분기·엣지는 통합 테스트 몫이다.
 */
test('회차 메타 탭에서 제목을 교정하고 소스 매핑을 확정한 뒤 수집분을 반영한다', async ({
  page,
}) => {
  await login(page)
  await page.waitForURL(/\/anime$/)
  await page.getByRole('link', { name: '스파이 패밀리' }).click()
  await page.waitForURL(/\/anime\/23\/overviews$/)
  await page.getByRole('link', { name: '작품 회차 메타' }).click()
  await page.waitForURL(/\/anime\/23\/episodes$/)

  // ① 잔량 바가 손댈 것을 먼저 말한다.
  await expect(page.getByText(/손댈 것 —/)).toBeVisible()

  // ② 회차 제목 교정 — 10화 KO를 고쳐 저장하면 그 행이 반영됨으로 바뀐다.
  const episodes = page.getByRole('region', { name: '회차 제목' })
  await episodes.getByRole('button', { name: '10화 교정' }).click()
  await episodes.getByLabel('10화 KO 제목').fill('열 번째 밤 (교정)')
  await episodes.getByRole('button', { name: '10화 저장' }).click()
  // 반영이 끝난 행은 「처리 대상만」 기본 상태에서 접힘으로 내려간다.
  await expect(episodes.getByRole('button', { name: '10화 교정' })).toBeHidden()

  // ③ 소스 매핑 확정 — 즉시 반영이 아니라 명령 적재다.
  const mappings = page.getByRole('region', { name: '회차 제목 소스 매핑' })
  await mappings
    .getByLabel('tmdb:1:13 회차 선택')
    .selectOption({ label: '13화' })
  await mappings.getByRole('button', { name: 'tmdb:1:13 확정' }).click()
  await expect(
    mappings.getByText('확정을 적재했습니다 — 다음 증분 잡이 소화합니다'),
  ).toBeVisible()

  // ④ 수집분 반영 — 확인 단계를 지나 행별 결과를 받는다.
  await episodes.getByRole('button', { name: /수집분 운영 DB 반영/ }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog).toContainText('새로 채울')
  await dialog.getByRole('button', { name: /건 반영$/ }).click()
  await expect(episodes.getByText(/건을 반영/)).toBeVisible()
})
