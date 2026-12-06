import { expect, test } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 같이보기 로비 E2E — 비회원이 로비에 들어와 공개방을 끝까지 내려 보는 핵심 여정 하나.
 *
 * 목 기반이다(dev 서버의 MSW). 공용 목은 공개방 26개라 한 페이지(24개)를 넘기면 둘째 페이지가
 * 이어 붙는다 — 실제 스크롤로 목록 끝 감시 요소가 교차하는지는 브라우저에서만 볼 수 있다.
 */

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

test('비회원이 로비에 들어와 「공개」 탭을 고르고 끝까지 내리면 공개방과 둘째 페이지 카드가 보인다', async ({
  page,
}) => {
  await page.goto('/cowatch')
  // 비회원도 로그인 창 없이 곧바로 둘러본다.
  await expect(
    page.getByRole('heading', { name: ko['cowatch.lobby.title'], exact: true }),
  ).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  await page
    .getByRole('button', { name: ko['cowatch.lobby.tab.public'] })
    .click()
  await expect(page).toHaveURL(/visibility=public/)
  const cards = page.getByRole('article')
  await expect(cards).toHaveCount(24)
  // 카드 안의 잠금 표시만 센다 — 「비번방」 탭 이름과 같은 문구다.
  await expect(
    cards.getByText(ko['cowatch.room.private'], { exact: true }),
  ).toHaveCount(0)

  await cards.last().scrollIntoViewIfNeeded()
  await page.mouse.wheel(0, 4_000)

  await expect(cards).toHaveCount(26)
  // 공개방 시청자순 마지막 두 방 — 둘째 페이지로만 온다.
  await expect(
    page.getByRole('heading', { level: 3, name: '주술 정주행 마라톤' }),
  ).toBeVisible()
  await expect(page.getByText(ko['cowatch.lobby.end'])).toBeVisible()
})
