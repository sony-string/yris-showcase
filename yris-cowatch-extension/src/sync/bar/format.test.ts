import { describe, expect, it } from 'vitest'
import { clock, countdown, episodeLabel, gap, target } from '@/sync/bar/format'

describe('clock', () => {
  it('초를 내리고 1시간 미만은 m:ss, 이상은 h:mm:ss로 쓴다 — #59', () => {
    expect(
      [0, 724_999, 3_599_000, 3_600_000, 4_330_000].map(clock),
    ).toStrictEqual(['0:00', '12:04', '59:59', '1:00:00', '1:12:10'])
  })
})

describe('gap', () => {
  it('초는 올림, 60초부터 분, 60분부터 시간으로 ko·en을 쓴다 — #60', () => {
    const inputs = [-3_001, -12_000, -59_500, -72_000, -3_600_000]

    expect(inputs.map((d) => gap(d, 'ko'))).toStrictEqual([
      '4초',
      '12초',
      '1분',
      '1분',
      '1시간',
    ])
    expect(inputs.map((d) => gap(d, 'en'))).toStrictEqual([
      '4s',
      '12s',
      '1m',
      '1m',
      '1h',
    ])
  })
})

describe('countdown', () => {
  it('초를 올리고 1 아래는 1로 둔다 — #62', () => {
    expect([10_000, 9_001, 9_000, 1, 0].map(countdown)).toStrictEqual([
      10, 10, 9, 1, 1,
    ])
  })
})

describe('target', () => {
  it('ko는 끝 숫자 0·3·6이면 「으로」, 나머지는 「로」를 붙이고 en은 시각만 쓴다 — #63', () => {
    const inputs = [870_000, 724_000, 0, 723_000, 726_000, 721_000]

    expect(inputs.map((ms) => target(ms, 'ko'))).toStrictEqual([
      '14:30으로',
      '12:04로',
      '0:00으로',
      '12:03으로',
      '12:06으로',
      '12:01로',
    ])
    expect(inputs.map((ms) => target(ms, 'en'))).toStrictEqual([
      '14:30',
      '12:04',
      '0:00',
      '12:03',
      '12:06',
      '12:01',
    ])
  })
})

describe('episodeLabel', () => {
  it('시즌·회차가 다 있으면 top.episode, 회차만 있으면 top.episodeOnly, 회차가 없으면 top.episodeUnknown이다 — #64', () => {
    expect(episodeLabel({ season: 1, episode: 5 })).toStrictEqual({
      key: 'top.episode',
      values: { season: '1', episode: '5' },
    })
    expect(episodeLabel({ season: null, episode: 5 })).toStrictEqual({
      key: 'top.episodeOnly',
      values: { episode: '5' },
    })
    expect(episodeLabel({ season: null, episode: null })).toStrictEqual({
      key: 'top.episodeUnknown',
      values: {},
    })
  })
})
