import { expect, test } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 편성표 블록의 OTT 칩 자리(SPEC-FDH-409-web §4 케이스 63, SD-26) — 실제 렌더 폭으로 본다.
 *
 * 목 dev 편성표에는 지금 기준 11분 전에 시작한 LIVE 편성(R1, 26분이라 짧은 블록)과 40분 뒤 시작할 입장 가능 편성(긴
 * 블록)이 늘 있다(둘 다 넷플릭스). 짧은 LIVE 블록에는 칩이 없다. 입장 가능 블록은 첫 줄에 알약이 있어 768 폭에서는
 * 칩 자리가 없다 — 칩만 작품명 아래 줄로 내려가야 한다. 세 폭 모두 블록 밖으로 넘치는 알약은 없다.
 */

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

interface Box {
  left: number
  right: number
  top: number
  bottom: number
}

interface BlockFacts {
  block: Box
  title: Box
  pills: { text: string; box: Box }[]
  chip: Box | null
  hasOpen: boolean
}

for (const width of [768, 1024, 1440]) {
  test(`${width} 폭 편성표 블록의 칩·알약·알림 종은 블록 오른쪽 끝을 넘지 않는다`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 1000 })
    await page.goto('/cowatch?schedule=1')
    const dialog = page.getByRole('dialog', {
      name: ko['cowatch.schedule.title'],
    })
    await expect(
      dialog.getByText(ko['cowatch.room.live']).first(),
    ).toBeVisible()

    const blocks = await dialog.evaluate(
      (root, [ottNames, openText]) => {
        const box = (el: Element) => {
          const r = el.getBoundingClientRect()
          return { left: r.left, right: r.right, top: r.top, bottom: r.bottom }
        }
        const chips = [...root.querySelectorAll('span')].filter((el) =>
          ottNames.includes(el.textContent ?? ''),
        )
        return chips.map((chip) => {
          const group = chip.parentElement as HTMLElement
          const row = group.parentElement as HTMLElement
          const block = row.parentElement as HTMLElement
          const title = group.firstElementChild as HTMLElement
          const pills = [...row.children]
            .filter((el) => el !== group)
            .map((el) => ({ text: el.textContent ?? '', box: box(el) }))
          return {
            block: box(block),
            title: box(title),
            pills,
            chip: box(chip),
            hasOpen: pills.some((pill) => pill.text === openText),
          }
        })
      },
      [
        [
          ko['cowatch.ott.NETFLIX'],
          ko['cowatch.ott.TVING'],
          ko['cowatch.ott.COUPANG_PLAY'],
        ],
        ko['cowatch.schedule.slot.open'],
      ] as const,
    )

    expect(blocks.length).toBeGreaterThan(0)
    for (const facts of blocks as BlockFacts[]) {
      expect(facts.chip?.right ?? 0).toBeLessThanOrEqual(
        facts.block.right + 0.5,
      )
      for (const pill of facts.pills) {
        expect(pill.box.right).toBeLessThanOrEqual(facts.block.right + 0.5)
      }
    }

    // 짧은 LIVE 블록은 작품명 한 줄만 그려 칩이 없다.
    const liveHasChip = await dialog.evaluate(
      (root, ottNames) => {
        const live = [...root.querySelectorAll('span')].find(
          (el) =>
            el.textContent === 'LIVE' && el.className.includes('schedule-live'),
        )
        const block = live?.parentElement?.parentElement
        if (block === undefined || block === null) return null
        return [...block.querySelectorAll('span')].some((el) =>
          ottNames.includes(el.textContent ?? ''),
        )
      },
      [
        ko['cowatch.ott.NETFLIX'],
        ko['cowatch.ott.TVING'],
        ko['cowatch.ott.COUPANG_PLAY'],
      ],
    )
    expect(liveHasChip).toBe(false)

    const open = (blocks as BlockFacts[]).find((facts) => facts.hasOpen)
    expect(open).toBeDefined()
    if (open === undefined || open.chip === null) return
    const openPill = open.pills.find(
      (pill) => pill.text === ko['cowatch.schedule.slot.open'],
    )
    // 입장 가능 알약은 첫 줄(작품명과 같은 줄)이다.
    expect(openPill?.box.top ?? Infinity).toBeLessThan(open.title.bottom)
    if (width === 768) {
      // 칩 자리가 없다 — 칩만 작품명 아래 줄로 내려간다.
      expect(open.chip.top).toBeGreaterThanOrEqual(open.title.bottom - 0.5)
    }
  })
}
