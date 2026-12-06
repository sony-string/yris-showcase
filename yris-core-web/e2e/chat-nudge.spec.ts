import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 가이드 챗봇 첫 강조 E2E — SPEC-FDH-306 §4 케이스 17의 실제 스크롤.
 *
 * jsdom에는 레이아웃이 없어 「블록이 화면 세로 가운데 선에 닿음」을 볼 수 없다. 뜨는 때의 판정은
 * `hooks/use-chat-nudge.test.ts`, 나머지 동작은 `routes/anime.guide.chat-nudge.test.tsx`가 진다.
 */

const GUIDE_PATH = '/anime/501/guide/1/12'

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

function scrollY(page: Page) {
  return page.evaluate(() => window.scrollY)
}

test('케이스 17 — 인물 관계도가 화면 세로 가운데 선에 닿도록 내려 읽으면 입력바 위에 첫 강조가 뜨고, 닿기 전에는 뜨지 않는다', async ({
  page,
}) => {
  await page.goto(GUIDE_PATH)
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  // 비로그인 안내 배너가 보이면 세션이 비회원으로 확정된 뒤다.
  await expect(page.getByText(ko['guide.banner.title'])).toBeVisible()
  const { reach, max } = await page.evaluate(() => {
    const graph = document.querySelector('section#character-graph')
    if (graph === null) throw new Error('인물 관계도가 없다')
    return {
      reach:
        graph.getBoundingClientRect().top +
        window.scrollY -
        window.innerHeight / 2,
      max: document.documentElement.scrollHeight - window.innerHeight,
    }
  })
  // 비회원 35% 로그인 창보다 먼저 닿는 자리라야 강조만 본다(창이 떠 있는 동안은 세지 않는다).
  expect(reach).toBeGreaterThan(200)
  expect(reach / max).toBeLessThan(0.35)
  const viewport = page.viewportSize()
  await page.mouse.move((viewport?.width ?? 0) / 2, 300)

  const line = page.getByText(ko['chat.nudge.line.character-graph'])
  await page.mouse.wheel(0, Math.round(reach - 150))
  await expect.poll(() => scrollY(page)).toBeGreaterThan(reach - 200)
  await page.waitForTimeout(300)
  await expect(line).toHaveCount(0)

  await page.mouse.wheel(0, 200)

  await expect(line).toBeVisible()
  await expect(line).toHaveAttribute('role', 'status')
  const bar = page.getByRole('form', { name: ko['chat.inputBar.label'] })
  const bubbleBox = await page
    .getByRole('button', { name: ko['chat.nudge.close'] })
    .boundingBox()
  const barBox = await bar.boundingBox()
  if (bubbleBox === null || barBox === null) throw new Error('말풍선이 없다')
  expect(bubbleBox.y + bubbleBox.height).toBeLessThan(barBox.y)
})
