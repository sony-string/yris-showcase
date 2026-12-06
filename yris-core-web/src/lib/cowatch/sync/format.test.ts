import { describe, expect, it } from 'vitest'
import { clock, episodeLabel } from '@/lib/cowatch/sync/format'

describe('clock', () => {
  it('초를 내리고 1시간 미만은 m:ss, 이상은 h:mm:ss로 쓴다 — #59', () => {
    expect(
      [0, 724_999, 3_599_000, 3_600_000, 4_330_000].map(clock),
    ).toStrictEqual(['0:00', '12:04', '59:59', '1:00:00', '1:12:10'])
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
