import { expect, test } from '@playwright/test'
import type { Locator } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — 번들러를 안 거치므로 JSON import에
// import attribute가 필요하다(Vitest 쪽은 Vite가 처리해서 없어도 된다).
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 공통 셸 E2E — SPEC-FDH-26-shell §4의 `[E2E]` 계층 케이스 7b·17.
 *
 * jsdom은 레이아웃을 계산하지 않아 치수·시프트·뷰포트 분기를 관측할 수 없다. 나머지 케이스는
 * 전부 통합 계층(`src/**\/*.test.tsx`)이 진다.
 *
 * 케이스 3b(앵커 스크롤 도달)는 **이 PR에 없다** — 타깃 `#anime-guide`를 DOM에 다는 것이
 * FDH-99 소유(SPEC-FDH-99 §7 태스크 11)라, 그 슬라이스 PR에서 시나리오와 타깃을 함께 넣는다
 * (사용자 결정 2026-07-25).
 *
 * 뷰포트 분기의 관측 규칙은 Figma 실측에서 왔다(`Yris` 파일 · 페이지 `💻 FDH-26 Main`):
 * Header 인스턴스가 375·768에서 68px, 1440에서 82px이고, 네비 3슬롯은 375에서만 햄버거 뒤로
 * 접히며, 검색은 375·768에서 아이콘, 1440에서 입력 필드 모양이다.
 */

// 브라우저 기본 언어가 en-US라 한국어 문구 단언이 흔들린다 — 표시 언어를 먼저 못박는다.
test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

/**
 * 케이스 7b 개정 — **폭·x 불변에서 「최대 폭 불변·헤더 높이 불변」으로**
 * (SPEC-FDH-128-fe §3.7 · 2b 택일).
 *
 * 표시 축이 아바타에서 닉네임으로 바뀌면서 슬롯 내용 폭이 이름 길이를 따라간다 — 고정 폭이면
 * 두 글자만 들어간다. 시프트를 막는 원래 목적은 최대 폭으로 지킨다: 아무리 긴 이름이 와도
 * 슬롯은 그 값을 넘지 않고 헤더 높이는 변하지 않는다.
 */
const ACCOUNT_SLOT_MAX_WIDTH = { desktop: 160, mobile: 88 }

/** 계정 트리거를 대신 채운다 — 실서버 로그인 없이 "긴 이름이 와도"를 만들 수 있는 유일한 방법이다. */
async function injectAccountTrigger(slot: Locator, label: string) {
  await slot.evaluate((element, text) => {
    const injected = document.createElement('button')
    injected.type = 'button'
    injected.textContent = text
    element.replaceChildren(injected)
  }, label)
}

test('계정 슬롯에 긴 닉네임이 주입돼도 최대 폭과 헤더 높이가 변하지 않는다', async ({
  page,
}) => {
  await page.goto('/')

  const header = page.getByRole('banner')
  const slot = page.getByTestId('account-slot')

  const headerBefore = await header.boundingBox()
  const slotBefore = await slot.boundingBox()

  expect(slotBefore?.height).toBeGreaterThan(0)

  await injectAccountTrigger(slot, '가'.repeat(20))

  const headerAfter = await header.boundingBox()
  const slotAfter = await slot.boundingBox()

  expect(headerAfter?.height).toBe(headerBefore?.height)
  expect(slotAfter?.height).toBe(slotBefore?.height)
  expect(slotAfter?.width).toBeLessThanOrEqual(ACCOUNT_SLOT_MAX_WIDTH.desktop)
})

test('모바일 폭에서 계정 슬롯의 최대 폭이 좁은 값으로 줄어든다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 375, height: 812 })
  await page.goto('/')

  const header = page.getByRole('banner')
  const slot = page.getByTestId('account-slot')
  const headerBefore = await header.boundingBox()

  await injectAccountTrigger(slot, '가'.repeat(20))

  const headerAfter = await header.boundingBox()
  expect(headerAfter?.height).toBe(headerBefore?.height)
  expect((await slot.boundingBox())?.width).toBeLessThanOrEqual(
    ACCOUNT_SLOT_MAX_WIDTH.mobile,
  )
})

test('뷰포트 폭 768 미만에서 네비 3슬롯이 햄버거 뒤로 접힌다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 375, height: 812 })
  await page.goto('/')

  // 모바일 base — 메뉴 버튼이 나오고 네비 링크는 접힌다(DOM에는 남는다).
  await expect(page.getByRole('button', { name: ko['nav.menu'] })).toBeVisible()
  await expect(
    page.getByRole('link', { name: ko['nav.animeGuide'] }),
  ).toBeHidden()
  // 검색은 아이콘 버튼만 — 입력창은 접힌다.
  await expect(
    page.getByRole('searchbox', { name: ko['nav.searchPlaceholder'] }),
  ).toBeHidden()
  await expect(
    page.getByRole('button', { name: ko['nav.searchSubmit'] }),
  ).toBeVisible()
})

test('뷰포트 폭 768 이상 1024 미만에서 네비 3슬롯이 펼쳐지고 검색은 아이콘이다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 768, height: 1024 })
  await page.goto('/')

  await expect(page.getByRole('button', { name: ko['nav.menu'] })).toBeHidden()
  await expect(page.getByRole('link', { name: ko['nav.main'] })).toBeVisible()
  await expect(
    page.getByRole('link', { name: ko['nav.animeGuide'] }),
  ).toBeVisible()
  await expect(
    page.getByRole('link', { name: ko['nav.cowatch'] }),
  ).toBeVisible()
  // md까지는 검색이 아직 아이콘 버튼이다.
  await expect(
    page.getByRole('searchbox', { name: ko['nav.searchPlaceholder'] }),
  ).toBeHidden()
})

test('뷰포트 폭 1024 이상에서 검색 입력창이 펼쳐진다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto('/')

  await expect(page.getByRole('button', { name: ko['nav.menu'] })).toBeHidden()
  await expect(
    page.getByRole('link', { name: ko['nav.animeGuide'] }),
  ).toBeVisible()
  // lg — 검색 입력창이 펼쳐지고 워드마크 태그라인이 함께 나온다.
  await expect(
    page.getByRole('searchbox', { name: ko['nav.searchPlaceholder'] }),
  ).toBeVisible()
  await expect(page.getByText(ko['brand.tagline'])).toBeVisible()
})
