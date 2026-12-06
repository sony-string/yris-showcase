import { describe, expect, it } from 'vitest'
import { displayEpisodeNumber } from './use-display-episode'
import { episodeListSchema } from '@/schemas/episodes'

/**
 * 표시 회차 번호 변환 (SPEC-FDH-371-core-web §4 케이스 1~4) — 스키마를 거친 회차 목록에서 찾는다.
 */

const list = episodeListSchema.parse({
  seasons: [
    {
      seasonNumber: 1,
      episodes: [
        { episodeNumber: 1, displayEpisodeNumber: 1, title: null },
        { episodeNumber: 2, displayEpisodeNumber: 2, title: null },
      ],
    },
    {
      seasonNumber: 2,
      episodes: [
        { episodeNumber: 1, displayEpisodeNumber: 0, title: null },
        { episodeNumber: 2, displayEpisodeNumber: 1, title: null },
      ],
    },
  ],
})

describe('표시 회차 번호', () => {
  it('케이스 1 — 0화부터 세는 시즌은 시즌 안 1화를 0화로 적는다', () => {
    expect(displayEpisodeNumber(list, 2, 1)).toBe(0)
    expect(displayEpisodeNumber(list, 2, 2)).toBe(1)
  })

  it('케이스 2 — 시작 번호가 1인 시즌은 시즌 안 번호와 같다', () => {
    expect(displayEpisodeNumber(list, 1, 1)).toBe(1)
  })

  it('케이스 3 — 서버가 필드를 싣지 않으면(옛 서버) 스키마를 통과하고 시즌 안 번호로 적는다', () => {
    const old = episodeListSchema.parse({
      seasons: [
        { seasonNumber: 2, episodes: [{ episodeNumber: 1, title: null }] },
      ],
    })

    expect(displayEpisodeNumber(old, 2, 1)).toBe(1)
  })

  it('케이스 4 — 목록을 아직 못 받았거나 목록 회차가 없는 시즌이면 시즌 안 번호로 적는다', () => {
    expect(displayEpisodeNumber(undefined, 2, 1)).toBe(1)
    expect(displayEpisodeNumber(list, 3, 1)).toBe(1)
  })

  it('케이스 4b — 목록에 없는(가려진) 회차도 같은 시즌의 차이를 더해 적는다', () => {
    // 0화부터 세는 시즌 2에서 시즌 안 2화가 가려져 목록에 없다.
    const withClosed = episodeListSchema.parse({
      seasons: [
        {
          seasonNumber: 2,
          episodes: [
            { episodeNumber: 1, displayEpisodeNumber: 0, title: null },
            { episodeNumber: 3, displayEpisodeNumber: 2, title: null },
          ],
        },
      ],
    })

    expect(displayEpisodeNumber(withClosed, 2, 2)).toBe(1)
    expect(displayEpisodeNumber(withClosed, 2, 3)).toBe(2)
    expect(displayEpisodeNumber(list, 2, 9)).toBe(8)
  })
})
