import { expect, test } from '@playwright/test'
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 메인 공지 배너의 같이보기 방 장 E2E — 겹쳐 그린 요소 중 무엇이 누름을 받는지는 레이아웃을 계산해야 보인다.
 *
 * 방 장의 「참여하기」는 오른쪽 아래에 있고, 같은 장 위에 이전·다음 버튼(가운데 높이)과 겹쳐 쌓인 뒷 장(PC)이
 * 함께 그려진다. 참여하기의 오른쪽 끝을 눌러도 다른 버튼이 아니라 참여하기가 받아야 한다. 좁은 폭(lg 미만)은
 * 장 전체가 누르는 자리라 참여하기 버튼이 없다.
 */

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

for (const width of [1024, 1440]) {
  test(`${width} 폭 배너 방 장의 참여하기 오른쪽 끝을 누르면 참여하기가 받는다`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/')
    const carousel = page.getByRole('region', { name: ko['mainBanner.label'] })
    const join = carousel
      .getByRole('button')
      .filter({ hasText: ko['cowatch.room.join'] })
      .filter({ visible: true })
      .first()
    await expect(join).toBeVisible()
    const box = await join.boundingBox()
    if (!box) throw new Error('참여하기 박스를 재지 못했다')

    const isJoinHit = await join.evaluate(
      (element, [x, y]) =>
        document.elementFromPoint(x, y)?.closest('button') === element,
      [box.x + box.width - 3, box.y + box.height / 2] as const,
    )

    expect(isJoinHit).toBe(true)
  })
}
