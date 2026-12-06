import { expect, test } from '@playwright/test'
import type { Locator } from '@playwright/test'
import { ANIME_GUIDE_ANCHOR_ID } from '../src/lib/anchors'

/**
 * 메인 큐레이션 E2E — 브라우저에서만 관측 가능한 두 가지: 섹션 헤더 높이, 앵커 타깃 부착.
 *
 * jsdom은 레이아웃을 계산하지 않아 높이·스크롤을 볼 수 없다 — 나머지 케이스는 전부 통합
 * 계층(`src/routes/index.test.tsx`)이 진다.
 *
 * **스켈레톤 높이 예약(CLS) 케이스는 이 파일에 없다** — 섹션별 스켈레톤은 "도입 여부 자체가
 * 디자인 선행 미결"이라, 도입이 확정되기 전에는 검증 대상이 존재하지 않는다. 미결이 닫히면
 * 이 파일에 추가한다.
 */

// 브라우저 기본 언어가 en-US라 한국어 문구 단언이 흔들린다 — 표시 언어를 먼저 못박는다.
test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

/**
 * 섹션 헤더 높이 = 섹션 상단부터 카드 캐러셀 상단까지.
 *
 * 헤더 전용 훅(test id 등)을 심지 않고도 측정되도록 두 박스의 차로 잰다 — 마크업이 바뀌어도
 * "제목·부제가 차지한 세로 공간"이라는 의미가 유지된다.
 */
async function headerHeightOf(section: Locator) {
  const sectionBox = await section.boundingBox()
  // 섹션 안의 region은 카드 캐러셀 하나다.
  const carouselBox = await section.getByRole('region').boundingBox()
  if (!sectionBox || !carouselBox) {
    throw new Error('섹션 또는 카드 캐러셀의 박스를 측정하지 못했다')
  }
  return carouselBox.y - sectionBox.y
}

// 통합 계층은 "부제 노드가 DOM에 없다"까지만 볼 수 있다. 실제 회귀는 노드를 지웠는데도
// 컨테이너의 gap·min-height가 남아 높이가 그대로인 경우인데, 그건 레이아웃을 계산해야 보인다
// (Figma 실측 head-copy h60 → h36 · 섹션 총높이 −24).
// 절대 픽셀을 박지 않고 두 섹션의 상대 비교로 두는 이유: 폰트·브레이크포인트가 바뀌면 절대값은
// 매번 깨지지만 "부제가 없으면 더 낮다"는 관계는 유지돼야 한다.
test('부제가 없는 섹션 헤더는 부제가 있는 섹션보다 낮고 빈 자리를 예약하지 않는다', async ({
  page,
}) => {
  await page.goto('/')

  // 기본 목에는 부제가 있는 섹션과 없는 섹션이 함께 들어 있다(src/mocks/handlers.ts).
  // 이름은 정확히 맞춘다 — 섹션 안 캐러셀의 이름이 「<섹션 제목> 작품 목록」이라 부분 일치에 함께 걸린다.
  const withSubtitle = page.getByRole('region', {
    name: '지금 뜨는 작품',
    exact: true,
  })
  const withoutSubtitle = page.getByRole('region', {
    name: '입문자 추천',
    exact: true,
  })

  await expect(withSubtitle).toBeVisible()
  await expect(withoutSubtitle).toBeVisible()

  const withHeight = await headerHeightOf(withSubtitle)
  const withoutHeight = await headerHeightOf(withoutSubtitle)

  // "부제가 없으면 부제 노드를 렌더하지 않는다(빈 자리를 예약하지 않는다)." 빈 노드를 남기면
  // head-copy의 gap이 그대로 남아 두 높이가 같아진다.
  expect(withoutHeight).toBeLessThan(withHeight)
})

// 셸이 만든 앵커 상수를 큐레이션 영역이 타깃 id로 단다 — 둘이 어긋나면 여기서 드러난다.
// 도달(화면에 들어오는지)은 단언하지 않는다. 메인 본문이 로그인 확인 뒤에 그려져 브라우저의 해시
// 스크롤이 먼저 지나가므로, 앵커로 들어와도 그 자리로 스크롤된다는 보장이 없다.
test('큐레이션 영역이 애니 가이드 앵커 id를 단다', async ({ page }) => {
  await page.goto(`/#${ANIME_GUIDE_ANCHOR_ID}`)

  await expect(page.locator(`#${ANIME_GUIDE_ANCHOR_ID}`)).toBeAttached()
})
