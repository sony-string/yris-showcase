import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 모바일 메뉴 겹침 E2E — 햄버거로 펼친 메뉴가 가이드 머리의 하트·공유하기·오류 신고 줄에 가려지지 않는다.
 *
 * jsdom에는 레이아웃·쌓임 순서가 없어 무엇이 위에 그려지는지 볼 수 없다. 메뉴의 열고 닫기는
 * `routes/__root.test.tsx`가 진다.
 */

const GUIDE_PATH = '/anime/501/guide/1/3'

test.use({ viewport: { width: 390, height: 844 } })

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

async function boxOf(locator: Locator) {
  const box = await locator.boundingBox()
  if (box === null) throw new Error('상자를 재지 못했다')
  return box
}

/** 그 점에서 맨 위에 그려진 요소가 `target` 안에 있는가. */
async function isTopmostAt(page: Page, target: Locator, x: number, y: number) {
  const handle = await target.elementHandle()
  if (handle === null) throw new Error('요소를 찾지 못했다')
  return page.evaluate(
    ([el, px, py]) => {
      const top = document.elementFromPoint(px, py)
      return top !== null && (el as Element).contains(top)
    },
    [handle, x, y] as const,
  )
}

test('모바일에서 펼친 메뉴는 가이드 머리의 공유하기·오류 신고 줄 위에 선다', async ({
  page,
}) => {
  await page.goto(GUIDE_PATH)
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()

  await page.getByRole('button', { name: ko['nav.menu'] }).click()
  const menu = page
    .getByRole('navigation')
    .filter({ has: page.getByRole('link', { name: ko['nav.animeGuide'] }) })
  await expect(menu).toBeVisible()

  // 전제: 공유하기 단추가 펼친 메뉴의 자리 안에 있다 — 그래야 겹침을 따질 수 있다.
  const share = page.getByRole('button', { name: ko['guide.share.open'] })
  const shareBox = await boxOf(share)
  const menuBox = await boxOf(menu)
  const shareCenter = {
    x: shareBox.x + shareBox.width / 2,
    y: shareBox.y + shareBox.height / 2,
  }
  expect(shareCenter.y).toBeGreaterThan(menuBox.y)
  expect(shareCenter.y).toBeLessThan(menuBox.y + menuBox.height)

  // 공유하기 단추 자리에서 맨 위에 그려진 것은 메뉴다.
  expect(await isTopmostAt(page, menu, shareCenter.x, shareCenter.y)).toBe(true)

  // 메뉴의 칸은 모두 맨 위에 그려져 누를 수 있다.
  for (const name of [
    ko['nav.main'],
    ko['nav.animeGuide'],
    ko['nav.cowatch'],
  ]) {
    const link = page.getByRole('link', { name })
    const box = await boxOf(link)
    expect(
      await isTopmostAt(
        page,
        link,
        box.x + box.width / 2,
        box.y + box.height / 2,
      ),
    ).toBe(true)
  }
})
