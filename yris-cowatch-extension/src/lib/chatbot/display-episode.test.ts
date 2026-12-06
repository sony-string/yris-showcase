import { describe, expect, it } from 'vitest'
import { displayEpisodeNumber } from '@/lib/chatbot/display-episode'
import type { EpisodeList } from '@/schemas/chatbot'

/** 표시 회차 번호 — SPEC-FDH-371-chatbot §4 케이스 13. 시즌 2가 0화부터이고 시즌 안 2화는 목록에서 가려졌다. */
const LIST: EpisodeList = {
  seasons: [
    {
      seasonNumber: 1,
      episodes: [{ episodeNumber: 23, title: null }],
    },
    {
      seasonNumber: 2,
      episodes: [
        { episodeNumber: 1, title: null, displayEpisodeNumber: 0 },
        { episodeNumber: 3, title: null, displayEpisodeNumber: 2 },
      ],
    },
  ],
}

describe('displayEpisodeNumber', () => {
  it('목록에 표시 번호가 있으면 그 번호다 — FDH-371 #13', () => {
    expect(displayEpisodeNumber(LIST, { season: 2, episode: 1 })).toBe(0)
    expect(displayEpisodeNumber(LIST, { season: 2, episode: 3 })).toBe(2)
  })

  it('목록에서 가려진 회차도 그 시즌의 차이를 더해 번호가 겹치지 않는다 — FDH-371 #13', () => {
    expect(displayEpisodeNumber(LIST, { season: 2, episode: 2 })).toBe(1)
    expect(displayEpisodeNumber(LIST, { season: 2, episode: 4 })).toBe(3)
  })

  it('목록이 없거나 그 시즌이 없거나 필드가 없으면 시즌 안 번호다 — FDH-371 #13', () => {
    expect(displayEpisodeNumber(undefined, { season: 2, episode: 1 })).toBe(1)
    expect(displayEpisodeNumber(LIST, { season: 3, episode: 1 })).toBe(1)
    expect(displayEpisodeNumber(LIST, { season: 1, episode: 23 })).toBe(23)
  })
})
