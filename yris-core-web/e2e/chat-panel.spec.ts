import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — 번들러를 안 거치므로 JSON import에
// import attribute가 필요하다(Vitest 쪽은 Vite가 처리해서 없어도 된다).
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 가이드 챗봇 패널 E2E — SPEC-FDH-12-fe-panel §4의 `[e2e]` 케이스 30 · 48과 케이스 52의 높이.
 *
 * jsdom은 레이아웃을 계산하지 않아 배치(도킹 패널 · 하단 시트) · 끌어서 폭 조절 · 입력창 높이를
 * 관측할 수 없다. 나머지 케이스는 전부 통합 계층(`src/routes/anime.guide.chat*.test.tsx`)이 진다.
 * 스트림을 브라우저의 `fetch` 본문으로 읽는 것도 여기서만 실제로 확인된다.
 */

const GUIDE_PATH = '/anime/501/guide/1/12'
const PANEL_DEFAULT_WIDTH = 420
const PANEL_MAX_WIDTH = 720

// 브라우저 기본 언어가 en-US라 한국어 문구 단언이 흔들린다 — 표시 언어를 먼저 못박는다.
test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

function panel(page: Page) {
  return page.getByRole('complementary', { name: ko['chat.title'] })
}

function inputBar(page: Page) {
  return page.getByRole('form', { name: ko['chat.inputBar.label'] })
}

/**
 * 입력바를 빈 채로 보내 패널만 연다. 버튼을 누르지 않고 Enter로 보낸다 — dev 서버에서는 좁은 화면의
 * 오른쪽 아래에 개발 도구 버튼이 떠서 보내기 버튼을 가린다(배포본에는 없다).
 */
async function openFromInputBar(page: Page) {
  await inputBar(page).getByRole('textbox').press('Enter')
}

/** 가이드 본문의 폭 — 패널이 열리면 그만큼 줄어드는 쪽이다. */
/**
 * 가이드 화면 전체의 폭. 블록 영역만 재면 안 된다 — 패널이 열리면 왼쪽 목차 열이 본문 위로 접혀
 * 블록 영역은 그 열 폭만큼 도로 넓어진다.
 */
async function guideWidth(page: Page) {
  const box = await page.locator('[data-page="guide"]').boundingBox()
  return box?.width ?? 0
}

/**
 * 셸 본문 영역의 좌우 여백 합. 넓은 화면에서 패널이 닫혀 있으면 지금 많이 보는 가이드 자리만큼 넓고, 패널이
 * 열리면 순위가 빠져 원래대로 돌아간다(SPEC-FDH-401 §7) — 그 차이만큼 가이드가 도로 넓어진다.
 */
async function mainPaddingX(page: Page) {
  return page.locator('main').evaluate((element) => {
    const style = getComputedStyle(element)
    return parseFloat(style.paddingLeft) + parseFloat(style.paddingRight)
  })
}

async function panelBox(page: Page) {
  const box = await panel(page).boundingBox()
  if (box === null) throw new Error('패널이 화면에 없다')
  return box
}

/**
 * 비로그인으로 가이드에 들어가 입력바를 빈 채로 눌러 패널만 연다 — 배치를 보는 데는 이것으로 충분하다.
 * 닫힌 가이드 폭(`closed`)과, 패널이 열리며 순위 자리가 풀린 뒤 패널이 나눠 가질 폭(`beforePanel`)을 돌려준다.
 */
async function openPanelAnonymously(page: Page) {
  await page.goto(GUIDE_PATH)
  await expect(inputBar(page)).toBeVisible()
  const closed = await guideWidth(page)
  const closedPaddingX = await mainPaddingX(page)
  await openFromInputBar(page)
  await expect(panel(page)).toBeVisible()
  await expect(inputBar(page)).toBeHidden()
  const beforePanel = closed + closedPaddingX - (await mainPaddingX(page))
  return { closed, beforePanel }
}

/**
 * 목 서버에서 로그인 상태를 만드는 유일한 경로 — 실제 가입 여정이다(`profile.spec.ts`와 같은 이유).
 * 목 세션은 새로고침에 사라지므로 가이드로는 주소창 이동이 아니라 히스토리 이동으로 들어간다.
 */
async function openPanelSignedIn(page: Page) {
  await page.goto('/?auth=consent_required')
  await page.getByLabel(/^생년월일/).fill('2001-04-16')
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.terms'] })
    .check()
  await page.getByRole('button', { name: ko['auth.consent.submit'] }).click()
  await page.getByRole('button', { name: ko['funnel.intro.later'] }).click()
  await expect(page.getByRole('dialog')).toBeHidden()

  await page.evaluate((path) => {
    window.history.pushState({}, '', path)
  }, GUIDE_PATH)
  await expect(inputBar(page)).toBeVisible()
  await openFromInputBar(page)
  await expect(
    panel(page).getByRole('textbox', { name: ko['chat.input.label'] }),
  ).toBeEnabled()
}

test('케이스 30 — 1440px에서 패널은 가이드 오른쪽에 붙고 가이드 폭이 패널 폭만큼 줄어든다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  const { closed: closedGuideWidth, beforePanel } =
    await openPanelAnonymously(page)

  const box = await panelBox(page)
  expect(box.width).toBe(PANEL_DEFAULT_WIDTH)
  expect(box.x + box.width).toBe(1440)
  // 화면 아래 끝까지 닿고, 셸 헤더를 가리지 않는다.
  expect(box.y + box.height).toBe(900)
  const header = await page.getByRole('banner').boundingBox()
  expect(box.y).toBeGreaterThanOrEqual((header?.y ?? 0) + (header?.height ?? 0))
  expect(await guideWidth(page)).toBe(beforePanel - PANEL_DEFAULT_WIDTH)
  await expect(
    panel(page).getByRole('separator', { name: ko['chat.resize.label'] }),
  ).toBeVisible()

  // 닫으면 가이드 폭이 돌아오고 입력바가 다시 선다.
  await panel(page)
    .getByRole('button', { name: ko['chat.header.close'] })
    .click()
  await expect(panel(page)).toBeHidden()
  await expect(inputBar(page)).toBeVisible()
  expect(await guideWidth(page)).toBe(closedGuideWidth)
})

test('케이스 30 — 375px에서 패널은 아래에서 올라온 시트이고 가이드 폭은 그대로다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 375, height: 812 })
  const { closed: closedGuideWidth } = await openPanelAnonymously(page)

  const box = await panelBox(page)
  expect(box.x).toBe(0)
  expect(box.width).toBe(375)
  expect(box.y + box.height).toBe(812)
  // 화면을 다 덮지 않는다 — 위로 가이드가 보인다.
  expect(box.y).toBeGreaterThan(812 / 4)
  expect(await guideWidth(page)).toBe(closedGuideWidth)
  // 시트에는 폭 조절이 없다.
  await expect(
    panel(page).getByRole('separator', { name: ko['chat.resize.label'] }),
  ).toBeHidden()
  // 가로 스크롤이 생기지 않는다.
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(
    375,
  )
})

test('케이스 48 — 1440px에서 경계를 왼쪽으로 200px 끌면 폭이 620px이 되고, 더 끌면 720px에서 멈추며, 오른쪽으로 끌어도 420px 미만으로 줄지 않는다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  const { beforePanel } = await openPanelAnonymously(page)
  const handle = panel(page).getByRole('separator', {
    name: ko['chat.resize.label'],
  })
  const grip = await handle.boundingBox()
  if (grip === null) throw new Error('폭 조절 손잡이가 화면에 없다')
  const x = grip.x + grip.width / 2
  const y = grip.y + grip.height / 2

  await page.mouse.move(x, y)
  await page.mouse.down()
  await page.mouse.move(x - 200, y, { steps: 5 })

  expect((await panelBox(page)).width).toBe(620)
  expect(await guideWidth(page)).toBe(beforePanel - 620)
  await expect(handle).toHaveAttribute('aria-valuenow', '620')

  await page.mouse.move(x - 800, y, { steps: 5 })

  expect((await panelBox(page)).width).toBe(PANEL_MAX_WIDTH)
  expect(await guideWidth(page)).toBe(beforePanel - PANEL_MAX_WIDTH)

  await page.mouse.move(x + 300, y, { steps: 5 })

  expect((await panelBox(page)).width).toBe(PANEL_DEFAULT_WIDTH)
  expect(await guideWidth(page)).toBe(beforePanel - PANEL_DEFAULT_WIDTH)

  await page.mouse.up()
  // 놓은 뒤에는 가이드 본문의 글자 선택 막기가 풀린다.
  await expect
    .poll(() => page.evaluate(() => document.body.style.userSelect))
    .toBe('')
})

test('케이스 52 — 입력창은 Shift+Enter로 7줄까지 늘고 그 뒤는 입력창 안에서 스크롤한다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await openPanelSignedIn(page)
  const field = panel(page).getByRole('textbox', {
    name: ko['chat.input.label'],
  })
  const measure = () =>
    field.evaluate((element) => ({
      height: element.clientHeight,
      content: element.scrollHeight,
    }))
  const oneLine = (await measure()).height

  await field.click()
  const heights: number[] = [oneLine]
  for (let line = 2; line <= 9; line += 1) {
    await page.keyboard.press('Shift+Enter')
    await page.keyboard.type(`${line}줄`)
    heights.push((await measure()).height)
  }

  // 줄 높이 20px — 7줄까지는 한 줄에 20px씩 늘고, 8 · 9줄에서는 그대로다.
  expect(heights.slice(0, 7)).toStrictEqual(
    Array.from({ length: 7 }, (_, index) => oneLine + index * 20),
  )
  expect(heights[7]).toBe(heights[6])
  expect(heights[8]).toBe(heights[6])
  const overflowing = await measure()
  expect(overflowing.content).toBeGreaterThan(overflowing.height)
  // 줄바꿈은 전송이 아니다 — 질문 말풍선이 생기지 않았다.
  await expect(field).toHaveValue(/9줄$/)
})

test('로그인해 질문을 보내면 답이 흘러와 끝나고 근거 칩이 선다', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await openPanelSignedIn(page)
  const field = panel(page).getByRole('textbox', {
    name: ko['chat.input.label'],
  })

  await field.fill('힘멜이 검을 못 뽑은 게 왜 중요해?')
  await field.press('Enter')

  // 진행 중에는 보내기가 잠기고, 끝나면 안내 줄이 참조 수로 바뀌며 근거 칩이 선다.
  await expect(
    panel(page).getByText('힘멜이 검을 못 뽑은 게 왜 중요해?'),
  ).toBeVisible()
  await expect(
    panel(page).getByText('시즌 1 · 12화 이하 조각 3개 참조'),
  ).toBeVisible()
  await expect(
    panel(page).getByRole('button', { name: '회차별 요약 · 12화' }),
  ).toBeEnabled()
  await expect(panel(page).getByRole('meter')).toHaveAttribute(
    'aria-valuenow',
    '94',
  )
  await expect(field).toHaveValue('')
  await expect(field).toBeEnabled()
})
