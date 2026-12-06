import { describe, expect, it } from 'vitest'
import { lobbyPageSchema, roomSummarySchema } from '@/schemas/cowatch'

function summary(overrides: Record<string, unknown> = {}) {
  return {
    roomId: 'r_00000000000070008000000000000101',
    title: '진격의 거인 2기 같이 봐요',
    status: 'LIVE',
    visibility: 'PUBLIC',
    anime: {
      cowatchTitleId: 17,
      animeId: 9,
      title: { ko: '진격의 거인', en: 'Attack on Titan' },
      coverAssetUrl: 'https://cdn.yris.test/covers/17.jpg',
      bannerAssetUrl: 'https://cdn.yris.test/banners/17.jpg',
    },
    episodeRange: {
      start: { cowatchEpisodeId: 4127, season: 2, episode: 1 },
      end: { cowatchEpisodeId: 4138, season: 2, episode: 12 },
    },
    nowEpisode: { cowatchEpisodeId: 4131, season: 2, episode: 5 },
    host: {
      userId: '00000000-0000-7000-8000-000000000001',
      nickname: '민우',
      nicknameCode: '001233',
    },
    viewerCount: 3,
    createdAt: '2026-09-29T12:00:00Z',
    endedAt: null,
    ...overrides,
  }
}

describe('roomSummarySchema', () => {
  it('모르는 방 종류 값과 여분 필드가 있어도 파싱한다', () => {
    const parsed = roomSummarySchema.parse(
      summary({ visibility: 'FRIENDS_ONLY', mood: 'cozy' }),
    )

    expect(parsed.visibility).toBe('FRIENDS_ONLY')
    expect(parsed).not.toHaveProperty('mood')
  })

  it('지원 목록에서 빠진 작품의 null 값들을 파싱한다', () => {
    const parsed = roomSummarySchema.parse(
      summary({
        anime: {
          cowatchTitleId: 23,
          animeId: null,
          title: { ko: null, en: null },
          coverAssetUrl: null,
          bannerAssetUrl: null,
        },
        episodeRange: {
          start: { cowatchEpisodeId: 2301, season: null, episode: null },
          end: { cowatchEpisodeId: 2303, season: null, episode: null },
        },
        nowEpisode: { cowatchEpisodeId: 2302, season: null, episode: null },
        host: { userId: 'u', nickname: null, nicknameCode: null },
      }),
    )

    expect(parsed.anime).toStrictEqual({
      cowatchTitleId: 23,
      animeId: null,
      title: { ko: null, en: null },
      coverAssetUrl: null,
      bannerAssetUrl: null,
    })
  })

  it('필수 필드가 빠지면 파싱이 실패한다', () => {
    const withoutRoomId: Record<string, unknown> = summary()
    delete withoutRoomId.roomId

    expect(roomSummarySchema.safeParse(withoutRoomId).success).toBe(false)
  })

  it('목록용·배너용 포스터 주소를 각각 그대로 파싱한다', () => {
    const parsed = roomSummarySchema.parse(summary())

    expect(parsed.anime.coverAssetUrl).toBe(
      'https://cdn.yris.test/covers/17.jpg',
    )
    expect(parsed.anime.bannerAssetUrl).toBe(
      'https://cdn.yris.test/banners/17.jpg',
    )
  })

  it('없는 값은 생략이 아니라 null이어야 한다 — 배너 포스터 주소 키가 빠지면 실패한다', () => {
    const anime: Record<string, unknown> = { ...summary().anime }
    delete anime.bannerAssetUrl

    expect(roomSummarySchema.safeParse(summary({ anime })).success).toBe(false)
  })

  it('편성 시작 시각 키가 없는 응답(편성표 이전 cowatch-api)도 파싱하고 null로 본다', () => {
    expect(roomSummarySchema.parse(summary()).scheduledStartsAt).toBeNull()
    expect(
      roomSummarySchema.parse(
        summary({ scheduledStartsAt: '2026-10-28T12:00:00Z' }),
      ).scheduledStartsAt,
    ).toBe('2026-10-28T12:00:00Z')
  })

  it('없는 값은 생략이 아니라 null이어야 한다 — 회차 번호 키가 빠지면 실패한다', () => {
    expect(
      roomSummarySchema.safeParse(
        summary({ nowEpisode: { cowatchEpisodeId: 4131 } }),
      ).success,
    ).toBe(false)
  })
})

describe('lobbyPageSchema', () => {
  it('작품 후보와 다음 커서를 함께 파싱한다', () => {
    const parsed = lobbyPageSchema.parse({
      items: [summary()],
      facets: {
        animes: [
          {
            cowatchTitleId: 17,
            animeId: 9,
            title: { ko: '진격의 거인', en: 'Attack on Titan' },
            roomCount: 12,
          },
          {
            cowatchTitleId: 23,
            animeId: null,
            title: { ko: '예시 작품', en: null },
            roomCount: 2,
          },
        ],
      },
      nextCursor: 'eyJzIjoxfQ',
      total: 30,
    })

    expect(parsed.facets.animes[0]?.cowatchTitleId).toBe(17)
    expect(parsed.nextCursor).toBe('eyJzIjoxfQ')
  })
})
