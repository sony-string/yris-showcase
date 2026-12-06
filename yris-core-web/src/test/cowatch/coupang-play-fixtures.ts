import {
  mockCoupangPlayVideoId,
  mockEpisode,
  mockOttLink,
  setMockCowatchTitle,
  type MockCowatchTitle,
} from '@/mocks/cowatch-catalog'
import { addMockRoom } from '@/mocks/cowatch-rooms'
import type { RoomSummary } from '@/schemas/cowatch'
import { J_ID, titleJ } from './tving-fixtures'

/**
 * 같이보기 쿠팡플레이 지원 시험의 고정 데이터(cowatch-extension#66) — TVING 고정 데이터(`tving-fixtures.ts`)를
 * 본떴다. 작품은 와이어 모양으로 만들어 `setMockCowatchTitle`로 목에 넣고, 방은 `addMockRoom`으로 더한다. 매 시험
 * 뒤 `test/setup.ts`가 둘 다 되돌린다.
 */

/** 쿠팡플레이 시청 주소 — `https://www.coupangplay.com/play/<회차 UUID>/episode`(계약 §2). */
export const coupangPlayUrlOf = (cowatchEpisodeId: number) =>
  `https://www.coupangplay.com/play/${mockCoupangPlayVideoId(cowatchEpisodeId)}/episode`

/**
 * JC — 주술회전(42). J(시즌 1 넷플릭스·TVING, 시즌 2 TVING)에 시즌 2 1~23화(5101~5123) 쿠팡플레이 링크(1,440초)를
 * 더한 상세. 시즌 2는 TVING·쿠팡플레이 둘이다.
 */
export function titleJC(): MockCowatchTitle {
  const j = titleJ()
  return {
    ...j,
    seasons: j.seasons.map((season) =>
      season.number !== 2
        ? season
        : {
            ...season,
            episodes: season.episodes.map((episode) =>
              mockEpisode(
                episode.cowatchEpisodeId,
                episode.number,
                episode.runtimeSec,
                [
                  ...episode.links,
                  mockOttLink(
                    'COUPANG_PLAY',
                    mockCoupangPlayVideoId(episode.cowatchEpisodeId),
                    1_440,
                  ),
                ],
                episode.episodeId,
              ),
            ),
          },
    ),
  }
}

/** JC2 — JC 시즌 2에서 쿠팡플레이 링크만 남긴 상세(쿠팡플레이만). */
export function titleJC2(): MockCowatchTitle {
  const jc = titleJC()
  return {
    ...jc,
    seasons: jc.seasons
      .filter((season) => season.number === 2)
      .map((season) => ({
        ...season,
        episodes: season.episodes.map((episode) =>
          mockEpisode(
            episode.cowatchEpisodeId,
            episode.number,
            episode.runtimeSec,
            episode.links.filter((link) => link.provider === 'COUPANG_PLAY'),
            episode.episodeId,
          ),
        ),
      })),
  }
}

/** C1·C2의 방장 — 고정 방 목·TVING 방의 방장과 겹치지 않는다. */
const C_HOST = {
  userId: '00000000-0000-7000-8000-00000000000c',
  nickname: '쿠',
  nicknameCode: '000912',
}

const J_ANIME: RoomSummary['anime'] = {
  cowatchTitleId: J_ID,
  animeId: 15,
  title: { ko: '주술회전', en: 'Jujutsu Kaisen' },
  coverAssetUrl: null,
  bannerAssetUrl: null,
}

/** C1·C2 방 제목. */
export const C1_TITLE = '주술 2기 쿠팡에서 같이 봐요'
export const C2_TITLE = '주술 2기 쿠팡 비번방'

/**
 * C1 — 로비 요약 「주술 2기 쿠팡에서 같이 봐요」, 공개, JC 시즌 2 1~5화, 지금 5101, `provider: "COUPANG_PLAY"`.
 * JC를 목에 넣어 스냅샷 `sync.ott.url`이 쿠팡플레이 주소가 되게 한다.
 */
export function addRoomC1(
  overrides: Partial<Parameters<typeof addMockRoom>[0]> = {},
): RoomSummary {
  setMockCowatchTitle(titleJC())
  return addMockRoom({
    roomId: 'r_000000000000700080000000000009e1',
    title: C1_TITLE,
    visibility: 'PUBLIC',
    anime: J_ANIME,
    episodeRange: {
      start: { cowatchEpisodeId: 5101, season: 2, episode: 1 },
      end: { cowatchEpisodeId: 5105, season: 2, episode: 5 },
    },
    nowEpisode: { cowatchEpisodeId: 5101, season: 2, episode: 1 },
    host: C_HOST,
    provider: 'COUPANG_PLAY',
    ...overrides,
  })
}

/** C2 — C1과 같고 비번방(비밀번호는 목 공통값). */
export function addRoomC2(): RoomSummary {
  return addRoomC1({
    roomId: 'r_000000000000700080000000000009e2',
    title: C2_TITLE,
    visibility: 'PRIVATE',
  })
}
