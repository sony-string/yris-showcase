import { describe, expect, it } from 'vitest'
import { resolveGuideEpisode } from '@/lib/chatbot/watching'
import type { CowatchTitleEpisodes, EpisodeList } from '@/schemas/chatbot'

/**
 * 지금 보는 가이드 회차 판정 — SPEC-ext-chatbot-tab §4 U 케이스 1~8(ARCH-ext-chatbot §5.2 절차 2~4).
 */

type CowatchEpisode = [number: number, episodeId: number | null]

/** 같이보기 작품 — 시즌마다 [화 번호, 이은 가이드 회차 ID]. `cowatchEpisodeId`는 시즌 × 1000 + 100 + 화. */
function title(
  seasons: Record<number, CowatchEpisode[]>,
): CowatchTitleEpisodes {
  return {
    seasons: Object.entries(seasons).map(([season, episodes]) => ({
      number: Number(season),
      episodes: episodes.map(([number, episodeId]) => ({
        cowatchEpisodeId: Number(season) * 1000 + 100 + number,
        number,
        episodeId,
      })),
    })),
  }
}

type Ceiling = [season: number, episode: number] | null

/**
 * 가이드 회차 목록 — 시즌마다 [회차 번호, 회차 ID(없으면 옛 응답)]. 게시 상한을 주지 않으면 목록의
 * 마지막 회차다(목록 전부가 공개된 가이드 회차).
 */
function guide(
  seasons: Record<number, [number: number, episodeId?: number][]>,
  ceiling?: Ceiling,
): EpisodeList {
  const list = Object.entries(seasons).map(([season, episodes]) => ({
    seasonNumber: Number(season),
    episodes: episodes.map(([episodeNumber, episodeId]) => ({
      episodeNumber,
      title: null,
      ...(episodeId === undefined ? {} : { episodeId }),
    })),
  }))
  const lastSeason = list.at(-1)
  const lastEpisode = lastSeason?.episodes.at(-1)
  const [seasonNumber, episodeNumber] = ceiling ?? [
    lastSeason?.seasonNumber ?? 1,
    lastEpisode?.episodeNumber ?? 1,
  ]
  return {
    seasons: list,
    publishedCeiling: ceiling === null ? null : { seasonNumber, episodeNumber },
  }
}

/** 시즌 2의 5 · 6화 — 가이드 회차 5131 · 5132에 이어져 있다. */
const SEASON_2 = title({
  2: [
    [5, 5131],
    [6, 5132],
  ],
})

describe('resolveGuideEpisode', () => {
  it('지금 회차가 그대로 대응하면 그 가이드 회차다 — #1', () => {
    const published = guide({ 2: [[5, 5131]] })

    expect(resolveGuideEpisode(SEASON_2, published, 2105)).toStrictEqual({
      season: 2,
      episode: 5,
    })
  })

  it('지금 회차의 가이드가 공개 전이면 앞의 가장 가까운 공개 회차다 — #2', () => {
    const published = guide({ 2: [[5, 5131]] })

    expect(resolveGuideEpisode(SEASON_2, published, 2106)).toStrictEqual({
      season: 2,
      episode: 5,
    })
  })

  it('가이드 회차에 이어지지 않은 회차는 건너뛴다 — #3', () => {
    const unlinked = title({
      2: [
        [5, 5131],
        [6, null],
      ],
    })
    const published = guide({
      2: [
        [5, 5131],
        [6, 5132],
      ],
    })

    expect(resolveGuideEpisode(unlinked, published, 2106)).toStrictEqual({
      season: 2,
      episode: 5,
    })
  })

  it('지금 회차와 앞 회차 모두 공개된 가이드가 없으면 null이다 — #4', () => {
    const published = guide({ 2: [[7, 5133]] })

    expect(resolveGuideEpisode(SEASON_2, published, 2106)).toBeNull()
  })

  it('번호가 달라도 회차 ID로 대응한다 — #5', () => {
    // 같이보기는 시즌 1 · 30화, 가이드는 시즌 2 · 5화다.
    const absolute = title({ 1: [[30, 5131]] })
    const published = guide({
      1: [[30, 5999]],
      2: [[5, 5131]],
    })

    expect(resolveGuideEpisode(absolute, published, 1130)).toStrictEqual({
      season: 2,
      episode: 5,
    })
  })

  it('지금 회차가 공개 전이면 뒤 회차가 공개돼 있어도 고르지 않는다 — #6', () => {
    const published = guide({ 2: [[6, 5132]] })

    expect(resolveGuideEpisode(SEASON_2, published, 2105)).toBeNull()
  })

  it('응답의 시즌 · 화 순서가 뒤섞여도 시즌 · 화 순으로 편 뒤 판정한다 — #7', () => {
    const shuffled: CowatchTitleEpisodes = {
      seasons: [
        {
          number: 2,
          episodes: [
            { cowatchEpisodeId: 2102, number: 2, episodeId: 5202 },
            { cowatchEpisodeId: 2101, number: 1, episodeId: null },
          ],
        },
        {
          number: 1,
          episodes: [
            { cowatchEpisodeId: 1112, number: 12, episodeId: 5112 },
            { cowatchEpisodeId: 1111, number: 11, episodeId: 5111 },
          ],
        },
      ],
    }
    const published = guide({
      1: [
        [11, 5111],
        [12, 5112],
      ],
      2: [[2, 5202]],
    })

    // 시즌 2 · 1화(이어지지 않음)의 앞은 시즌 1 · 12화다 — 응답 순서대로면 시즌 2 · 2화가 앞에 온다.
    expect(resolveGuideEpisode(shuffled, published, 2101)).toStrictEqual({
      season: 1,
      episode: 12,
    })
  })

  it('방 회차가 같이보기 회차 목록에 없으면 null이다 — #7', () => {
    const published = guide({ 2: [[5, 5131]] })

    expect(resolveGuideEpisode(SEASON_2, published, 9999)).toBeNull()
  })

  it('가이드 목록에 episodeId가 없으면(옛 core-api 응답) null이다 — #8', () => {
    const published = guide({ 2: [[5], [6]] })

    expect(resolveGuideEpisode(SEASON_2, published, 2105)).toBeNull()
  })

  it('게시 상한 뒤 회차는 목록에 있어도 공개된 가이드 회차가 아니다 — #23', () => {
    // 5 · 6화 모두 목록에 있지만 가이드는 5화까지만 게시됐다(6화는 웹에서 「준비 중」).
    const list = guide(
      {
        2: [
          [5, 5131],
          [6, 5132],
        ],
      },
      [2, 5],
    )

    expect(resolveGuideEpisode(SEASON_2, list, 2106)).toStrictEqual({
      season: 2,
      episode: 5,
    })
  })

  it('게시 상한이 없으면(게시된 가이드 없음 · 상한 조회 실패) null이다 — #24', () => {
    const list = guide({ 2: [[5, 5131]] }, null)

    expect(resolveGuideEpisode(SEASON_2, list, 2105)).toBeNull()
  })
})
