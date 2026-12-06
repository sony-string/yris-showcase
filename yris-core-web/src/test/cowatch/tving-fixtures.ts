import {
  MOCK_COWATCH_TITLES,
  MOCK_JOIN_CODE,
  mockEpisode,
  mockOttLink,
  setMockCowatchTitle,
  type MockCowatchEpisode,
  type MockCowatchTitle,
} from '@/mocks/cowatch-catalog'
import { addMockRoom } from '@/mocks/cowatch-rooms'
import type { RoomSummary } from '@/schemas/cowatch'

/**
 * 같이보기 TVING 지원 시험의 고정 데이터(SPEC-FDH-409-web §4 「고정 데이터」) — 작품은 와이어 모양으로 만들어
 * `setMockCowatchTitle`로 목에 넣고, 방은 `addMockRoom`으로 더한다. 매 시험 뒤 `test/setup.ts`가 둘 다 되돌린다.
 */

/** 주술회전 같이보기 작품 ID — 방 목의 주술회전과 같다. */
export const J_ID = 42
/** 진격의 거인(A1) 같이보기 작품 ID. */
export const A1_ID = 17

/** TVING 시청 주소 — 영상 코드 `E00327<회차 ID>`(J). */
export const tvingUrlOf = (cowatchEpisodeId: number) =>
  `https://www.tving.com/player/E00327${cowatchEpisodeId}`

const J_TITLE = { ko: '주술회전', en: 'Jujutsu Kaisen' }

/**
 * J — 주술회전(42). 시즌 1 1~24화(5001~5024): 넷플릭스 `8004<회차 ID>`(1,560초)·TVING `E00327<회차 ID>`(1,446초).
 * 시즌 2 1~23화(5101~5123): TVING만(1,436초).
 */
export function titleJ(): MockCowatchTitle {
  return {
    cowatchTitleId: J_ID,
    animeId: 15,
    title: J_TITLE,
    seasons: [
      {
        number: 1,
        episodes: Array.from({ length: 24 }, (_, index) => {
          const id = 5001 + index
          return mockEpisode(id, index + 1, 1_560, [
            mockOttLink('NETFLIX', `8004${id}`, 1_560),
            mockOttLink('TVING', `E00327${id}`, 1_446),
          ])
        }),
      },
      {
        number: 2,
        episodes: Array.from({ length: 23 }, (_, index) => {
          const id = 5101 + index
          return mockEpisode(id, index + 1, null, [
            mockOttLink('TVING', `E00327${id}`, 1_436),
          ])
        }),
      },
    ],
  }
}

/** J2 — J에서 시즌 1을 뺀 상세(TVING만). */
export function titleJ2(): MockCowatchTitle {
  const j = titleJ()
  return { ...j, seasons: j.seasons.filter((season) => season.number !== 1) }
}

/** J에서 TVING 링크를 모두 뺀 상세 — 다시 받은 상세에서 TVING이 사라진 경우(케이스 16). */
export function titleJWithoutTving(): MockCowatchTitle {
  return mapEpisodes(titleJ(), (episode) =>
    withLinks(
      episode,
      episode.links.filter((link) => link.provider !== 'TVING'),
    ),
  )
}

function a1(): MockCowatchTitle {
  const found = MOCK_COWATCH_TITLES.find(
    (title) => title.cowatchTitleId === A1_ID,
  )
  if (found === undefined) throw new Error('목에 A1이 없다')
  return found
}

/** A1N — A1에서 TVING 링크를 뺀 상세(진격의 거인 넷플릭스만). */
export function titleA1N(): MockCowatchTitle {
  return mapEpisodes(a1(), (episode) =>
    withLinks(
      episode,
      episode.links.filter((link) => link.provider !== 'TVING'),
    ),
  )
}

/** N0 — 진격의 거인(17)의 모든 회차 `links: []`. */
export function titleN0(): MockCowatchTitle {
  return mapEpisodes(a1(), (episode) => withLinks(episode, []))
}

export function mapEpisodes(
  title: MockCowatchTitle,
  map: (episode: MockCowatchEpisode) => MockCowatchEpisode,
): MockCowatchTitle {
  return {
    ...title,
    seasons: title.seasons.map((season) => ({
      ...season,
      episodes: season.episodes.map(map),
    })),
  }
}

/** 링크를 바꾼 와이어 회차 — 옛 칸도 그 링크로 다시 채운다. */
export function withLinks(
  episode: MockCowatchEpisode,
  links: MockCowatchEpisode['links'],
): MockCowatchEpisode {
  return mockEpisode(
    episode.cowatchEpisodeId,
    episode.number,
    episode.runtimeSec,
    links,
    episode.episodeId,
  )
}

export function givenTitle(title: MockCowatchTitle): void {
  setMockCowatchTitle(title)
}

/** JL — J 시즌 1을 옛 응답 모양으로: `links` 키 없음, 2화만 `urlStatus: "MISSING"`(스키마 단위 시험 입력). */
export function titleJLegacy(): Record<string, unknown> {
  const j = titleJ()
  const season1 = j.seasons[0]
  if (season1 === undefined) throw new Error('J에 시즌 1이 없다')
  return {
    cowatchTitleId: j.cowatchTitleId,
    animeId: j.animeId,
    title: j.title,
    seasons: [
      {
        number: 1,
        episodes: season1.episodes.map((episode) => {
          const { links: _links, ...legacy } = episode
          void _links
          return episode.number === 2
            ? {
                ...legacy,
                netflixVideoId: null,
                netflixUrl: null,
                urlStatus: 'MISSING',
              }
            : legacy
        }),
      },
    ],
  }
}

/** T1·T2의 방장 — 고정 방 목의 방장과 겹치지 않는다. */
const T_HOST = {
  userId: '00000000-0000-7000-8000-000000000009',
  nickname: '단',
  nicknameCode: '000909',
}

const J_ANIME: RoomSummary['anime'] = {
  cowatchTitleId: J_ID,
  animeId: 15,
  title: J_TITLE,
  coverAssetUrl: null,
  bannerAssetUrl: null,
}

/** T1·T2 방 제목. */
export const T1_TITLE = '주술 2기 같이 봐요'
export const T2_TITLE = '주술 2기 비번방'

/**
 * T1 — 로비 요약 「주술 2기 같이 봐요」, 공개, J 시즌 2 1~5화, 지금 5101, `provider: "TVING"`. J를 목에 넣어 스냅샷
 * `sync.ott.url`이 TVING 주소가 되게 한다.
 */
export function addRoomT1(
  overrides: Partial<Parameters<typeof addMockRoom>[0]> = {},
): RoomSummary {
  setMockCowatchTitle(titleJ())
  return addMockRoom({
    roomId: 'r_000000000000700080000000000009a1',
    title: T1_TITLE,
    visibility: 'PUBLIC',
    anime: J_ANIME,
    episodeRange: {
      start: { cowatchEpisodeId: 5101, season: 2, episode: 1 },
      end: { cowatchEpisodeId: 5105, season: 2, episode: 5 },
    },
    nowEpisode: { cowatchEpisodeId: 5101, season: 2, episode: 1 },
    host: T_HOST,
    provider: 'TVING',
    ...overrides,
  })
}

/** T2 — T1과 같고 비번방(비밀번호 {@link MOCK_JOIN_CODE}). */
export function addRoomT2(): RoomSummary {
  return addRoomT1({
    roomId: 'r_000000000000700080000000000009a2',
    title: T2_TITLE,
    visibility: 'PRIVATE',
  })
}

export const T2_JOIN_CODE = MOCK_JOIN_CODE
