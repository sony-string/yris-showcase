import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 가이드 스크롤 로그인 창 E2E — 비회원이 페이지의 35%까지 내려 읽으면 로그인 창이 한 번 뜬다.
 *
 * jsdom에는 실제 레이아웃·스크롤도 Astryx `Dialog`의 스크롤 잠금도 없다. 실제 페이지 길이에 대한
 * 진행률과, 잠금이 본문을 고정했다 풀며 낸 스크롤이 창을 다시 띄우지 않는 것은 브라우저에서만 보인다.
 */

const GUIDE_PATH = '/anime/501/guide/1/12'

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

/** 끝까지 내릴 수 있는 거리. */
function maxScroll(page: Page) {
  return page.evaluate(
    () => document.documentElement.scrollHeight - window.innerHeight,
  )
}

function scrollY(page: Page) {
  return page.evaluate(() => window.scrollY)
}

test('비회원이 가이드를 35%까지 내려 읽으면 로그인 창이 뜨고, 닫으면 스크롤 잠금이 남지 않으며 더 내려도 다시 뜨지 않는다', async ({
  page,
}) => {
  await page.goto(GUIDE_PATH)
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  // 비로그인 안내 배너가 보이면 세션이 비회원으로 확정된 뒤다.
  await expect(page.getByText(ko['guide.banner.title'])).toBeVisible()
  const max = await maxScroll(page)
  // 화면 몇 장은 넘는 길이라야 35%가 「바로」가 아니다.
  expect(max).toBeGreaterThan(2000)
  const viewport = page.viewportSize()
  await page.mouse.move((viewport?.width ?? 0) / 2, 400)

  const dialog = page.getByRole('dialog')
  await page.mouse.wheel(0, Math.round(max * 0.25))
  await expect.poll(() => scrollY(page)).toBeGreaterThan(max * 0.2)
  await page.waitForTimeout(300)
  await expect(dialog).toHaveCount(0)

  await page.mouse.wheel(0, Math.round(max * 0.15))

  await expect(
    dialog.getByRole('button', { name: ko['auth.login.google'] }),
  ).toBeVisible()
  expect(
    await page.evaluate(
      () =>
        (
          JSON.parse(
            window.sessionStorage.getItem('yris.loginReturn') ?? '{}',
          ) as { to?: string }
        ).to,
    ),
  ).toBe(GUIDE_PATH)

  await dialog.getByRole('button', { name: ko['common.close'] }).click()
  await expect(dialog).toHaveCount(0)

  expect(
    await page.evaluate(() => ({
      position: document.body.style.position,
      overflow: document.body.style.overflow,
      record: window.sessionStorage.getItem('yris.loginReturn'),
    })),
  ).toEqual({ position: '', overflow: '', record: null })
  // 잠금이 풀리면 맨 위가 아니라 읽던 자리(35% 너머)로 돌아온다.
  const restoredY = await scrollY(page)
  expect(restoredY).toBeGreaterThanOrEqual(max * 0.35)

  // 휠이 아니라 키로 내린다 — 이 자리에서는 마우스 밑이 휠을 확대에 쓰는 인물 관계도일 수 있다.
  await page.keyboard.press('PageDown')
  await page.keyboard.press('PageDown')
  await expect.poll(() => scrollY(page)).toBeGreaterThan(restoredY)
  await page.waitForTimeout(300)
  await expect(dialog).toHaveCount(0)
})
