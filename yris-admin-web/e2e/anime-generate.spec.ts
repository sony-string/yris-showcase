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
 * 로그인 착지(대시보드)에서 전역 메뉴를 눌러 잡 실행 화면으로 들어간다 —
 * 주소를 직접 goto 하면 리로드로 목 세션이 사라져 세션 가드에 막힌다.
 */
async function openGeneratePage(page: Page) {
  await login(page)
  await page.waitForURL(/\/anime$/)
  await page.getByRole('link', { name: /작품 가이드 생성/ }).click()
  await expect(
    page.getByRole('heading', { level: 1, name: '작품 가이드 생성' }),
  ).toBeVisible()
}

/**
 * 잡 발주 핵심 여정 스모크 (SPEC 케이스 34).
 *
 * dev 서버 + MSW 목을 대상으로 돈다 — 들어가서 작품을 고르고, 회차를 직접 지정해 발주하고,
 * 개요 탭에 도착하는 한 줄기만 본다. 분기·엣지는 통합 테스트 몫이다.
 */
test('작품 가이드 생성에서 작품을 골라 회차를 직접 지정해 발주하면 개요 탭으로 이동한다', async ({
  page,
}) => {
  await openGeneratePage(page)

  await page.getByRole('button', { name: /체인소 맨/ }).click()
  await expect(page).toHaveURL(/animeId=41/)
  await expect(
    page.getByRole('region', { name: '실행 작품 카드' }),
  ).toContainText('진행 5화')

  await page.getByRole('radio', { name: '직접 지정' }).click()
  await expect(page.getByRole('textbox', { name: '시작 회차' })).toHaveValue(
    '6',
  )
  await expect(
    page.getByRole('group', { name: '발주 파라미터 미리보기' }),
  ).toContainText('--job-type incremental --episode-range 6-15')

  await page.getByRole('button', { name: '발주 실행' }).click()

  await expect(page).toHaveURL(/\/anime\/41\/overviews$/)
  // 워크스페이스의 h1은 개요 탭 히어로가 그리는 작품 표시명이다(FDH-160).
  await expect(
    page.getByRole('heading', { level: 1, name: '체인소 맨' }),
  ).toBeVisible()
})

/**
 * 상자 전체를 누르는 동작은 실제 히트 테스트가 있어야 확인된다 — 라벨을 상자만큼 늘린
 * 덮개라서, 레이아웃이 없는 jsdom에서는 설명 줄을 눌러도 덮개에 닿지 않는다.
 */
test('잡 유형은 라디오 동그라미가 아니라 상자 어디를 눌러도 바뀐다', async ({
  page,
}) => {
  await openGeneratePage(page)
  await page.getByRole('button', { name: /체인소 맨/ }).click()
  await expect(page).toHaveURL(/animeId=41/)
  await expect(page.getByRole('radio', { name: /Incremental/ })).toBeChecked()

  // 설명 줄은 라벨 글자 바깥이다. 덮개가 이 자리를 덮고 있어 클릭이 라벨에 가로채이므로,
  // 가로채임 자체가 검증 대상이고 좌표 클릭으로 실제 반응을 본다.
  await page
    .getByText('작품을 처음부터 만들거나 중단된 생성을 재개합니다')
    .click({ force: true })

  await expect(page.getByRole('radio', { name: /Onboarding/ })).toBeChecked()
  await expect(
    page.getByRole('radio', { name: /Incremental/ }),
  ).not.toBeChecked()
})

/**
 * 자막 보충이 켜진 작품의 줄거리 원천 상자 (SPEC-FDH-135-plot-basis-ui §7 체크포인트).
 *
 * 목 12번(주술회전)은 진행 24화 · 120화 중 94화까지 원천이 정해진 작품이다 — 직접 지정 프리필 25~34화는
 * 25화만 위키가 얇아 자막이고 나머지는 위키다.
 */
test('자막 보충이 켜진 작품은 직접 지정 범위의 줄거리 원천을 회차 범위 아래에 보인다', async ({
  page,
}) => {
  await openGeneratePage(page)

  await page.getByRole('button', { name: /주술회전/ }).click()
  await expect(page).toHaveURL(/animeId=12/)
  await expect(
    page.getByRole('region', { name: '실행 작품 카드' }),
  ).toContainText('위키 + 자막 보충')

  await page.getByRole('radio', { name: '직접 지정' }).click()

  const box = page.getByRole('region', { name: '이번 범위의 줄거리 원천' })
  await expect(box).toContainText('위키 9')
  await expect(box).toContainText('자막 1')
  await expect(box.getByRole('listitem')).toHaveCount(10)
  await expect(box.getByLabel('25화 자막')).toBeVisible()
})
