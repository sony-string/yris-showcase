import { describe, expect, it } from 'vitest'
import {
  isShortEnd,
  nextLinkOf,
  roomLinkOf,
  skipKindOf,
  skipRangesOf,
  type RoomLink,
  type TitleEpisode,
} from '@/sync/engine/episode-links'
import type { TitleEpisodes } from '@/sync/engine/schemas'

/** 패널 회차 링크 판정(SPEC-FDH-409-extension §3.5 · §4 케이스 25·27·37·52~56·83). */

const NETFLIX_LINK = {
  provider: 'NETFLIX' as const,
  videoId: '81234567',
  url: 'https://www.netflix.com/watch/81234567',
  runtimeSec: 1560,
  openingSec: null,
  recapSec: null,
}
/** cowatch-api stub 값 — 실제 TVING 링크 구간은 늘 null이다(SD-36). 링크 대체 길 시험용. */
const TVING_LINK = {
  provider: 'TVING' as const,
  videoId: 'E003278306',
  url: 'https://www.tving.com/player/E003278306',
  runtimeSec: 1446,
  openingSec: [0, 11] as [number, number],
  recapSec: null,
}

function episode4127(patch: Partial<TitleEpisode> = {}): TitleEpisode {
  return {
    cowatchEpisodeId: 4127,
    number: 1,
    netflixVideoId: '81234567',
    netflixUrl: 'https://www.netflix.com/watch/81234567',
    urlStatus: 'OK',
    runtimeSec: 1560,
    links: [NETFLIX_LINK, TVING_LINK],
    ...patch,
  }
}

describe('roomLinkOf', () => {
  it('links에서 방 OTT 첫 항목을 고르고 길이·구간을 ms로 — FDH-409 #25', () => {
    expect(roomLinkOf(episode4127(), 'TVING')).toEqual({
      videoId: 'E003278306',
      url: 'https://www.tving.com/player/E003278306',
      runtimeMs: 1446000,
      openingMs: [0, 11000],
      recapMs: null,
    })
    expect(roomLinkOf(episode4127(), 'NETFLIX')).toEqual({
      videoId: '81234567',
      url: 'https://www.netflix.com/watch/81234567',
      runtimeMs: 1560000,
      openingMs: null,
      recapMs: null,
    })
  })

  it('links 키가 없으면 넷플릭스 방만 옛 칸으로 만들고 TVING 방은 링크 없음 — FDH-409 #27', () => {
    const old = episode4127({ links: undefined })

    expect(roomLinkOf(old, 'NETFLIX')).toMatchObject({
      videoId: '81234567',
      runtimeMs: 1560000,
    })
    expect(roomLinkOf(old, 'TVING')).toBeNull()
    expect(
      roomLinkOf(
        { ...old, urlStatus: 'MISSING', netflixVideoId: null },
        'NETFLIX',
      ),
    ).toBeNull()
  })

  it('links가 빈 배열이면 어느 OTT도 링크 없음(옛 칸으로 대체하지 않음)', () => {
    expect(roomLinkOf(episode4127({ links: [] }), 'NETFLIX')).toBeNull()
  })
})

describe('nextLinkOf', () => {
  const title: TitleEpisodes = {
    seasons: [
      {
        number: 1,
        episodes: [
          episode4127(),
          episode4127({
            cowatchEpisodeId: 4129,
            number: 3,
            links: [
              {
                ...TVING_LINK,
                videoId: 'E000000003',
                url: 'https://www.tving.com/player/E000000003',
              },
            ],
          }),
          episode4127({
            cowatchEpisodeId: 4128,
            number: 2,
            links: [NETFLIX_LINK],
          }),
        ],
      },
    ],
  }

  it('시즌·화 순서에서 방 회차 다음 중 방 OTT 링크가 있는 첫 회차', () => {
    expect(nextLinkOf(title, 4127, 'TVING')?.videoId).toBe('E000000003')
    expect(nextLinkOf(title, 4127, 'NETFLIX')?.videoId).toBe('81234567')
    expect(nextLinkOf(title, 4129, 'TVING')).toBeNull()
    expect(nextLinkOf(title, 9999, 'TVING')).toBeNull()
  })
})

describe('isShortEnd', () => {
  it('ended이고 위치가 링크 길이 × 0.5보다 작을 때만 — FDH-409 #37', () => {
    expect(isShortEnd({ ended: true, positionMs: 722_999 }, 1_446_000)).toBe(
      true,
    )
    expect(isShortEnd({ ended: true, positionMs: 723_000 }, 1_446_000)).toBe(
      false,
    )
    expect(isShortEnd({ ended: false, positionMs: 180_000 }, 1_446_000)).toBe(
      false,
    )
    expect(isShortEnd({ ended: true, positionMs: 180_000 }, null)).toBe(false)
  })
})

describe('skipKindOf', () => {
  const opening: RoomLink = {
    videoId: 'E003278306',
    url: 'https://www.tving.com/player/E003278306',
    runtimeMs: 1_446_000,
    openingMs: [0, 11_000],
    recapMs: null,
  }

  it('오프닝 안에서 오프닝 끝 ±1초로 가면 intro — FDH-409 #51·#52', () => {
    expect(skipKindOf(3_000, 11_000, opening)).toBe('intro')
    expect(skipKindOf(500, 11_000, opening)).toBe('intro')
    expect(skipKindOf(3_000, 12_000, opening)).toBe('intro')
    expect(skipKindOf(3_000, 10_000, opening)).toBe('intro')
    expect(skipKindOf(3_000, 12_001, opening)).toBeNull()
  })

  it('착지가 멀거나 이동 전이 구간 밖이거나 구간이 없으면 없음 — FDH-409 #53', () => {
    expect(skipKindOf(3_000, 13_000, opening)).toBeNull()
    expect(skipKindOf(3_000, 60_000, opening)).toBeNull()
    expect(skipKindOf(20_000, 60_000, opening)).toBeNull()
    expect(
      skipKindOf(3_000, 11_000, { ...opening, openingMs: null }),
    ).toBeNull()
    expect(skipKindOf(11_000, 40_000, opening)).toBeNull()
  })

  it('요약 안에서 요약 끝으로 가면 recap — FDH-409 #55', () => {
    const recap = {
      ...opening,
      openingMs: null,
      recapMs: [0, 90_000] as [number, number],
    }
    expect(skipKindOf(10_000, 90_000, recap)).toBe('recap')
  })

  it('붙은 구간은 요약 안에서 오프닝 끝으로 한 번에 넘어도 recap, 오프닝 안이면 intro — FDH-409 #56', () => {
    const joined: RoomLink = {
      ...opening,
      recapMs: [0, 90_000],
      openingMs: [90_000, 180_000],
    }
    expect(skipKindOf(10_000, 180_000, joined)).toBe('recap')
    expect(skipKindOf(95_000, 180_000, joined)).toBe('intro')
    expect(skipKindOf(10_000, 90_000, joined)).toBe('recap')
  })
})

describe('skipRangesOf', () => {
  const link: RoomLink = {
    videoId: 'E003278306',
    url: 'https://www.tving.com/player/E003278306',
    runtimeMs: 1_446_000,
    openingMs: [0, 11_000],
    recapMs: [0, 5_000],
  }

  it('칸마다 페이지 값(초 × 1000) 먼저, 없으면 링크 값 — FDH-409 #83 · SD-36', () => {
    expect(skipRangesOf({ pageOpeningSec: [0, 90] }, link)).toEqual({
      openingMs: [0, 90_000],
      recapMs: [0, 5_000],
    })
    expect(
      skipRangesOf({ pageOpeningSec: [0, 11], pageRecapSec: [0, 90] }, link),
    ).toEqual({ openingMs: [0, 11_000], recapMs: [0, 90_000] })
    expect(skipRangesOf({}, link)).toEqual({
      openingMs: [0, 11_000],
      recapMs: [0, 5_000],
    })
  })

  it('링크가 없으면(작품 조회 없음) 페이지 값만, 둘 다 없으면 null — FDH-409 #84', () => {
    expect(skipRangesOf({ pageOpeningSec: [0, 11] }, null)).toEqual({
      openingMs: [0, 11_000],
      recapMs: null,
    })
    expect(skipRangesOf({}, null)).toEqual({ openingMs: null, recapMs: null })
    expect(
      skipRangesOf({}, { ...link, openingMs: null, recapMs: null }),
    ).toEqual({ openingMs: null, recapMs: null })
  })

  it('skipKindOf는 고른 구간만 받는다 — 페이지 [0, 90]이면 3,000→90,000 intro, 3,000→11,000 없음 — FDH-409 #83', () => {
    const ranges = skipRangesOf({ pageOpeningSec: [0, 90] }, link)
    expect(skipKindOf(3_000, 90_000, ranges)).toBe('intro')
    expect(skipKindOf(3_000, 11_000, ranges)).toBeNull()
  })
})
