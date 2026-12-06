import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 가이드 「공유하기」 알림 자리 E2E — 링크를 복사했다는 알림이 화면 아래 챗봇 입력바(와 그 위 말풍선)를
 * 덮지 않는다.
 *
 * jsdom에는 레이아웃이 없어 알림과 입력바가 겹치는지 볼 수 없다. 공유·복사 동작 자체는
 * `routes/guide-share.test.tsx`가 진다.
 */

const GUIDE_PATH = '/anime/501/guide/1/3'
/** 첫 강조가 뜨는 회차 — `chat-nudge.spec.ts`와 같은 곳이다. */
const NUDGE_GUIDE_PATH = '/anime/501/guide/1/12'
/** 입력바가 없을 때 알림이 화면 아래에서 떨어진 거리(`bottom-4`). */
const SNACKBAR_BOTTOM_GAP = 16

test.beforeEach(async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

function inputBar(page: Page) {
  return page.locator('[data-chat-input-bar]')
}

/** 알림 막대 — 문구를 품은 상자다. */
function copiedSnackbar(page: Page) {
  return page.getByText(ko['guide.share.copied']).locator('..')
}

async function boxOf(locator: Locator) {
  const box = await locator.boundingBox()
  if (box === null) throw new Error('상자를 재지 못했다')
  return box
}

async function openGuide(page: Page, path = GUIDE_PATH) {
  await page.goto(path)
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  // 비로그인 안내 배너가 보이면 세션이 비회원으로 확정된 뒤다.
  await expect(page.getByText(ko['guide.banner.title'])).toBeVisible()
}

async function expectSnackbarAboveInputBar(page: Page) {
  await expect(copiedSnackbar(page)).toBeVisible()
  await expect(inputBar(page)).not.toHaveAttribute('inert')
  const snackbar = await boxOf(copiedSnackbar(page))
  const bar = await boxOf(inputBar(page))
  expect(snackbar.y + snackbar.height).toBeLessThan(bar.y)
}

test.describe('PC', () => {
  test.use({ viewport: { width: 1280, height: 800 } })

  test('링크를 복사했다는 알림은 챗봇 입력바 위에 떠서 입력바를 덮지 않는다', async ({
    page,
  }) => {
    await openGuide(page)

    await page.getByRole('button', { name: ko['guide.share.open'] }).click()

    await expectSnackbarAboveInputBar(page)
  })

  test('푸터가 보여 입력바가 숨으면 알림은 원래 자리(화면 아래 16px)로 내려온다', async ({
    page,
  }) => {
    await openGuide(page)
    await page.getByRole('button', { name: ko['guide.share.open'] }).click()
    await expect(copiedSnackbar(page)).toBeVisible()

    await page.evaluate(() =>
      window.scrollTo(0, document.documentElement.scrollHeight),
    )

    await expect(inputBar(page)).toHaveAttribute('inert')
    await expect
      .poll(async () => {
        const box = await boxOf(copiedSnackbar(page))
        const height = page.viewportSize()?.height ?? 0
        return Math.round(height - (box.y + box.height))
      })
      .toBe(SNACKBAR_BOTTOM_GAP)
  })

  test('입력바 위에 첫 강조 말풍선이 떠 있으면 알림은 말풍선 위에 뜬다', async ({
    page,
  }) => {
    await openGuide(page, NUDGE_GUIDE_PATH)
    const reach = await page.evaluate(() => {
      const graph = document.querySelector('section#character-graph')
      if (graph === null) throw new Error('인물 관계도가 없다')
      return (
        graph.getBoundingClientRect().top +
        window.scrollY -
        window.innerHeight / 2
      )
    })
    await page.mouse.move(640, 300)
    await page.mouse.wheel(0, Math.round(reach + 50))
    const nudge = page.locator('[data-chat-nudge]:not([inert])')
    await expect(nudge).toBeVisible()

    // 버튼은 위로 지나갔다 — 스크롤을 되돌려 말풍선을 접지 않게 스크립트로 누른다.
    await page
      .getByRole('button', { name: ko['guide.share.open'] })
      .evaluate((button: HTMLElement) => button.click())

    await expect(copiedSnackbar(page)).toBeVisible()
    await expect(nudge).toBeVisible()
    const snackbar = await boxOf(copiedSnackbar(page))
    const bubble = await boxOf(nudge)
    expect(snackbar.y + snackbar.height).toBeLessThan(bubble.y)
  })

  test('챗봇 패널이 열려 있으면 알림은 패널을 덮지 않고 그 왼쪽에 뜬다', async ({
    page,
  }) => {
    // 가장 좁은 넓은 화면(`lg`) — 기본 패널 폭이 화면의 절반 가까이를 가져가 가운데 알림과 겹치기 쉽다.
    await page.setViewportSize({ width: 1024, height: 800 })
    await openGuide(page)
    // 빈 채로 보내면 패널만 열린다(`chat-panel.spec.ts`와 같은 진입).
    await page
      .getByRole('form', { name: ko['chat.inputBar.label'] })
      .getByRole('textbox')
      .press('Enter')
    const panel = page.locator('[data-chat-panel]')
    await expect(panel).toBeVisible()

    await page.getByRole('button', { name: ko['guide.share.open'] }).click()

    await expect(copiedSnackbar(page)).toBeVisible()
    const snackbar = await boxOf(copiedSnackbar(page))
    const panelBox = await boxOf(panel)
    expect(snackbar.x + snackbar.width).toBeLessThanOrEqual(panelBox.x)
  })
})

test.describe('휴대폰 배치', () => {
  test.use({
    viewport: { width: 390, height: 844 },
    hasTouch: true,
    isMobile: true,
  })

  test('공유 창을 못 열어 링크를 복사하면 알림은 챗봇 입력바 위에 떠서 입력바를 덮지 않는다', async ({
    page,
  }) => {
    await page.addInitScript(() => {
      Object.defineProperty(navigator, 'share', {
        configurable: true,
        value: () =>
          Promise.reject(new DOMException('막힘', 'NotAllowedError')),
      })
    })
    await openGuide(page)

    await page.getByRole('button', { name: ko['guide.share.open'] }).click()

    await expectSnackbarAboveInputBar(page)
  })
})
