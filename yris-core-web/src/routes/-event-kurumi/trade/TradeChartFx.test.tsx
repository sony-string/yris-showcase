import { render } from '@testing-library/react'
import { beforeAll, describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import type { TradeCharacter } from './trade-characters'
import { createGame, type Leverage } from './trade-engine'
import { TradeChartFx } from './TradeChartFx'

/**
 * 무한 모드 차트 위 등급 띠 — 지금까지의 최고 잔고 등급 이름을 띄운다. 이름은 결과 카드와 같은 칭호 키
 * (`title.<등급>.<인물>.name` 덮어쓰기가 먼저)라 같은 판의 띠와 결과 칭호가 어긋나지 않는다.
 */

/** 이 인물의 무한 모드 판 — 최고 잔고만 `peak`로 올려 둔다. */
function endlessAt(
  character: TradeCharacter,
  leverage: Leverage,
  peak: number,
) {
  const game = createGame({ seed: 1, leverage, mode: 'endless', character })
  return { ...game, stats: { ...game.stats, peakEquity: peak } }
}

/** 차트 연출을 그리고 등급 띠의 글을 돌려준다(띠가 없으면 null). */
function rankBandOf(game: ReturnType<typeof endlessAt>): string | null {
  const { container } = render(<TradeChartFx game={game} isReducedMotion />)
  return container.querySelector('[data-fx="rank-band"]')?.textContent ?? null
}

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

describe('TradeChartFx 무한 모드 등급 띠', () => {
  it.each([
    { character: 'kurumi', leverage: 100, peak: 34e9, band: '호주달러 고래' },
    { character: 'mochiko', leverage: 100, peak: 34e9, band: '달러 고래' },
    { character: 'mebuki', leverage: 500, peak: 340e9, band: '런던의 큰손' },
    {
      character: 'yasuko',
      leverage: 25,
      peak: 3.4e12,
      band: '유럽중앙은행 감시 대상',
    },
  ] as const)(
    '무한 모드 차트의 등급 띠는 결과 카드와 같은 칭호 이름이다 — $character 판은 「$band」',
    ({ character, leverage, peak, band }) => {
      expect(rankBandOf(endlessAt(character, leverage, peak))).toBe(band)
    },
  )

  it('등급 띠는 그 인물의 개부자 기준부터 보인다 — 모치코는 2,000만 엔으로는 띠가 없다', () => {
    expect(rankBandOf(endlessAt('mochiko', 100, 20_000_000))).toBeNull()
    expect(rankBandOf(endlessAt('kurumi', 100, 20_000_000))).toBe(
      i18n.t('event.kurumi.trade.title.earlyRetire.name'),
    )
  })
})
