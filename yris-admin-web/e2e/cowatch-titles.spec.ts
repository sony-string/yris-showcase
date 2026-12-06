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
  // 목 상태는 MSW 워커 메모리에 있어 전체 리로드(goto)가 지운다 — 뒤로는 클라이언트 라우팅만 쓴다.
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

/**
 * 같이보기 작품 처음부터 공개까지 (SPEC-FDH-230-web §4 케이스 120).
 *
 * 사이드바 → 작품 추가 → 저장 → 끼우기 → 연결 저장 → 공개의 **한 줄기**를 본다. 조각마다 통합
 * 테스트가 초록이어도 이것을 다시 보는 이유는 쓰기 응답이 캐시를 고치고 목록을 무효화하는 고리가
 * 화면 여럿에 걸쳐 있기 때문이다. 넷플릭스는 dev 서버가 꽂은 가짜 어드민 확장
 * (`src/mocks/netflix-extension.ts`)이 목 픽스처로 읽는다.
 */
test('사이드바에서 작품을 추가해 넷플릭스를 끼우고 우리 회차에 이어 공개하면 목록에 정상·공개 중이다', async ({
  page,
}) => {
  await login(page)

  const sidebar = page.getByRole('navigation', { name: '어드민 전역 메뉴' })
  await sidebar.getByRole('link', { name: '같이보기 작품' }).click()
  await expect(
    page.getByRole('heading', { level: 1, name: '같이보기 작품' }),
  ).toBeVisible()

  await page.getByRole('link', { name: '작품 추가' }).click()
  await page.getByLabel('TMDB 검색').fill('귀환자')
  await page.getByLabel('TMDB 검색').press('Enter')
  await page
    .getByRole('button', { name: '귀환자의 마법은 특별해야 합니다 선택' })
    .click()
  await expect(
    page.getByRole('table', { name: '저장 전 회차 표' }),
  ).toBeVisible()
  await page.getByRole('button', { name: '저장하고 ②단계로' }).click()

  // ②: 짝이 하나라 확장 확인이 끝나면 확장이 모아 미리 보인다.
  await expect(page).toHaveURL(/step=2/)
  // 작품 추가 직후 TMDB 배경 첫 장으로 두 칸 기본 포스터가 올라간다(SD-34) — 실제 캔버스로 자른다.
  await expect(
    page.getByRole('img', { name: '지금 목록 포스터' }),
  ).toHaveAttribute('src', /cowatch-cover\/\d+\/cover\./)
  await expect(
    page.getByRole('img', { name: '지금 메인 배너' }),
  ).toHaveAttribute('src', /cowatch-cover\/\d+\/banner\./)
  const preview = page.getByRole('region', { name: '미리 모은 결과' })
  await expect(preview.getByText('넷플릭스 12화 → 빈 회차 12개')).toBeVisible()
  await page.getByRole('button', { name: '빈 회차에 끼우기' }).click()
  await expect(page.getByText('자동 12')).toBeVisible()

  await page.getByRole('link', { name: '③단계로' }).click()
  await page.getByLabel('우리 작품 검색').fill('하이큐')
  await page.getByRole('button', { name: '하이큐!! 선택' }).click()
  await expect(page.getByText('자동 매칭 12')).toBeVisible()
  await page.getByRole('button', { name: '연결 저장' }).click()
  // 지금 보는 단계는 번호 원이라 ✓ 대신 칸의 접근 이름으로 완료를 본다(시안 스테퍼).
  await expect(
    page.getByRole('link', { name: /③ 우리 회차 연결/ }),
  ).toHaveAccessibleName(/③ 우리 회차 연결 · 완료/)

  await page.getByRole('link', { name: '다음 단계' }).click()
  await page
    .getByRole('checkbox', { name: '같이보기 지원 작품으로 공개한다' })
    .click()
  await page.getByRole('dialog').getByRole('button', { name: '확인' }).click()
  await expect(
    page.getByText('공개했다. 모든 회차를 고를 수 있다'),
  ).toBeVisible()

  await page.getByRole('link', { name: '목록으로' }).click()
  const row = page.getByRole('row', { name: /귀환자의 마법은 특별해야 합니다/ })
  await expect(row.getByText('정상')).toBeVisible()
  await expect(row.getByText('공개 중')).toBeVisible()
})
