import type { LobbyPage, RoomSummary } from '@/schemas/cowatch'

/**
 * 같이보기 방 요약·로비 페이지 테스트 픽스처 — 케이스마다 달라지는 필드만 덮어 쓴다.
 *
 * 기본값은 진격의 거인(A1) 공개방이다. 공용 목(`mocks/cowatch-rooms.ts`)과 별개인 것은 케이스
 * 입력이 목 구성 변화에 흔들리지 않게 하려는 것이다.
 */
export function roomSummary(
  overrides: Partial<RoomSummary> & { roomId: string },
): RoomSummary {
  return {
    title: `방 ${overrides.roomId}`,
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
      end: { cowatchEpisodeId: 4130, season: 2, episode: 4 },
    },
    nowEpisode: { cowatchEpisodeId: 4129, season: 2, episode: 3 },
    host: {
      userId: '00000000-0000-7000-8000-000000000001',
      nickname: '민우',
      nicknameCode: '001233',
    },
    viewerCount: 1,
    createdAt: new Date(Date.now() - 5 * 60_000).toISOString(),
    endedAt: null,
    scheduledStartsAt: null,
    ...overrides,
  }
}

/** 방 n개 — ID는 `r_<접두>_<순번>`. */
export function rooms(count: number, prefix = 'p'): RoomSummary[] {
  return Array.from({ length: count }, (_, index) =>
    roomSummary({
      roomId: `r_${prefix}_${index + 1}`,
      title: `${prefix} 방 ${index + 1}`,
    }),
  )
}

export function lobbyPage(
  items: RoomSummary[],
  extra: Partial<Omit<LobbyPage, 'items'>> = {},
): LobbyPage {
  return {
    items,
    facets: {
      animes: [
        {
          cowatchTitleId: 17,
          animeId: 9,
          title: { ko: '진격의 거인', en: 'Attack on Titan' },
          roomCount: items.length,
        },
      ],
    },
    nextCursor: null,
    total: items.length,
    ...extra,
  }
}
