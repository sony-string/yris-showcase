import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { z } from 'zod'
import { currentMockAccountId } from '@/mocks/session-state'
import {
  COUPANG_PLAY_JJK,
  TVING_BUNDLE_CODE,
  fakeCoupangPlayCollected,
  fakeTvingCollected,
  netflixShow,
  netflixVideosOf,
} from '@/mocks/netflix-extension'
import { TMDB_IMAGE_FIXTURES } from '@/mocks/tmdb-image-fixtures'
import {
  NETFLIX_ID_MAX,
  collectedTitleSchema,
  coupangPlayTitleIdSchema,
  coupangPlayVideoIdSchema,
  tvingBundleCodeSchema,
  tvingMovieIdSchema,
  tvingTitleIdSchema,
  tvingVersionSchema,
  tvingVideoIdSchema,
} from '@/schemas/netflix-extension'
import type { CollectedTitle } from '@/schemas/netflix-extension'
import type {
  CoupangPlayPreview,
  CowatchEpisode,
  CowatchHistoryRow,
  CowatchTitle,
  CowatchTitleRow,
  EpisodeLink,
  OttStatus,
  OttTitle,
  TitleKind,
  TmdbBackdrop,
  TmdbPreviewEpisode,
  TvingPreview,
} from '@/schemas/cowatch-titles'

/**
 * 같이보기 작품·회차 수집 목 — 32개 경로 전부(SPEC-FDH-230-web §3.6).
 *
 * **서버(SPEC-FDH-230-api)의 동작을 메모리로 흉내 낸다.** 쓰기는 목 상태를 실제로 고쳐 dev 서버에서
 * 추가 → 끼우기 → 연결 → 공개가 한 흐름으로 이어진다. 오류·대기 같은 가지는 테스트가
 * `server.use()`로 덮거나, `patchCowatchTitleMock()`으로 출발 상태를 바꿔 만든다.
 *
 * 넷플릭스는 부르지 않는다(SD-28). 넷플릭스 올리기 목은 본문의 `collected`·`manualChecks`로 끼우기·
 * 다시 수집을 흉내 내고, 넷플릭스 판정(영화·제공 안 됨·소속)은 가짜 확장(`netflix-extension.ts`)이
 * 한다. 넷플릭스 픽스처도 그 파일에 있다 — 여기서는 시작 상태의 자동 링크를 만들 때만 읽는다.
 *
 * 픽스처 값은 SPEC-FDH-230-api §1 예시와 같다 — 프리렌: 작품 12 · TMDB 209867 · 공개 중 · 38화
 * (회차 501~538, 넷플릭스 회차 ID = 81700000 + 화) · 넷플릭스 81726714(Wikidata) · 우리 작품 3
 * (회차 4103~4140). 25화(525)는 사라짐(81700025), 26화(526)는 링크 빔이라 `linkCount` 36.
 * 목 넷플릭스 목록은 고정이라 81700025가 목록에 그대로 있다 — 다시 수집하면 25화가 돌아온다.
 *
 * 영화(SD-32): 작품 40 = 벼랑 위의 포뇨(`MOVIE`, TMDB 12429, 회차 601 하나, 100분 → 6,120초,
 * Wikidata 짝 70106454). 후보 「포뇨」는 TV·영화를 섞어 준다(같은 TMDB 번호 12429의 TV 행이 있다).
 * TMDB 배경(#27)은 작품마다 셋(첫 장 3840×2160)이고, `https://image.tmdb.org/t/p/*`도 가로채 작은 JPEG
 * 픽스처를 준다 — dev·테스트 모두 실제 TMDB를 부르지 않는다.
 *
 * 시즌·화 번호(SD-35~SD-38, yris-admin-api#44): 약사의 혼잣말(작품 15, TMDB 220542)은 TMDB 실측처럼 2기를
 * 1시즌에 이어 센다(1x1~48). 에피소드 그룹은 「Seasons」(24·24)·「Cours」(12화씩 넷)·특별편이 섞인
 * 못 쓰는 그룹 하나다. 프리렌은 그룹 「Seasons」(28·10) 하나. 다시 받기·그룹 정하기는 TMDB 원래 번호로
 * 대조하고, 자동 번호가 다른 회차와 겹치면 아무것도 바꾸지 않고 409다.
 *
 * 산식(검증 순서, 빈 칸·사라짐·돌아옴, 제목 다름, 이력 `detail`)은 admin-api
 * `feat/fdh-265-cowatch-collect-api`(`CowatchCollectService`·`CowatchTitleWriter`·`NetflixMerge`)에
 * 맞췄다(PR #32 cba9e8b 기준). 서버가 빈 후보 이름·넷플릭스 작품명을 채우는 규칙(SPEC §2)은 픽스처
 * 이름이 늘 있어 목에 그 갈래가 없다. TODO(FDH-265): PR #32가 머지되면 머지된 판과 한 번 더 대조하고
 * 목은 계약 예시로 남긴다.
 */

const MAX_COVER_BYTES = 5 * 1024 * 1024
const COVER_TYPES = ['image/jpeg', 'image/png', 'image/webp']
const ASSET_BASE = 'https://asset.yris.live/'

/** 이력 `coverAssetKey`·`bannerAssetKey`는 URL이 아니라 저장소 키다(서버 `cover_asset_key`·`banner_asset_key`). */
function assetKeyOf(url: string | null): string | null {
  return url?.startsWith(ASSET_BASE) ? url.slice(ASSET_BASE.length) : url
}

function problem(
  status: number,
  type: string,
  detail: string,
  extra: Record<string, unknown> = {},
) {
  // `detail`은 진단용 영문이다 — 화면은 이것을 그리지 않는다(web §3.4).
  return HttpResponse.json(
    { type, title: type, status, detail, ...extra },
    { status },
  )
}

function actor(): string {
  return currentMockAccountId() ?? 'admin-example'
}

function now(): string {
  return new Date().toISOString()
}

/* ─────────────── TMDB·넷플릭스·우리 작품 «바깥» 카탈로그 ─────────────── */

interface MockTmdbShow {
  tmdbId: number
  /** TMDB 종류 — 같은 번호도 TV와 영화는 다른 작품이다. 영화는 회차 하나(시즌 1·1화)다. */
  kind: TitleKind
  /** 후보 섞기 순서(서버: popularity 내림차순, 같으면 TV 먼저). */
  popularity: number
  titleKo: string
  titleEn: string
  originalTitle: string
  /** TV는 첫 방영일, 영화는 개봉일. */
  firstAirDate: string
  /** 시즌별 방영 회차 수(시즌 0 특별편은 따로 센다). 영화는 `[1]`. */
  seasons: number[]
  specialsSkipped: number
  upcomingSkipped: number
  /** 이 회차들은 TMDB에 분이 없다(통산 번호). */
  runtimeMissing?: number[]
  runtimeMin: number
  netflixTitleIds: number[]
}

const TMDB_SHOWS: MockTmdbShow[] = [
  {
    tmdbId: 209867,
    kind: 'TV',
    popularity: 80.2,
    titleKo: '장송의 프리렌',
    titleEn: "Frieren: Beyond Journey's End",
    originalTitle: '葬送のフリーレン',
    firstAirDate: '2023-09-29',
    seasons: [28, 10],
    specialsSkipped: 26,
    upcomingSkipped: 0,
    runtimeMin: 26,
    netflixTitleIds: [81726714],
  },
  {
    tmdbId: 220542,
    kind: 'TV',
    popularity: 60.5,
    titleKo: '약사의 혼잣말',
    titleEn: 'The Apothecary Diaries',
    originalTitle: '薬屋のひとりごと',
    firstAirDate: '2023-10-22',
    // TMDB는 2기를 1시즌 25~48화로 이어 센다(SD-35 근거) — 시즌을 나누려면 에피소드 그룹을 고른다.
    seasons: [48],
    specialsSkipped: 0,
    upcomingSkipped: 0,
    runtimeMin: 24,
    netflixTitleIds: [81735473],
  },
  {
    tmdbId: 126485,
    kind: 'TV',
    popularity: 20.1,
    titleKo: '코타로는 1인 가구',
    titleEn: 'Kotaro Lives Alone',
    originalTitle: 'コタローは1人暮らし',
    firstAirDate: '2022-03-10',
    seasons: [10],
    specialsSkipped: 0,
    upcomingSkipped: 0,
    runtimeMin: 24,
    netflixTitleIds: [81275353],
  },
  {
    tmdbId: 237150,
    kind: 'TV',
    popularity: 30.4,
    titleKo: '전생 귀족, 감정 스킬로 성공하다',
    titleEn: 'As a Reincarnated Aristocrat, I’ll Use My Appraisal Skill',
    originalTitle: '転生貴族、鑑定スキルで成り上がる',
    firstAirDate: '2024-04-07',
    seasons: [24],
    specialsSkipped: 0,
    upcomingSkipped: 1,
    runtimeMin: 23,
    netflixTitleIds: [],
  },
  {
    tmdbId: 67891,
    kind: 'TV',
    popularity: 25.3,
    titleKo: '리틀 위치 아카데미아',
    titleEn: 'Little Witch Academia',
    originalTitle: 'リトルウィッチアカデミア',
    firstAirDate: '2017-01-09',
    seasons: [25],
    specialsSkipped: 2,
    upcomingSkipped: 0,
    runtimeMin: 24,
    netflixTitleIds: [80156387],
  },
  {
    tmdbId: 229110,
    kind: 'TV',
    popularity: 15.7,
    titleKo: '귀환자의 마법은 특별해야 합니다',
    titleEn: "A Returner's Magic Should Be Special",
    originalTitle: '귀환자의 마법은 특별해야 합니다',
    firstAirDate: '2023-10-01',
    seasons: [12],
    specialsSkipped: 0,
    upcomingSkipped: 0,
    runtimeMin: 23,
    netflixTitleIds: [81653371],
  },
  // 영화(SD-32) — 회차 하나(시즌 1·1화), 100분 → 6,120초. Wikidata 짝은 영화 속성(P4947)에서 온다.
  {
    tmdbId: 12429,
    kind: 'MOVIE',
    popularity: 9.8,
    titleKo: '벼랑 위의 포뇨',
    titleEn: 'Ponyo',
    originalTitle: '崖の上のポニョ',
    firstAirDate: '2008-07-19',
    seasons: [1],
    specialsSkipped: 0,
    upcomingSkipped: 0,
    runtimeMin: 100,
    netflixTitleIds: [70106454],
  },
  // 같은 TMDB 번호 12429의 TV 작품 — 종류가 다르면 다른 작품이다(후보 「포뇨」가 TV·영화를 섞는다).
  {
    tmdbId: 12429,
    kind: 'TV',
    popularity: 3.1,
    titleKo: '포뇨와 바다 친구들',
    titleEn: 'Ponyo and Sea Friends',
    originalTitle: 'ポニョと海のなかまたち',
    firstAirDate: '2009-04-05',
    seasons: [6],
    specialsSkipped: 0,
    upcomingSkipped: 0,
    runtimeMin: 12,
    netflixTitleIds: [],
  },
  // TVING 시험 장면(SPEC-FDH-409-admin §4) — 1기 24화·2기 23화, 24분 → 1,560초. 기본 목록에는 없고
  // `addTvingSceneMock()`이 작품 17로 더한다.
  {
    tmdbId: 95479,
    kind: 'TV',
    popularity: 70.2,
    titleKo: '주술회전',
    titleEn: 'Jujutsu Kaisen',
    originalTitle: '呪術廻戦',
    firstAirDate: '2020-10-03',
    seasons: [24, 23],
    specialsSkipped: 0,
    upcomingSkipped: 0,
    runtimeMin: 24,
    netflixTitleIds: [81234500],
  },
]

/** 종류와 TMDB 번호로 찾는다 — 같은 번호의 TV·영화가 함께 있다. */
function findTmdbShow(tmdbId: number, kind: string): MockTmdbShow | undefined {
  return TMDB_SHOWS.find(
    (candidate) => candidate.tmdbId === tmdbId && candidate.kind === kind,
  )
}

/**
 * TMDB 에피소드 그룹(#28·#29, SD-35) — 본편 묶음마다 담은 회차 수를 TMDB 순서(통산)로 앞에서부터 채운다.
 * 그룹에 없는 뒤 회차는 앞 회차 시즌에 이어 붙는다(LD-18). 못 쓰는 그룹은 사유만 있다.
 */
interface MockEpisodeGroup {
  groupId: string
  name: string
  type: number
  parts: number[]
  unusableReason?: string
}

const TMDB_EPISODE_GROUPS: Record<number, MockEpisodeGroup[]> = {
  // 2026-10-12 TMDB 실측 「Seasons」(특별편 묶음은 빼고 1시즌 28화·2시즌 10화).
  209867: [
    {
      groupId: '679231eba8ce3489ceb57efc',
      name: 'Seasons',
      type: 6,
      parts: [28, 10],
    },
  ],
  220542: [
    {
      groupId: '65f2c1a0b3e4d5f6a7b8c901',
      name: 'Seasons',
      type: 6,
      parts: [24, 24],
    },
    {
      groupId: '65f2c1a0b3e4d5f6a7b8c902',
      name: 'Cours',
      type: 5,
      parts: [12, 12, 12, 12],
    },
    {
      groupId: '65f2c1a0b3e4d5f6a7b8c903',
      name: 'Specials + Episodes',
      type: 1,
      parts: [],
      unusableReason: 'MIXED_SPECIALS',
    },
  ],
}

function episodeGroupsOf(tmdbId: number): MockEpisodeGroup[] {
  return TMDB_EPISODE_GROUPS[tmdbId] ?? []
}

/** 우리 작품의 회차(core `episode`). 3 = 프리렌(1기 28화·2기 10화, 회차 4103~4140). */
interface MockAnimeEpisode {
  episodeId: number
  absoluteNumber: number
  seasonNumber: number
  episodeNumber: number
}

/** 이 번호보다 큰 우리 작품은 없다고 친다 — `anime-not-found` 가지를 dev 에서도 볼 수 있다. */
const MAX_MOCK_ANIME_ID = 100_000

function animeEpisodesOf(animeId: number): MockAnimeEpisode[] {
  if (animeId === 3) {
    return Array.from({ length: 38 }, (_, index) => ({
      episodeId: 4103 + index,
      absoluteNumber: index + 1,
      seasonNumber: index < 28 ? 1 : 2,
      episodeNumber: index < 28 ? index + 1 : index - 27,
    }))
  }
  // 그 밖의 우리 작품은 12화짜리로 친다 — 대시보드 목의 작품 번호 어느 것을 골라도 연결안이 선다.
  return Array.from({ length: 12 }, (_, index) => ({
    episodeId: animeId * 1000 + index + 1,
    absoluteNumber: index + 1,
    seasonNumber: 1,
    episodeNumber: index + 1,
  }))
}

function registrationTmdbIdOf(animeId: number): number | null {
  return animeId === 3 ? 209867 : null
}

/* ─────────────── 목 상태 ─────────────── */

/** TVING 링크 한 줄(SPEC-FDH-409-admin §3.3) — 사라진 링크도 종류(`linkSource`)를 목 안에만 둔다. */
interface MockTvingLink {
  videoId: string | null
  /** 출처 TVING 작품 코드. */
  titleId: string
  linkSource: 'AUTO' | 'MANUAL'
  goneVideoId: string | null
  runtimeSec: number | null
  openingSec: [number, number] | null
  recapSec: [number, number] | null
}

/** 쿠팡플레이 링크 한 줄 — TVING 링크와 같은 꼴, 구간 칸은 없다(cowatch-extension#66). */
interface MockCoupangPlayLink {
  videoId: string | null
  /** 출처 쿠팡플레이 작품 ID. */
  titleId: string
  linkSource: 'AUTO' | 'MANUAL'
  goneVideoId: string | null
  runtimeSec: number | null
}

/**
 * 목 상태의 회차 — 넷플릭스 칸은 옛 칸 그대로, TVING·쿠팡플레이 링크는 따로 둔다. 와이어 `links`는
 * `toDetail`이 만든다. 쿠팡플레이 칸은 없으면 링크 없음이다(옛 테스트가 만든 회차).
 */
export type MockEpisode = Omit<CowatchEpisode, 'links'> & {
  tving: MockTvingLink | null
  coupangPlay?: MockCoupangPlayLink | null
}

/** 붙은 쿠팡플레이 작품 — 붙인 순서가 배열 순서다. 판·묶음이 없다. 제목은 저장하지 않는다(NFR-3). */
interface MockCoupangPlayAttached {
  coupangPlayTitleId: string
  startCowatchEpisodeId: number | null
  titleMismatch: boolean
  leftoverVideoIds: string[]
}

/**
 * 붙은 TVING 작품 — 붙인 순서가 배열 순서다(`attach_order`). 제목은 저장하지 않는다(NFR-3). 영화 작품은
 * 첫 직접 넣기(T6)가 영화 코드로 만든 행 하나뿐이다(`foundBy` `MANUAL`, SD-40).
 */
interface MockTvingAttached {
  tvingTitleId: string
  foundBy: 'SEARCH' | 'MANUAL'
  version: 'SUB' | 'DUB'
  bundleCode: string | null
  startCowatchEpisodeId: number | null
  titleMismatch: boolean
  leftoverVideoIds: string[]
}

/** 작품×OTT 상태 행의 실패(SD-14) — OTT마다 따로 남고 서로 지우지 않는다. */
interface MockOttError {
  code: string
  message: string
  at: string
}

interface MockAttached {
  netflixTitleId: number
  foundBy: string
  titleMismatch: boolean
  leftoverVideoIds: number[]
}

export interface MockCowatchTitle {
  cowatchTitleId: number
  tmdbId: number
  kind: TitleKind
  titleKo: string | null
  titleEn: string | null
  coverAssetUrl: string | null
  bannerAssetUrl: string | null
  published: boolean
  /** 정기 갱신(SD-40) — 작품 추가 때 거짓, #33만 바꾼다. */
  autoRefresh: boolean
  upcomingSkipped: number
  createdAt: string
  lastCollectedAt: string
  lastCollectedBy: string
  /**
   * 작품 칸 실패 — TMDB 단계만 쓴다(SPEC-FDH-409-admin §5.4). 테스트가 옛 모양(`stage` `NETFLIX`)으로
   * 넣으면 넷플릭스 상태 행 실패로 읽는다(`netflixErrorOf`).
   */
  lastError: { stage: string; code: string; message: string } | null
  netflixTitles: MockAttached[]
  tvingTitles: MockTvingAttached[]
  /** 붙은 쿠팡플레이 작품. 없으면 붙은 작품 없음이다(옛 테스트가 만든 작품). */
  coupangPlayTitles?: MockCoupangPlayAttached[]
  /** 작품×OTT 상태 행의 실패와 마지막 성공(LD-12). 쿠팡플레이 칸은 없으면 null이다. */
  ottErrors: {
    NETFLIX: MockOttError | null
    TVING: MockOttError | null
    COUPANG_PLAY?: MockOttError | null
  }
  ottCollectedAt: {
    NETFLIX: string | null
    TVING: string | null
    COUPANG_PLAY?: string | null
  }
  anime: { animeId: number; registrationTmdbId: number | null } | null
  tmdbEpisodeGroup: { groupId: string; name: string } | null
  episodes: MockEpisode[]
}

function runtimeOf(minutes: number | null) {
  return minutes !== null && minutes > 0
    ? { runtimeSec: (minutes + 2) * 60, runtimeSource: 'TMDB' }
    : { runtimeSec: null, runtimeSource: null }
}

function airDateOf(show: MockTmdbShow, cumulative: number): string {
  const first = new Date(`${show.firstAirDate}T00:00:00Z`)
  first.setUTCDate(first.getUTCDate() + (cumulative - 1) * 7)
  return first.toISOString().slice(0, 10)
}

function tmdbEpisodesOf(show: MockTmdbShow): TmdbPreviewEpisode[] {
  // 영화는 회차 하나(시즌 1·1화) — 제목은 영화 제목, 방영일은 개봉일이다(api §5.2 8항).
  if (show.kind === 'MOVIE') {
    return [
      {
        cumulativeNumber: 1,
        seasonNumber: 1,
        episodeNumber: 1,
        titleKo: show.titleKo,
        titleEn: show.titleEn,
        airDate: show.firstAirDate,
        tmdbRuntimeMin: show.runtimeMin,
        runtimeSec: runtimeOf(show.runtimeMin).runtimeSec,
      },
    ]
  }
  const episodes: TmdbPreviewEpisode[] = []
  let cumulative = 0
  show.seasons.forEach((count, seasonIndex) => {
    for (let number = 1; number <= count; number += 1) {
      cumulative += 1
      const minutes = show.runtimeMissing?.includes(cumulative)
        ? null
        : show.runtimeMin
      episodes.push({
        cumulativeNumber: cumulative,
        seasonNumber: seasonIndex + 1,
        episodeNumber: number,
        titleKo: `${show.titleKo} ${cumulative}화`,
        titleEn: `Episode ${cumulative}`,
        airDate: airDateOf(show, cumulative),
        tmdbRuntimeMin: minutes,
        runtimeSec: runtimeOf(minutes).runtimeSec,
      })
    }
  })
  return episodes
}

function emptyEpisode(
  cowatchEpisodeId: number,
  preview: TmdbPreviewEpisode,
): MockEpisode {
  return {
    ...preview,
    cowatchEpisodeId,
    // 새 TMDB 회차는 자동 번호를 따르고, TMDB 원래 번호를 대조 키로 남긴다(LD-16).
    numberSource: 'TMDB',
    autoSeasonNumber: preview.seasonNumber,
    autoEpisodeNumber: preview.episodeNumber,
    tmdbSeasonNumber: preview.seasonNumber,
    tmdbEpisodeNumber: preview.episodeNumber,
    manuallyAdded: false,
    runtimeSource: runtimeOf(preview.tmdbRuntimeMin).runtimeSource,
    netflixVideoId: null,
    netflixTitleId: null,
    linkSource: null,
    goneVideoId: null,
    tmdbMissing: false,
    episodeId: null,
    tving: null,
  }
}

/** 새 작품의 OTT 칸 — 붙은 TVING 작품·상태 행 없음. */
function emptyOttState(): Pick<
  MockCowatchTitle,
  'tvingTitles' | 'coupangPlayTitles' | 'ottErrors' | 'ottCollectedAt'
> {
  return {
    tvingTitles: [],
    coupangPlayTitles: [],
    ottErrors: { NETFLIX: null, TVING: null, COUPANG_PLAY: null },
    ottCollectedAt: { NETFLIX: null, TVING: null, COUPANG_PLAY: null },
  }
}

function tmdbShow(tmdbId: number, kind: TitleKind = 'TV'): MockTmdbShow {
  const show = findTmdbShow(tmdbId, kind)
  if (!show) throw new Error(`목 TMDB 작품이 없다: ${kind} ${tmdbId}`)
  return show
}

/** 그 TMDB 작품의 회차를 전부 그 넷플릭스 작품으로 자동 링크한 상태로 만든다. */
function seedTitle(options: {
  cowatchTitleId: number
  tmdbId: number
  kind?: TitleKind
  firstEpisodeId: number
  createdAt: string
  published?: boolean
  autoRefresh?: boolean
  netflix?: { netflixTitleId: number; foundBy: string }
  anime?: { animeId: number; firstEpisodeId: number }
  lastError?: MockCowatchTitle['lastError']
}): MockCowatchTitle {
  const show = tmdbShow(options.tmdbId, options.kind)
  const videos = options.netflix
    ? netflixVideosOf(netflixShow(options.netflix.netflixTitleId))
    : []
  const episodes = tmdbEpisodesOf(show).map((preview, index) => {
    const episode = emptyEpisode(options.firstEpisodeId + index, preview)
    const video = videos[index]
    if (options.netflix && video) {
      episode.netflixVideoId = video.netflixVideoId
      episode.netflixTitleId = options.netflix.netflixTitleId
      episode.linkSource = 'AUTO'
    }
    if (options.anime) episode.episodeId = options.anime.firstEpisodeId + index
    return episode
  })
  return {
    cowatchTitleId: options.cowatchTitleId,
    tmdbId: show.tmdbId,
    kind: show.kind,
    titleKo: show.titleKo,
    titleEn: show.titleEn,
    coverAssetUrl: null,
    bannerAssetUrl: null,
    published: options.published ?? false,
    autoRefresh: options.autoRefresh ?? false,
    upcomingSkipped: show.upcomingSkipped,
    createdAt: options.createdAt,
    lastCollectedAt: options.createdAt,
    lastCollectedBy: 'admin-example',
    lastError: options.lastError ?? null,
    netflixTitles: options.netflix
      ? [
          {
            netflixTitleId: options.netflix.netflixTitleId,
            foundBy: options.netflix.foundBy,
            titleMismatch: false,
            leftoverVideoIds: [],
          },
        ]
      : [],
    anime: options.anime
      ? {
          animeId: options.anime.animeId,
          registrationTmdbId: registrationTmdbIdOf(options.anime.animeId),
        }
      : null,
    tmdbEpisodeGroup: null,
    episodes,
    ...emptyOttState(),
  }
}

function createTitles(): MockCowatchTitle[] {
  const frieren = seedTitle({
    cowatchTitleId: 12,
    tmdbId: 209867,
    firstEpisodeId: 501,
    createdAt: '2026-09-20T02:00:00Z',
    published: true,
    // 정기 갱신은 프리렌·약사의 혼잣말만 켰다(web §3.6).
    autoRefresh: true,
    netflix: { netflixTitleId: 81726714, foundBy: 'WIKIDATA' },
    anime: { animeId: 3, firstEpisodeId: 4103 },
  })
  frieren.lastCollectedAt = '2026-09-28T09:00:00Z'
  // 25화는 넷플릭스에서 사라졌고(출처는 남는다), 26화는 링크가 비었다 — 그래서 36 / 38.
  const gone = frieren.episodes[24]
  gone.goneVideoId = gone.netflixVideoId
  gone.netflixVideoId = null
  gone.linkSource = null
  const empty = frieren.episodes[25]
  empty.netflixVideoId = null
  empty.netflixTitleId = null
  empty.linkSource = null

  return [
    frieren,
    seedTitle({
      cowatchTitleId: 13,
      tmdbId: 126485,
      firstEpisodeId: 701,
      createdAt: '2026-09-22T05:00:00Z',
      netflix: { netflixTitleId: 81275353, foundBy: 'WIKIDATA' },
    }),
    seedTitle({
      cowatchTitleId: 9,
      tmdbId: 67891,
      firstEpisodeId: 901,
      createdAt: '2026-09-24T05:00:00Z',
      netflix: { netflixTitleId: 80156387, foundBy: 'WIKIDATA' },
      lastError: {
        stage: 'NETFLIX',
        code: 'netflix-changed',
        message: 'page cache marker not found',
      },
    }),
    seedTitle({
      cowatchTitleId: 14,
      tmdbId: 237150,
      firstEpisodeId: 801,
      createdAt: '2026-09-26T05:00:00Z',
      netflix: { netflixTitleId: 81769856, foundBy: 'MANUAL' },
    }),
    // 약사의 혼잣말은 ①만 저장했다 — 링크 0, 미연결, 비공개.
    seedTitle({
      cowatchTitleId: 15,
      tmdbId: 220542,
      firstEpisodeId: 1001,
      createdAt: '2026-09-29T05:00:00Z',
      autoRefresh: true,
    }),
    // 영화 포뇨는 ①만 저장했다 — 회차 601 하나, 넷플릭스 미연결(짝 70106454), 비공개.
    seedTitle({
      cowatchTitleId: 40,
      tmdbId: 12429,
      kind: 'MOVIE',
      firstEpisodeId: 601,
      createdAt: '2026-09-18T05:00:00Z',
    }),
  ]
}

function createHistory(): CowatchHistoryRow[] {
  return [
    {
      id: 905,
      createdAt: '2026-09-29T05:00:00Z',
      actorName: 'admin-example',
      action: 'cowatch_title.create',
      cowatchTitleId: 15,
      targetLabel: '약사의 혼잣말',
      detail: {
        tmdbId: 220542,
        episodeCount: 48,
        upcomingSkipped: 0,
        specialsSkipped: 0,
      },
    },
    {
      id: 904,
      createdAt: '2026-09-28T09:00:00Z',
      actorName: 'admin-example',
      action: 'cowatch_title.netflix_refresh',
      cowatchTitleId: 12,
      targetLabel: '장송의 프리렌',
      detail: {
        linked: 0,
        gone: [25],
        returned: [],
        leftover: 0,
        inUseSkipped: 0,
      },
    },
    {
      id: 903,
      createdAt: '2026-09-27T09:00:00Z',
      actorName: 'admin-b',
      action: 'cowatch_title.netflix_refresh',
      cowatchTitleId: 9,
      targetLabel: '리틀 위치 아카데미아',
      detail: {
        outcome: 'FAILED',
        stage: 'NETFLIX',
        code: 'netflix-changed',
        netflixTitleId: 80156387,
      },
    },
    {
      id: 902,
      createdAt: '2026-09-25T03:00:00Z',
      actorName: 'admin-example',
      action: 'cowatch_title.create',
      cowatchTitleId: null,
      targetLabel: 'TMDB 229110',
      detail: {
        outcome: 'FAILED',
        stage: 'TMDB',
        code: 'tmdb-unavailable',
        tmdbId: 229110,
      },
    },
    {
      id: 901,
      createdAt: '2026-09-21T03:00:00Z',
      actorName: 'admin-example',
      action: 'cowatch_title.runtime_update',
      cowatchTitleId: 12,
      targetLabel: '장송의 프리렌',
      detail: {
        cowatchEpisodeId: 501,
        cumulativeNumber: 1,
        from: { runtimeSec: 1680, runtimeSource: 'TMDB' },
        to: { runtimeSec: 1700, runtimeSource: 'MANUAL' },
      },
    },
  ]
}

let titles = createTitles()
let history = createHistory()
let nextTitleId = 100
let nextEpisodeId = 3001
let nextHistoryId = 1000
let coverRevision = 0

/** 테스트마다 출발 상태를 되돌린다. */
export function resetCowatchTitleMocks(): void {
  titles = createTitles()
  history = createHistory()
  nextTitleId = 100
  nextEpisodeId = 3001
  nextHistoryId = 1000
  coverRevision = 0
}

/** 테스트가 출발 상태를 바꾼다 — 목 상태를 직접 고치므로 이어지는 쓰기 목도 그 상태를 본다. */
export function patchCowatchTitleMock(
  cowatchTitleId: number,
  patch: (title: MockCowatchTitle) => void,
): void {
  const title = titles.find((row) => row.cowatchTitleId === cowatchTitleId)
  if (!title) throw new Error(`목 같이보기 작품이 없다: ${cowatchTitleId}`)
  patch(title)
}

/** 목 상태 그대로의 작품 조회 응답 — 테스트가 덮어쓴 응답의 바탕으로 쓴다. */
export function cowatchTitleMockResponse(cowatchTitleId: number): CowatchTitle {
  const title = titles.find((row) => row.cowatchTitleId === cowatchTitleId)
  if (!title) throw new Error(`목 같이보기 작품이 없다: ${cowatchTitleId}`)
  return toDetail(title)
}

/** 이력 목을 통째로 바꾼다(최신이 앞). */
export function setCowatchHistoryMock(rows: CowatchHistoryRow[]): void {
  history = rows
}

/**
 * 기본 작품 목록(6작품) 밖에서 더하는 공개 작품 — 봇 방 목(FDH-307, `cowatch-bot-handlers.ts`)이
 * 봇의 작품(진격의 거인 등)으로 쓴다. 모든 회차가 넷플릭스에 링크돼 있다. TMDB 후보 목록에는 넣지 않아
 * 작품 추가 흐름과 섞이지 않는다.
 */
export interface ExtraCowatchTitleSpec {
  cowatchTitleId: number
  tmdbId: number
  titleKo: string
  titleEn: string
  firstAirDate: string
  /** 시즌별 회차 수. */
  seasons: number[]
  /** TMDB 분 — 러닝타임은 +2분(`runtimeOf`). */
  runtimeMin: number
  firstEpisodeId: number
  netflixTitleId: number
  firstVideoId: number
  createdAt: string
  /** 통산 번호 → 회차 제목. 없으면 「{작품} {n}화」. */
  episodeTitles?: Record<number, string>
}

function extraTitle(spec: ExtraCowatchTitleSpec): MockCowatchTitle {
  const episodes: MockEpisode[] = []
  let cumulative = 0
  spec.seasons.forEach((count, seasonIndex) => {
    for (let number = 1; number <= count; number += 1) {
      cumulative += 1
      const preview: TmdbPreviewEpisode = {
        cumulativeNumber: cumulative,
        seasonNumber: seasonIndex + 1,
        episodeNumber: number,
        titleKo:
          spec.episodeTitles?.[cumulative] ?? `${spec.titleKo} ${cumulative}화`,
        titleEn: `Episode ${cumulative}`,
        airDate: spec.firstAirDate,
        tmdbRuntimeMin: spec.runtimeMin,
        runtimeSec: runtimeOf(spec.runtimeMin).runtimeSec,
      }
      const episode = emptyEpisode(
        spec.firstEpisodeId + cumulative - 1,
        preview,
      )
      episode.netflixVideoId = spec.firstVideoId + cumulative - 1
      episode.netflixTitleId = spec.netflixTitleId
      episode.linkSource = 'AUTO'
      episodes.push(episode)
    }
  })
  return {
    cowatchTitleId: spec.cowatchTitleId,
    tmdbId: spec.tmdbId,
    kind: 'TV',
    titleKo: spec.titleKo,
    titleEn: spec.titleEn,
    coverAssetUrl: null,
    bannerAssetUrl: null,
    published: true,
    autoRefresh: false,
    upcomingSkipped: 0,
    createdAt: spec.createdAt,
    lastCollectedAt: spec.createdAt,
    lastCollectedBy: 'admin-example',
    lastError: null,
    netflixTitles: [
      {
        netflixTitleId: spec.netflixTitleId,
        foundBy: 'WIKIDATA',
        titleMismatch: false,
        leftoverVideoIds: [],
      },
    ],
    anime: null,
    tmdbEpisodeGroup: null,
    episodes,
    ...emptyOttState(),
  }
}

/** 작품을 더한다(같은 번호가 있으면 바꾼다). `resetCowatchTitleMocks()`가 다시 지운다. */
export function addCowatchTitleMocks(
  specs: readonly ExtraCowatchTitleSpec[],
): void {
  for (const spec of specs) {
    const next = extraTitle(spec)
    const index = titles.findIndex(
      (row) => row.cowatchTitleId === spec.cowatchTitleId,
    )
    if (index >= 0) titles[index] = next
    else titles.push(next)
  }
}

/* ─────────────── 계산 (api §3.3) ─────────────── */

function hasLink(episode: MockEpisode) {
  return episode.netflixVideoId !== null
}

function hasTvingLink(episode: MockEpisode) {
  return episode.tving !== null && episode.tving.videoId !== null
}

function hasCoupangPlayLink(episode: MockEpisode) {
  return episode.coupangPlay != null && episode.coupangPlay.videoId !== null
}

/** 붙은 쿠팡플레이 작품 — 칸이 없는 옛 목 작품은 빈 목록이다. */
function coupangPlayTitlesOf(title: MockCowatchTitle) {
  title.coupangPlayTitles ??= []
  return title.coupangPlayTitles
}

/**
 * 쿠팡플레이 영화 직접 넣기(계약서 §14, admin-api `setMovieLink`와 같은 순서) — 다른 영화 UUID가 붙음 422
 * `OTHER_TITLE` → 칸에 다른 ID 409 → 다른 같이보기 작품이 씀 409. 붙은 행이 없으면 영화 UUID로 만들고
 * (`coupang_play_attach`) 직접 링크를 넣는다(`link_set`). 영화는 재생 UUID = 작품 UUID다.
 */
function setMovieCoupangPlayLink(
  title: MockCowatchTitle,
  episode: MockEpisode,
  body: {
    videoId: string
    runtimeSec: number | null
    extensionVersion: string
  },
) {
  const attachedTitles = coupangPlayTitlesOf(title)
  const attached = attachedTitles.find(
    (row) => row.coupangPlayTitleId === body.videoId,
  )
  if (attachedTitles.length > 0 && !attached) {
    return coupangPlayInputRejected('OTHER_TITLE', null)
  }
  const current = episode.coupangPlay ?? null
  if (current !== null && current.videoId === body.videoId) {
    if (current.linkSource === 'MANUAL') return write(title)
  } else if (
    (current !== null && current.videoId !== null) ||
    title.episodes.some(
      (row) => row !== episode && row.coupangPlay?.videoId === body.videoId,
    ) ||
    otherTitlesUsingCoupangPlay(title, body.videoId)
  ) {
    return coupangPlayEpisodeInUse()
  }
  const collector = collectorOf(body.extensionVersion)
  if (!attached) {
    title.coupangPlayTitles = [
      {
        coupangPlayTitleId: body.videoId,
        startCowatchEpisodeId: null,
        titleMismatch: false,
        leftoverVideoIds: [],
      },
    ]
    recordFor(title, 'cowatch_title.coupang_play_attach', {
      coupangPlayTitleId: body.videoId,
      startCowatchEpisodeId: null,
      titleMismatch: false,
      // 링크는 뒤 link_set 줄이 남긴다 — 끼우기로 이은 회차는 없다(백엔드와 같음).
      linked: 0,
      gone: [],
      returned: [],
      leftover: 0,
      inUseSkipped: 0,
      ...collector,
    })
  }
  episode.coupangPlay = {
    videoId: body.videoId,
    titleId: body.videoId,
    linkSource: 'MANUAL',
    goneVideoId: null,
    runtimeSec: body.runtimeSec,
  }
  recordFor(title, 'cowatch_title.link_set', {
    cowatchEpisodeId: episode.cowatchEpisodeId,
    cumulativeNumber: episode.cumulativeNumber,
    from: {
      videoId: current?.videoId ?? null,
      linkSource: current?.videoId == null ? null : current.linkSource,
    },
    to: { videoId: body.videoId, linkSource: 'MANUAL' },
    provider: 'COUPANG_PLAY',
    ...collector,
  })
  return write(title)
}

/**
 * 넷플릭스 상태 행의 실패 — 옛 모양(작품 칸 `stage` `NETFLIX`, 테스트·시작 상태)도 여기로 읽는다.
 * 작품 칸 실패는 TMDB만 남는다(SPEC-FDH-409-admin §3.3 옛 `lastError`).
 */
function netflixErrorOf(title: MockCowatchTitle): MockOttError | null {
  if (title.ottErrors.NETFLIX !== null) return title.ottErrors.NETFLIX
  return title.lastError?.stage === 'NETFLIX'
    ? {
        code: title.lastError.code,
        message: title.lastError.message,
        at: title.lastCollectedAt,
      }
    : null
}

function tmdbErrorOf(title: MockCowatchTitle) {
  return title.lastError !== null && title.lastError.stage !== 'NETFLIX'
    ? title.lastError
    : null
}

/** 넷플릭스 실패 기록을 비운다 — 다른 OTT·TMDB 실패는 그대로다(SD-14). */
function clearNetflixError(title: MockCowatchTitle) {
  title.ottErrors.NETFLIX = null
  if (title.lastError?.stage === 'NETFLIX') title.lastError = null
}

/** 작품×OTT 상태 세 줄(NETFLIX → TVING → COUPANG_PLAY, §3.3 산식). */
function ottStatusOf(title: MockCowatchTitle): OttStatus[] {
  const total = title.episodes.length
  const rows: {
    provider: 'NETFLIX' | 'TVING' | 'COUPANG_PLAY'
    titleCount: number
    linkCount: number
    error: MockOttError | null
  }[] = [
    {
      provider: 'NETFLIX',
      titleCount: title.netflixTitles.length,
      linkCount: title.episodes.filter(hasLink).length,
      error: netflixErrorOf(title),
    },
    {
      provider: 'TVING',
      titleCount: title.tvingTitles.length,
      linkCount: title.episodes.filter(hasTvingLink).length,
      error: title.ottErrors.TVING,
    },
    {
      provider: 'COUPANG_PLAY',
      titleCount: coupangPlayTitlesOf(title).length,
      linkCount: title.episodes.filter(hasCoupangPlayLink).length,
      error: title.ottErrors.COUPANG_PLAY ?? null,
    },
  ]
  return rows.map((row) => ({
    provider: row.provider,
    titleCount: row.titleCount,
    linkCount: row.linkCount,
    missing: row.titleCount > 0 && row.linkCount < total,
    lastError:
      row.titleCount > 0 && row.error !== null
        ? {
            stage: row.provider,
            code: row.error.code,
            message: row.error.message,
            at: row.error.at,
          }
        : null,
    lastCollectedAt: title.ottCollectedAt[row.provider] ?? null,
  }))
}

/** 상태 산식(§5.4) — TMDB 실패·붙은 OTT 실패 → 실패, 붙은 OTT 없음·누락·러닝타임 빔 → 미완. */
function statusOf(title: MockCowatchTitle): string {
  const ott = ottStatusOf(title)
  if (
    tmdbErrorOf(title) !== null ||
    ott.some((row) => row.lastError !== null)
  ) {
    return 'FAILED'
  }
  const attached = ott.filter((row) => row.titleCount > 0)
  const incomplete =
    attached.length === 0 ||
    attached.some((row) => row.missing) ||
    title.episodes.some((episode) => episode.runtimeSec === null)
  return incomplete ? 'INCOMPLETE' : 'OK'
}

function nameOf(title: MockCowatchTitle) {
  return title.titleKo ?? title.titleEn ?? `TMDB ${title.tmdbId}`
}

/** 회차의 와이어 링크 — 넷플릭스 → TVING → 쿠팡플레이. 사라진 칸은 `videoId`·`linkSource`가 null이다. */
function linksOf(episode: MockEpisode): EpisodeLink[] {
  const links: EpisodeLink[] = []
  if (episode.netflixVideoId !== null || episode.goneVideoId !== null) {
    links.push({
      provider: 'NETFLIX',
      videoId:
        episode.netflixVideoId === null ? null : String(episode.netflixVideoId),
      titleId:
        episode.netflixTitleId === null ? '' : String(episode.netflixTitleId),
      linkSource: episode.netflixVideoId === null ? null : episode.linkSource,
      goneVideoId:
        episode.goneVideoId === null ? null : String(episode.goneVideoId),
      runtimeSec: null,
    })
  }
  if (episode.tving !== null) {
    const link = episode.tving
    links.push({
      provider: 'TVING',
      videoId: link.videoId,
      titleId: link.titleId,
      linkSource: link.videoId === null ? null : link.linkSource,
      goneVideoId: link.goneVideoId,
      runtimeSec: link.runtimeSec,
    })
  }
  if (episode.coupangPlay != null) {
    const link = episode.coupangPlay
    links.push({
      provider: 'COUPANG_PLAY',
      videoId: link.videoId,
      titleId: link.titleId,
      linkSource: link.videoId === null ? null : link.linkSource,
      goneVideoId: link.goneVideoId,
      runtimeSec: link.runtimeSec,
    })
  }
  return links
}

function ottTitlesOf(title: MockCowatchTitle): OttTitle[] {
  return [
    ...title.netflixTitles.map((attached) => ({
      provider: 'NETFLIX',
      titleId: String(attached.netflixTitleId),
      foundBy: attached.foundBy,
      version: null,
      bundleCode: null,
      startCowatchEpisodeId: null,
      titleMismatch: attached.titleMismatch,
      leftoverVideoIds: attached.leftoverVideoIds.map(String),
    })),
    ...title.tvingTitles.map((attached) => ({
      provider: 'TVING',
      titleId: attached.tvingTitleId,
      foundBy: attached.foundBy,
      version: attached.version,
      bundleCode: attached.bundleCode,
      startCowatchEpisodeId: attached.startCowatchEpisodeId,
      titleMismatch: attached.titleMismatch,
      leftoverVideoIds: [...attached.leftoverVideoIds],
    })),
    // 쿠팡플레이는 늘 어드민이 주소·ID를 붙여 넣는다(`MANUAL`, admin-api FoundBy).
    ...coupangPlayTitlesOf(title).map((attached) => ({
      provider: 'COUPANG_PLAY',
      titleId: attached.coupangPlayTitleId,
      foundBy: 'MANUAL',
      version: null,
      bundleCode: null,
      startCowatchEpisodeId: attached.startCowatchEpisodeId,
      titleMismatch: attached.titleMismatch,
      leftoverVideoIds: [...attached.leftoverVideoIds],
    })),
  ]
}

function toDetail(title: MockCowatchTitle): CowatchTitle {
  const tmdbError = tmdbErrorOf(title)
  return {
    cowatchTitleId: title.cowatchTitleId,
    tmdbId: title.tmdbId,
    kind: title.kind,
    titleKo: title.titleKo,
    titleEn: title.titleEn,
    coverAssetUrl: title.coverAssetUrl,
    bannerAssetUrl: title.bannerAssetUrl,
    status: statusOf(title),
    published: title.published,
    autoRefresh: title.autoRefresh,
    upcomingSkipped: title.upcomingSkipped,
    lastCollectedAt: title.lastCollectedAt,
    lastCollectedBy: title.lastCollectedBy,
    // 옛 칸은 TMDB 실패만 담는다 — OTT 실패는 `ottStatus`에 있다(SPEC-FDH-409-admin §3.3).
    lastError: tmdbError ? { ...tmdbError, at: title.lastCollectedAt } : null,
    netflixTitles: title.netflixTitles.map((attached) => ({
      ...attached,
      leftoverVideoIds: [...attached.leftoverVideoIds],
    })),
    ottTitles: ottTitlesOf(title),
    ottStatus: ottStatusOf(title),
    anime: title.anime ? { ...title.anime } : null,
    tmdbEpisodeGroup: title.tmdbEpisodeGroup
      ? { ...title.tmdbEpisodeGroup }
      : null,
    // 사라진 칸의 종류는 목 안에만 둔다 — 와이어의 `linkSource`는 링크가 있을 때만 값이 있다(api §3.3).
    episodes: [...title.episodes]
      .sort((a, b) => a.cumulativeNumber - b.cumulativeNumber)
      .map((mock) => {
        const episode: Partial<MockEpisode> = { ...mock }
        delete episode.tving
        delete episode.coupangPlay
        return {
          ...(episode as Omit<MockEpisode, 'tving' | 'coupangPlay'>),
          linkSource: mock.netflixVideoId === null ? null : mock.linkSource,
          links: linksOf(mock),
        }
      }),
  }
}

function toRow(title: MockCowatchTitle): CowatchTitleRow {
  const foundBy: string[] = []
  for (const attached of title.netflixTitles) {
    if (!foundBy.includes(attached.foundBy)) foundBy.push(attached.foundBy)
  }
  const tmdbError = tmdbErrorOf(title)
  return {
    cowatchTitleId: title.cowatchTitleId,
    tmdbId: title.tmdbId,
    kind: title.kind,
    titleKo: title.titleKo,
    titleEn: title.titleEn,
    status: statusOf(title),
    published: title.published,
    autoRefresh: title.autoRefresh,
    netflixTitleCount: title.netflixTitles.length,
    episodeCount: title.episodes.length,
    linkCount: title.episodes.filter(hasLink).length,
    runtimeCount: title.episodes.filter(
      (episode) => episode.runtimeSec !== null,
    ).length,
    animeLink: title.anime
      ? {
          animeId: title.anime.animeId,
          linkedCount: title.episodes.filter(
            (episode) => episode.episodeId !== null,
          ).length,
        }
      : null,
    lastCollectedAt: title.lastCollectedAt,
    lastCollectedBy: title.lastCollectedBy,
    lastError: tmdbError ? { ...tmdbError } : null,
    netflixFoundBy: foundBy,
    ottStatus: ottStatusOf(title),
  }
}

/** `cowatch_search_norm` 흉내 — NFKC, 소문자, 공백·문장부호(글자·숫자 밖)를 뺀다. */
function normalize(value: string) {
  return value
    .normalize('NFKC')
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]/gu, '')
}

/**
 * 넷플릭스 작품명이 TMDB 작품명 한·영 어느 쪽과도 정규화 뒤 같지 않다(SD-18, 서버 `sameNormalizedTitle`).
 * 확장이 작품명을 비워 올리면 견줄 이름이 없어 거짓이다.
 */
function isTitleMismatch(title: MockCowatchTitle, netflixTitle: string | null) {
  if (netflixTitle === null) return false
  const netflixName = normalize(netflixTitle)
  return ![title.titleKo, title.titleEn].some(
    (name) => name !== null && normalize(name) === netflixName,
  )
}

function record(
  action: string,
  title: { cowatchTitleId: number | null; label: string },
  detail: Record<string, unknown> | null,
) {
  history.unshift({
    id: nextHistoryId,
    createdAt: now(),
    actorName: actor(),
    action,
    cowatchTitleId: title.cowatchTitleId,
    targetLabel: title.label,
    detail,
  })
  nextHistoryId += 1
}

function recordFor(
  title: MockCowatchTitle,
  action: string,
  detail: Record<string, unknown> | null,
) {
  record(
    action,
    { cowatchTitleId: title.cowatchTitleId, label: nameOf(title) },
    detail,
  )
}

/* ─────────────── 넷플릭스 올리기·병합 (api §3.5·§3.6·§5.3 흉내) ─────────────── */

const EXTENSION_VERSION = /^\d+\.\d+\.\d+$/

/**
 * 올린 작품 하나(api §3.5) — 모양·범위는 규약 스키마와 같고, 작품 ID 하한(10000)과 회차 ID 겹침만 더
 * 본다. 어기면 null. 회차 ID가 작품 ID와 같아도 되는지는 작품 종류가 정한다(`fitsKind`).
 */
function readCollected(raw: unknown): CollectedTitle | null {
  const parsed = collectedTitleSchema.safeParse(raw)
  if (!parsed.success || parsed.data.netflixTitleId < 10_000) return null
  const videoIds = parsed.data.episodes.map((episode) => episode.videoId)
  if (new Set(videoIds).size !== videoIds.length) return null
  return parsed.data
}

/**
 * 작품 종류별 모양(api §3.5, ARCH LD-14) — TV는 회차마다 회차 ID ≠ 작품 ID, 영화는 회차가 정확히
 * 하나이고 그 회차 ID = 작품 ID. 어기면 서버는 쓰기·이력 없이 400이다.
 */
function fitsKind(title: MockCowatchTitle, collected: CollectedTitle) {
  if (title.kind === 'MOVIE') {
    return (
      collected.episodes.length === 1 &&
      collected.episodes[0].videoId === collected.netflixTitleId
    )
  }
  return collected.episodes.every(
    (episode) => episode.videoId !== collected.netflixTitleId,
  )
}

function readExtensionVersion(raw: unknown): string | null {
  return typeof raw === 'string' &&
    raw.length <= 20 &&
    EXTENSION_VERSION.test(raw)
    ? raw
    : null
}

const netflixIdSchema = z.number().int().min(1).max(NETFLIX_ID_MAX)

/** 다시 수집의 직접 링크 확인 답(api §3.5). 목록 안 `videoId` 겹침은 400. */
const manualChecksSchema = z
  .array(
    z.object({
      videoId: netflixIdSchema,
      parentShowId: netflixIdSchema.nullable(),
      type: z.string().max(50).nullable(),
    }),
  )
  .max(5_000)
  .refine(
    (checks) =>
      new Set(checks.map((check) => check.videoId)).size === checks.length,
  )

function invalidBody(detail: string) {
  return problem(400, 'invalid-request', detail)
}

/** 올린 본문으로 쓴 이력 줄의 출처(api §3.7). */
function collectorOf(extensionVersion: string) {
  return { collector: 'EXTENSION', extensionVersion }
}

/** 올린 작품의 제목(대조용) — 제목이 없는 회차는 뺀다(api §3.5). */
function collectedTitlesOf(collected: CollectedTitle[]) {
  return collected.flatMap((one) =>
    one.episodes.flatMap((episode) =>
      episode.title === null
        ? []
        : [{ netflixVideoId: episode.videoId, title: episode.title }],
    ),
  )
}

function otherTitlesUsing(title: MockCowatchTitle, videoId: number) {
  return titles.some(
    (other) =>
      other.cowatchTitleId !== title.cowatchTitleId &&
      other.episodes.some((episode) => episode.netflixVideoId === videoId),
  )
}

/**
 * 끼울 수 있는 빈 칸 — 링크도 사라짐 표시도 없고 TMDB에서 빠지지 않은 행(서버 `fillableCount`).
 * 사라진 행은 빈 칸이 아니다: 그 ID가 돌아올 자리를 붙들고 있다(SD-12).
 */
function isEmptySlot(episode: MockEpisode) {
  return (
    episode.netflixVideoId === null &&
    episode.goneVideoId === null &&
    !episode.tmdbMissing
  )
}

interface FillPlan {
  assignments: { episode: MockEpisode; videoId: number }[]
  leftover: number[]
  inUseSkipped: number
}

/** §5.3 3항 채우기 — 커서를 통산 1에서 시작해 올린 회차를 차례로 빈 행에 넣는다. */
function planFill(title: MockCowatchTitle, videoIds: number[]): FillPlan {
  const episodes = [...title.episodes].sort(
    (a, b) => a.cumulativeNumber - b.cumulativeNumber,
  )
  const plan: FillPlan = { assignments: [], leftover: [], inUseSkipped: 0 }
  const taken = new Set<number>()
  let cursor = 0
  for (const videoId of videoIds) {
    const ownIndex = episodes.findIndex(
      (episode) => episode.netflixVideoId === videoId,
    )
    if (ownIndex >= 0) {
      cursor = ownIndex + 1
      continue
    }
    if (otherTitlesUsing(title, videoId)) {
      plan.inUseSkipped += 1
      continue
    }
    let slot = cursor
    while (
      slot < episodes.length &&
      (!isEmptySlot(episodes[slot]) || taken.has(slot))
    ) {
      slot += 1
    }
    if (slot >= episodes.length) {
      plan.leftover.push(videoId)
      continue
    }
    taken.add(slot)
    plan.assignments.push({ episode: episodes[slot], videoId })
    cursor = slot + 1
  }
  return plan
}

function applyFill(
  title: MockCowatchTitle,
  collected: CollectedTitle,
): FillPlan {
  const plan = planFill(
    title,
    collected.episodes.map((episode) => episode.videoId),
  )
  for (const { episode, videoId } of plan.assignments) {
    episode.netflixVideoId = videoId
    episode.netflixTitleId = collected.netflixTitleId
    episode.linkSource = 'AUTO'
    episode.goneVideoId = null
  }
  const attached = title.netflixTitles.find(
    (row) => row.netflixTitleId === collected.netflixTitleId,
  )
  if (attached) attached.leftoverVideoIds = plan.leftover
  return plan
}

function alreadyAttached() {
  return problem(
    409,
    'netflix-title-already-attached',
    'netflix title already attached',
  )
}

/**
 * 다시 수집 §5.3 1·2항 — 붙은 작품 T마다 목록 L_T와 직접 링크 확인 답으로 사라짐과 돌아옴을 정한다.
 *
 * 목은 사라진 칸의 종류를 `linkSource`에 남겨 둔다(와이어에서는 null로 나간다, `toDetail`). 시작 상태처럼
 * 종류를 모르는 사라진 칸은 자동으로 본다. 직접 링크는 L_T에 있거나 답의 `parentShowId`가 T면 살아
 * 있고, 답이 다른 값이면 사라지며, 답이 없으면 바꾸지 않는다(SD-12).
 */
function mergeGoneAndReturned(
  title: MockCowatchTitle,
  byTitle: Map<number, CollectedTitle>,
  answers: Map<number, number | null>,
  summary: { gone: number[]; returned: number[] },
) {
  const listedOf = (netflixTitleId: number) =>
    new Set(
      byTitle.get(netflixTitleId)?.episodes.map((episode) => episode.videoId),
    )
  const isAlive = (netflixTitleId: number, videoId: number) =>
    answers.has(videoId) ? answers.get(videoId) === netflixTitleId : null

  for (const attached of title.netflixTitles) {
    const listed = listedOf(attached.netflixTitleId)
    for (const episode of title.episodes) {
      const videoId = episode.netflixVideoId
      if (
        episode.netflixTitleId !== attached.netflixTitleId ||
        videoId === null ||
        listed.has(videoId)
      ) {
        continue
      }
      if (
        episode.linkSource === 'MANUAL' &&
        isAlive(attached.netflixTitleId, videoId) !== false
      ) {
        continue
      }
      episode.goneVideoId = videoId
      episode.netflixVideoId = null
      summary.gone.push(episode.cumulativeNumber)
    }
  }
  for (const attached of title.netflixTitles) {
    const listed = listedOf(attached.netflixTitleId)
    for (const episode of title.episodes) {
      const goneId = episode.goneVideoId
      if (
        episode.netflixTitleId !== attached.netflixTitleId ||
        episode.netflixVideoId !== null ||
        goneId === null
      ) {
        continue
      }
      const kind = episode.linkSource ?? 'AUTO'
      const isBack =
        listed.has(goneId) ||
        (kind === 'MANUAL' && isAlive(attached.netflixTitleId, goneId) === true)
      if (!isBack || otherTitlesUsing(title, goneId)) continue
      // 이 작품의 다른 칸이 그 ID를 쓰면 되돌리지 않고 사라짐 표시만 비운다(api 케이스 79).
      if (title.episodes.some((row) => row.netflixVideoId === goneId)) {
        episode.netflixTitleId = null
        episode.linkSource = null
        episode.goneVideoId = null
        continue
      }
      episode.netflixVideoId = goneId
      episode.goneVideoId = null
      episode.linkSource = kind
      summary.returned.push(episode.cumulativeNumber)
    }
  }
}

/** 다시 수집 실패 보고(#23)가 받는 코드·사유(api §3.6). */
const REPORTED_CODES = [
  'netflix-unavailable',
  'netflix-changed',
  'collect-timeout',
  'netflix-input-rejected',
]
const REPORTED_REASONS = ['NOT_FOUND', 'NOT_TITLE', 'MOVIE', 'NOT_AVAILABLE']

/* ─────────────── 시즌·화 번호 (api #6·#28~#32 흉내, SD-35~SD-38) ─────────────── */

interface SeasonEpisode {
  seasonNumber: number
  episodeNumber: number
}

const numberKey = (number: SeasonEpisode) =>
  `${number.seasonNumber}:${number.episodeNumber}`

function currentNumber(episode: MockEpisode): SeasonEpisode {
  return {
    seasonNumber: episode.seasonNumber,
    episodeNumber: episode.episodeNumber,
  }
}

/** 통산 번호 — 지우지 않은 회차 전부(직접 추가 포함)를 같이보기 시즌·화 순서로 1부터 매긴다(ARCH §4). */
function renumberCumulative(title: MockCowatchTitle) {
  const ordered = [...title.episodes].sort(
    (a, b) =>
      a.seasonNumber - b.seasonNumber || a.episodeNumber - b.episodeNumber,
  )
  ordered.forEach((episode, index) => {
    episode.cumulativeNumber = index + 1
  })
}

/**
 * TMDB 목록(TMDB 순서)의 자동 번호 — 그룹이 없으면 TMDB 번호, 있으면 묶음 순위가 시즌·묶음 안 순위가 화.
 * 그룹에 없는 뒤 회차는 앞 회차 자동 번호의 다음 화다(LD-18).
 */
function autoNumbersOf(
  previews: TmdbPreviewEpisode[],
  group: MockEpisodeGroup | null,
): SeasonEpisode[] {
  if (group === null) return previews.map(currentNumberOfPreview)
  const numbers: SeasonEpisode[] = []
  group.parts.forEach((count, part) => {
    for (let number = 1; number <= count; number += 1) {
      if (numbers.length >= previews.length) return
      numbers.push({ seasonNumber: part + 1, episodeNumber: number })
    }
  })
  while (numbers.length < previews.length) {
    const previous = numbers.at(-1)
    numbers.push(
      previous
        ? {
            seasonNumber: previous.seasonNumber,
            episodeNumber: previous.episodeNumber + 1,
          }
        : currentNumberOfPreview(previews[numbers.length]),
    )
  }
  return numbers
}

function currentNumberOfPreview(preview: TmdbPreviewEpisode): SeasonEpisode {
  return {
    seasonNumber: preview.seasonNumber,
    episodeNumber: preview.episodeNumber,
  }
}

interface NumberPlan {
  /** 저장된 회차. 새로 들어올 TMDB 회차면 null. */
  episode: MockEpisode | null
  preview: TmdbPreviewEpisode | null
  auto: SeasonEpisode | null
  next: SeasonEpisode
}

interface MockNumberConflict {
  seasonNumber: number
  episodeNumber: number
  episodes: {
    cowatchEpisodeId: number | null
    tmdbSeasonNumber: number | null
    tmdbEpisodeNumber: number | null
  }[]
}

/** 최종 번호가 겹치는 곳 — 겹친 번호마다 그 번호를 지금 가진 회차가 앞, 받을 회차가 뒤(SD-38). */
function conflictsOf(plans: NumberPlan[]): MockNumberConflict[] {
  const byNumber = new Map<string, NumberPlan[]>()
  for (const plan of plans) {
    const key = numberKey(plan.next)
    byNumber.set(key, [...(byNumber.get(key) ?? []), plan])
  }
  const holds = (plan: NumberPlan) =>
    plan.episode !== null &&
    numberKey(currentNumber(plan.episode)) === numberKey(plan.next)
  return [...byNumber.values()]
    .filter((group) => group.length > 1)
    .map((group) => ({
      seasonNumber: group[0].next.seasonNumber,
      episodeNumber: group[0].next.episodeNumber,
      // api와 같은 순서 — 지금 가진 회차 먼저, 같은 쪽은 회차 ID 순(새 회차는 끝), 그다음 TMDB 번호 순.
      episodes: [...group]
        .sort(
          (a, b) =>
            Number(holds(b)) - Number(holds(a)) ||
            (a.episode?.cowatchEpisodeId ?? Infinity) -
              (b.episode?.cowatchEpisodeId ?? Infinity) ||
            (a.preview?.seasonNumber ?? 0) - (b.preview?.seasonNumber ?? 0) ||
            (a.preview?.episodeNumber ?? 0) - (b.preview?.episodeNumber ?? 0),
        )
        .map((plan) => ({
          cowatchEpisodeId: plan.episode?.cowatchEpisodeId ?? null,
          tmdbSeasonNumber:
            plan.episode?.tmdbSeasonNumber ??
            plan.preview?.seasonNumber ??
            null,
          tmdbEpisodeNumber:
            plan.episode?.tmdbEpisodeNumber ??
            plan.preview?.episodeNumber ??
            null,
        })),
    }))
    .sort(
      (a, b) =>
        a.seasonNumber - b.seasonNumber || a.episodeNumber - b.episodeNumber,
    )
}

function numberConflict(conflicts: MockNumberConflict[]) {
  return problem(
    409,
    'cowatch-episode-number-conflict',
    'episode numbers collide',
    { conflicts },
  )
}

/**
 * 다시 받기·그룹 정하기의 병합(LD-18·LD-19) — TMDB 원래 번호로 대조하고 자동 번호를 매긴다. 직접 고친
 * 번호·직접 추가한 회차·TMDB에서 빠진 행은 번호 그대로다. 하나라도 겹치면 아무것도 바꾸지 않고 겹침을
 * 돌려준다. 성공하면 새 회차의 통산 번호를 돌려준다.
 */
function mergeTmdbNumbers(
  title: MockCowatchTitle,
  group: MockEpisodeGroup | null,
):
  | { conflicts: MockNumberConflict[] }
  | { added: number[]; renumbered: number } {
  const previews = tmdbEpisodesOf(tmdbShow(title.tmdbId, title.kind))
  const autos = autoNumbersOf(previews, group)
  const byTmdb = new Map(
    title.episodes
      .filter((episode) => !episode.manuallyAdded)
      .map((episode) => [
        `${episode.tmdbSeasonNumber}:${episode.tmdbEpisodeNumber}`,
        episode,
      ]),
  )
  const seen = new Set<MockEpisode>()
  const plans: NumberPlan[] = previews.map((preview, index) => {
    const episode = byTmdb.get(numberKey(currentNumberOfPreview(preview)))
    const auto = autos[index]
    if (episode) seen.add(episode)
    return {
      episode: episode ?? null,
      preview,
      auto,
      next:
        episode && episode.numberSource === 'MANUAL'
          ? currentNumber(episode)
          : auto,
    }
  })
  for (const episode of title.episodes) {
    if (!seen.has(episode)) {
      plans.push({
        episode,
        preview: null,
        auto: null,
        next: currentNumber(episode),
      })
    }
  }
  const conflicts = conflictsOf(plans)
  if (conflicts.length > 0) return { conflicts }

  const addedIds: number[] = []
  // 같이보기 번호가 바뀐 있던 회차 수 — 이력 `renumbered`(api TmdbMerge와 같은 셈).
  let renumbered = 0
  for (const plan of plans) {
    if (plan.auto === null || plan.preview === null) continue
    let episode = plan.episode
    if (
      episode !== null &&
      numberKey(plan.next) !== numberKey(currentNumber(episode))
    ) {
      renumbered += 1
    }
    if (episode === null) {
      episode = emptyEpisode(nextEpisodeId, plan.preview)
      nextEpisodeId += 1
      title.episodes.push(episode)
      addedIds.push(episode.cowatchEpisodeId)
    }
    episode.autoSeasonNumber = plan.auto.seasonNumber
    episode.autoEpisodeNumber = plan.auto.episodeNumber
    if (episode.numberSource !== 'MANUAL') {
      episode.seasonNumber = plan.auto.seasonNumber
      episode.episodeNumber = plan.auto.episodeNumber
    }
  }
  renumberCumulative(title)
  return {
    added: title.episodes
      .filter((episode) => addedIds.includes(episode.cowatchEpisodeId))
      .map((episode) => episode.cumulativeNumber)
      .sort((a, b) => a - b),
    renumbered,
  }
}

/** 저장된 그룹 — TMDB 목록에서 없어졌으면 undefined(다시 받기는 `tmdb-unavailable`, LD-19). */
function storedGroupOf(title: MockCowatchTitle) {
  if (title.tmdbEpisodeGroup === null) return null
  const groupId = title.tmdbEpisodeGroup.groupId
  return episodeGroupsOf(title.tmdbId).find(
    (group) => group.groupId === groupId,
  )
}

/** #28 한 줄 — 매길 시즌별 화수와 저장된 TMDB 회차 중 그룹에 없는 수. */
function toGroupCandidate(title: MockCowatchTitle, group: MockEpisodeGroup) {
  const usable = group.unusableReason === undefined
  const covered = group.parts.reduce((sum, count) => sum + count, 0)
  const stored = title.episodes.filter((episode) => !episode.manuallyAdded)
  return {
    groupId: group.groupId,
    name: group.name,
    type: group.type,
    usable,
    unusableReason: group.unusableReason ?? null,
    seasons: usable
      ? group.parts.map((episodeCount, index) => ({
          seasonNumber: index + 1,
          episodeCount,
        }))
      : [],
    // 쓸 수 없는 그룹도 센다(api §5.6 2항).
    ungroupedCount: Math.max(0, stored.length - covered),
  }
}

function titleIsMovie() {
  return problem(
    409,
    'cowatch-title-is-movie',
    'movie titles have no episode numbering',
  )
}

/** 시즌·화(#30·#31)는 정수 1~100,000, 러닝타임(#31)은 #7과 같은 범위(api §3.5). */
const numberSchema = z.number().int().min(1).max(100_000)
const runtimeSchema = z.number().int().min(1).max(2_147_483_647)

/* ─────────────── 요청 해석 ─────────────── */

function findTitle(rawId: string | readonly string[] | undefined) {
  return titles.find((row) => String(row.cowatchTitleId) === rawId)
}

function titleNotFound() {
  return problem(404, 'cowatch-title-not-found', 'cowatch title does not exist')
}

function episodeNotFound() {
  return problem(
    404,
    'cowatch-episode-not-found',
    'episode does not belong to the title',
  )
}

function positiveInt(raw: string | null): number | null {
  if (raw === null || !/^\d+$/.test(raw)) return null
  const value = Number(raw)
  return value >= 1 && Number.isSafeInteger(value) ? value : null
}

function readPage(url: URL): { page: number; size: number } | null {
  const rawPage = url.searchParams.get('page')
  const rawSize = url.searchParams.get('size')
  const page = rawPage === null || rawPage === '' ? 1 : positiveInt(rawPage)
  const size = rawSize === null || rawSize === '' ? 20 : positiveInt(rawSize)
  if (page === null || size === null || size > 200) return null
  return { page, size }
}

async function readJson(request: Request): Promise<Record<string, unknown>> {
  try {
    const body: unknown = await request.json()
    return typeof body === 'object' && body !== null
      ? (body as Record<string, unknown>)
      : {}
  } catch {
    return {}
  }
}

const HISTORY_ACTIONS = [
  'cowatch_title.create',
  'cowatch_title.tmdb_refresh',
  'cowatch_title.runtime_update',
  'cowatch_title.episode_group_update',
  'cowatch_title.episode_number_update',
  'cowatch_title.episode_add',
  'cowatch_title.episode_delete',
  'cowatch_title.netflix_attach',
  'cowatch_title.netflix_refresh',
  'cowatch_title.netflix_detach',
  'cowatch_title.tving_attach',
  'cowatch_title.tving_refresh',
  'cowatch_title.tving_detach',
  'cowatch_title.link_set',
  'cowatch_title.link_clear',
  'cowatch_title.episode_links_update',
  'cowatch_title.cover_upload',
  'cowatch_title.cover_delete',
  'cowatch_title.banner_upload',
  'cowatch_title.banner_delete',
  'cowatch_title.publish',
  'cowatch_title.unpublish',
  'cowatch_title.auto_refresh_on',
  'cowatch_title.auto_refresh_off',
  'cowatch_title.delete',
]

/**
 * 멀티파트의 `file` 파트 머리(형식·크기)만 읽는다.
 *
 * 브라우저(dev)에서는 `formData()`가 그대로 읽히지만, 테스트(jsdom)의 `FormData`로 만든 본문은
 * Node의 파서가 단언 오류로 거절한다(실측). 그때는 원문에서 파트 머리를 직접 읽는다 — 크기는 본문
 * 글자 수라 근삿값이다.
 */
async function readCoverPart(
  request: Request,
): Promise<{ type: string; size: number } | null> {
  const raw = request.clone()
  try {
    const file = (await request.formData()).get('file')
    return file === null || typeof file === 'string'
      ? null
      : { type: file.type, size: file.size }
  } catch {
    const text = await raw.text()
    const head = /name="file"[^\r\n]*\r\nContent-Type: ([^\r\n]+)\r\n\r\n/.exec(
      text,
    )
    if (!head) return null
    const start = head.index + head[0].length
    const end = text.indexOf('\r\n--', start)
    return { type: head[1], size: (end < 0 ? text.length : end) - start }
  }
}

function write(title: MockCowatchTitle) {
  return HttpResponse.json({ result: toDetail(title) })
}

/**
 * 포스터 칸 하나(목록 포스터 `cover`·메인 배너 `banner`)의 올리기·지우기 — 서버는 두 칸을 같은 규칙으로
 * 따로 다룬다. 올리면 그 칸의 키만 바꾸고, 지우면 그 칸의 키만 비운다. 다른 칸은 그대로다.
 */
function posterHandlers(slot: 'cover' | 'banner'): RequestHandler[] {
  const urlField = slot === 'cover' ? 'coverAssetUrl' : 'bannerAssetUrl'
  const keyField = slot === 'cover' ? 'coverAssetKey' : 'bannerAssetKey'
  const path = `*/v1/cowatch-titles/:cowatchTitleId/${slot}`
  return [
    http.post(path, async ({ params, request }) => {
      // 서버는 파일 검사(400)를 작품 조회(404)보다 먼저 한다. 형식은 서버가 바이트로 보지만 목은
      // 선언 형식으로 본다(jsdom 본문 한계).
      const file = await readCoverPart(request)
      if (file === null) {
        return problem(400, 'missing-required-field', 'file part is missing')
      }
      if (!COVER_TYPES.includes(file.type) || file.size > MAX_COVER_BYTES) {
        return problem(400, 'invalid-cover-file', 'cover file rejected')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      coverRevision += 1
      const key = `cowatch-cover/${title.cowatchTitleId}/${slot}.${String(coverRevision).padStart(16, '0')}.img`
      const fromKey = assetKeyOf(title[urlField])
      title[urlField] = `${ASSET_BASE}${key}`
      recordFor(title, `cowatch_title.${slot}_upload`, {
        [keyField]: { from: fromKey, to: key },
      })
      return write(title)
    }),

    http.delete(path, ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (title[urlField] === null) return write(title)
      const fromKey = assetKeyOf(title[urlField])
      title[urlField] = null
      recordFor(title, `cowatch_title.${slot}_delete`, {
        [keyField]: { from: fromKey },
      })
      return write(title)
    }),
  ]
}

/* ─────────────── TMDB 배경(#27)·이미지 CDN (SD-34) ─────────────── */

const TMDB_IMAGE_BASE = 'https://image.tmdb.org/t/p'

/** 대표 배경 파일 — TMDB 웹 갤러리 「배경」 첫 장과 같은 값(api 검증 V7). 그 밖은 목 이름이다. */
const KNOWN_FIRST_BACKDROPS: Record<string, string> = {
  'TV-209867': '/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg',
  'MOVIE-12429': '/1QmEcK0w2Ub4Hm094fHbZT8vA7o.jpg',
}

/** 배경 셋 — 첫 장(대표 배경)은 3840×2160이다. */
const BACKDROP_SIZES = [
  { width: 3840, height: 2160 },
  { width: 1920, height: 1080 },
  { width: 1280, height: 720 },
]

function backdropsOf(title: MockCowatchTitle): TmdbBackdrop[] {
  return BACKDROP_SIZES.map((size, index) => {
    const filePath =
      (index === 0
        ? KNOWN_FIRST_BACKDROPS[`${title.kind}-${title.tmdbId}`]
        : undefined) ??
      `/mock-${title.kind.toLowerCase()}-${title.tmdbId}-${index + 1}.jpg`
    return {
      filePath,
      ...size,
      imageUrl: `${TMDB_IMAGE_BASE}/original${filePath}`,
      thumbnailUrl: `${TMDB_IMAGE_BASE}/w300${filePath}`,
    }
  })
}

/** 파일 이름으로 픽스처 하나를 고른다 — 같은 이름은 늘 같은 그림이다. */
function tmdbImageFixture(fileName: string) {
  const sum = [...fileName].reduce((acc, char) => acc + char.charCodeAt(0), 0)
  return TMDB_IMAGE_FIXTURES[sum % TMDB_IMAGE_FIXTURES.length]
}

/**
 * TMDB 이미지 CDN(`image.tmdb.org`) — 원본·w300 모두 작은 JPEG를 준다. 실서버처럼
 * `Access-Control-Allow-Origin: *`를 싣는다(ARCH §5.3).
 */
const tmdbImageHandlers: RequestHandler[] = [
  http.get(`${TMDB_IMAGE_BASE}/:size/:fileName`, ({ params }) =>
    HttpResponse.arrayBuffer(
      tmdbImageFixture(String(params.fileName)).slice().buffer,
      {
        headers: {
          'Content-Type': 'image/jpeg',
          'Access-Control-Allow-Origin': '*',
        },
      },
    ),
  ),
]

/* ─────────────── 핸들러 ─────────────── */

// ⚠ 리터럴 경로(`history`·`tmdb-candidates`·`tmdb-preview`·`netflix-config`)를 `:cowatchTitleId`보다
// 앞에 둔다 — MSW는 처음 일치한 핸들러가 받는다. 순서를 바꾸면 `history`가 작품 번호로 읽혀 404가 된다.
const collectionHandlers: RequestHandler[] = [
  // 넷플릭스 등록 쿼리 설정(LD-4) — [비공개] 실제 쿼리 값 대신 가짜 값.
  http.get('*/v1/cowatch-titles/netflix-config', () =>
    HttpResponse.json({
      videosQueryId: '11111111-2222-3333-4444-555555555555',
      videosQueryVersion: 1,
    }),
  ),

  http.get('*/v1/cowatch-titles/history', ({ request }) => {
    const url = new URL(request.url)
    const paging = readPage(url)
    const rawTitleId = url.searchParams.get('titleId')
    const titleId =
      rawTitleId === null || rawTitleId === ''
        ? undefined
        : positiveInt(rawTitleId)
    const action = url.searchParams.get('action') ?? ''
    if (
      paging === null ||
      titleId === null ||
      (action !== '' && !HISTORY_ACTIONS.includes(action))
    ) {
      return problem(400, 'invalid-query', 'invalid history query')
    }
    const matched = history.filter(
      (row) =>
        (titleId === undefined || row.cowatchTitleId === titleId) &&
        (action === '' || row.action === action),
    )
    const from = (paging.page - 1) * paging.size
    return HttpResponse.json({
      items: matched.slice(from, from + paging.size),
      page: paging.page,
      size: paging.size,
      totalCount: matched.length,
    })
  }),

  http.get('*/v1/cowatch-titles/tmdb-candidates', ({ request }) => {
    const query = (new URL(request.url).searchParams.get('query') ?? '').trim()
    if (query.length < 1 || query.length > 100) {
      return problem(400, 'invalid-query', 'query must be 1..100 characters')
    }
    // 서버와 같이(SD-33): TMDB `tv/<숫자>`·`movie/<숫자>` 주소(언어 접두 허용)면 그 종류의 그 ID만,
    // 숫자만이면 TV ID·영화 ID 결과를 이 순서로 앞에 두고 이름 결과를 (종류, ID) 중복 없이 잇는다.
    // 이름 결과는 TV·영화를 popularity 내림차순으로 섞는다(같으면 TV 먼저).
    const byUrl =
      /themoviedb\.org\/(?:[a-z]{2}(?:-[A-Z]{2})?\/)?(tv|movie)\/(\d+)/.exec(
        query,
      )
    const byId = byUrl
      ? Number(byUrl[2])
      : /^\d{1,18}$/.test(query)
        ? Number(query)
        : null
    const urlKind = byUrl ? (byUrl[1] === 'movie' ? 'MOVIE' : 'TV') : null
    const idHits = (['TV', 'MOVIE'] as const)
      .filter((kind) => urlKind === null || urlKind === kind)
      .flatMap((kind) =>
        TMDB_SHOWS.filter((show) => show.kind === kind && show.tmdbId === byId),
      )
    const needle = normalize(query)
    const nameHits = byUrl
      ? []
      : TMDB_SHOWS.filter(
          (show) =>
            !idHits.includes(show) &&
            [show.titleKo, show.titleEn, show.originalTitle].some((name) =>
              normalize(name).includes(needle),
            ),
        ).sort(
          (a, b) =>
            b.popularity - a.popularity ||
            (a.kind === b.kind ? 0 : a.kind === 'TV' ? -1 : 1),
        )
    const matched = [...idHits, ...nameHits]
    return HttpResponse.json({
      items: matched.map((show) => ({
        tmdbId: show.tmdbId,
        kind: show.kind,
        title: show.titleKo,
        originalTitle: show.originalTitle,
        firstAirDate: show.firstAirDate,
        netflixTitleIds: show.netflixTitleIds,
        savedCowatchTitleId:
          titles.find(
            (title) => title.tmdbId === show.tmdbId && title.kind === show.kind,
          )?.cowatchTitleId ?? null,
      })),
      wikidataStatus: 'OK',
    })
  }),

  http.get('*/v1/cowatch-titles/tmdb-preview', ({ request }) => {
    const params = new URL(request.url).searchParams
    const tmdbId = positiveInt(params.get('tmdbId'))
    if (tmdbId === null) {
      return problem(400, 'invalid-query', 'tmdbId must be a positive integer')
    }
    // `kind`가 없으면 TV, 그 밖의 값은 400(api 케이스 173).
    const kind = params.get('kind') ?? 'TV'
    if (kind !== 'TV' && kind !== 'MOVIE') {
      return problem(400, 'invalid-query', 'kind must be TV or MOVIE')
    }
    const show = findTmdbShow(tmdbId, kind)
    if (!show) return problem(404, 'not-found', 'tmdb title does not exist')
    return HttpResponse.json({
      episodes: tmdbEpisodesOf(show),
      specialsSkipped: show.specialsSkipped,
      upcomingSkipped: show.upcomingSkipped,
    })
  }),

  http.get('*/v1/cowatch-titles', ({ request }) => {
    const url = new URL(request.url)
    const paging = readPage(url)
    const query = (url.searchParams.get('query') ?? '').trim()
    const status = url.searchParams.get('status') ?? ''
    // 정기 갱신 거르기(SD-40) — 소문자 `true`·`false`만 받는다.
    const autoRefresh = url.searchParams.get('autoRefresh')
    if (
      paging === null ||
      query.length > 100 ||
      (status !== '' && !['OK', 'INCOMPLETE', 'FAILED'].includes(status)) ||
      (autoRefresh !== null && !['true', 'false'].includes(autoRefresh))
    ) {
      return problem(400, 'invalid-query', 'invalid list query')
    }
    const needle = normalize(query)
    const matched = [...titles]
      .sort(
        (a, b) =>
          b.createdAt.localeCompare(a.createdAt) ||
          b.cowatchTitleId - a.cowatchTitleId,
      )
      .filter(
        (title) =>
          (needle === '' ||
            [title.titleKo, title.titleEn].some(
              (name) => name !== null && normalize(name).includes(needle),
            )) &&
          (status === '' || statusOf(title) === status) &&
          (autoRefresh === null || String(title.autoRefresh) === autoRefresh),
      )
    const from = (paging.page - 1) * paging.size
    return HttpResponse.json({
      items: matched.slice(from, from + paging.size).map(toRow),
      page: paging.page,
      size: paging.size,
      totalCount: matched.length,
    })
  }),

  http.post('*/v1/cowatch-titles', async ({ request }) => {
    const body = await readJson(request)
    const tmdbId = body.tmdbId
    if (typeof tmdbId !== 'number' || !Number.isInteger(tmdbId) || tmdbId < 1) {
      return problem(
        400,
        'invalid-request',
        'tmdbId must be a positive integer',
      )
    }
    // `kind`가 없거나 null이면 TV(옛 화면 호환, api 케이스 173).
    const kind = body.kind ?? 'TV'
    if (kind !== 'TV' && kind !== 'MOVIE') {
      return problem(400, 'invalid-request', 'kind must be TV or MOVIE')
    }
    const existing = titles.find(
      (title) => title.tmdbId === tmdbId && title.kind === kind,
    )
    if (existing) {
      return problem(409, 'cowatch-title-exists', 'tmdb title already saved', {
        cowatchTitleId: existing.cowatchTitleId,
      })
    }
    const show = findTmdbShow(tmdbId, kind)
    if (!show) return problem(404, 'not-found', 'tmdb title does not exist')

    const createdAt = now()
    const title: MockCowatchTitle = {
      cowatchTitleId: nextTitleId,
      tmdbId,
      kind,
      titleKo: show.titleKo,
      titleEn: show.titleEn,
      coverAssetUrl: null,
      bannerAssetUrl: null,
      published: false,
      autoRefresh: false,
      upcomingSkipped: show.upcomingSkipped,
      createdAt,
      lastCollectedAt: createdAt,
      lastCollectedBy: actor(),
      lastError: null,
      netflixTitles: [],
      anime: null,
      tmdbEpisodeGroup: null,
      episodes: tmdbEpisodesOf(show).map((preview) => {
        const episode = emptyEpisode(nextEpisodeId, preview)
        nextEpisodeId += 1
        return episode
      }),
      ...emptyOttState(),
    }
    nextTitleId += 1
    titles.push(title)
    recordFor(title, 'cowatch_title.create', {
      tmdbId,
      kind,
      episodeCount: title.episodes.length,
      upcomingSkipped: show.upcomingSkipped,
      specialsSkipped: show.specialsSkipped,
    })
    return write(title)
  }),
]

const titleHandlers: RequestHandler[] = [
  http.get('*/v1/cowatch-titles/:cowatchTitleId', ({ params }) => {
    const title = findTitle(params.cowatchTitleId)
    return title ? HttpResponse.json(toDetail(title)) : titleNotFound()
  }),

  http.delete('*/v1/cowatch-titles/:cowatchTitleId', ({ params }) => {
    const title = findTitle(params.cowatchTitleId)
    if (!title) return titleNotFound()
    if (title.published) {
      return problem(409, 'cowatch-title-published', 'unpublish first')
    }
    titles = titles.filter((row) => row !== title)
    recordFor(title, 'cowatch_title.delete', {
      episodeCount: title.episodes.length,
      linkCount: title.episodes.filter(hasLink).length,
      tvingLinkCount: title.episodes.filter(hasTvingLink).length,
      coupangPlayLinkCount: title.episodes.filter(hasCoupangPlayLink).length,
      linkedCount: title.episodes.filter(
        (episode) => episode.episodeId !== null,
      ).length,
    })
    return new HttpResponse(null, { status: 200 })
  }),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/tmdb-refresh',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const show = tmdbShow(title.tmdbId, title.kind)
      // 저장된 그룹을 다시 받아 쓴다. 없어졌거나 못 쓰게 바뀌면 실패로 남긴다(LD-19).
      const group = storedGroupOf(title)
      if (group === undefined || group?.unusableReason !== undefined) {
        const code =
          group === undefined
            ? 'tmdb-unavailable'
            : 'tmdb-episode-group-unusable'
        title.lastError = { stage: 'TMDB', code, message: 'episode group' }
        title.lastCollectedAt = now()
        title.lastCollectedBy = actor()
        recordFor(title, 'cowatch_title.tmdb_refresh', {
          outcome: 'FAILED',
          stage: 'TMDB',
          code,
        })
        return group === undefined
          ? problem(502, code, 'episode group is gone')
          : problem(422, code, 'episode group is unusable', {
              reason: group.unusableReason,
            })
      }
      // TMDB 원래 번호로 대조한다 — 번호를 바꾼 회차를 빠짐으로 보지 않는다(SD-12 갱신).
      const merged = mergeTmdbNumbers(title, group)
      // 겹치면 아무것도 쓰지 않고 마지막 수집 기록도 그대로다(SD-38).
      if ('conflicts' in merged) return numberConflict(merged.conflicts)
      const added = merged.added
      title.titleKo = show.titleKo
      title.titleEn = show.titleEn
      title.lastError = null
      title.lastCollectedAt = now()
      title.lastCollectedBy = actor()
      const summary = { added, tmdbMissing: [], returned: [] }
      recordFor(title, 'cowatch_title.tmdb_refresh', {
        ...summary,
        renumbered: merged.renumbered,
      })
      return HttpResponse.json({ result: toDetail(title), summary })
    },
  ),

  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId/runtime',
    async ({ params, request }) => {
      // 본문 검사(400)가 작품·회차 조회(404)보다 먼저다 — 서버 순서.
      const { runtimeSec } = await readJson(request)
      const isValid =
        runtimeSec === null ||
        (typeof runtimeSec === 'number' &&
          Number.isInteger(runtimeSec) &&
          runtimeSec >= 1 &&
          runtimeSec <= 2_147_483_647)
      if (!isValid) {
        return problem(
          400,
          'invalid-request',
          'runtimeSec must be >= 1 or null',
        )
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const episode = title.episodes.find(
        (row) => String(row.cowatchEpisodeId) === params.cowatchEpisodeId,
      )
      if (!episode) return episodeNotFound()
      const from = {
        runtimeSec: episode.runtimeSec,
        runtimeSource: episode.runtimeSource,
      }
      const to =
        runtimeSec === null
          ? runtimeOf(episode.tmdbRuntimeMin)
          : { runtimeSec, runtimeSource: 'MANUAL' }
      if (
        from.runtimeSec === to.runtimeSec &&
        from.runtimeSource === to.runtimeSource
      ) {
        return write(title)
      }
      episode.runtimeSec = to.runtimeSec
      episode.runtimeSource = to.runtimeSource
      recordFor(title, 'cowatch_title.runtime_update', {
        cowatchEpisodeId: episode.cowatchEpisodeId,
        cumulativeNumber: episode.cumulativeNumber,
        from,
        to,
      })
      return write(title)
    },
  ),

  // TMDB 에피소드 그룹 후보(#28) — 쓰기·이력 없음.
  http.get(
    '*/v1/cowatch-titles/:cowatchTitleId/tmdb-episode-groups',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (title.kind === 'MOVIE') return titleIsMovie()
      return HttpResponse.json({
        selectedGroupId: title.tmdbEpisodeGroup?.groupId ?? null,
        groups: episodeGroupsOf(title.tmdbId).map((group) =>
          toGroupCandidate(title, group),
        ),
      })
    },
  ),

  // 그룹 정하기·풀기(#29) — 다시 받기와 같은 병합으로 바로 저장한다(LD-19).
  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/tmdb-episode-group',
    async ({ params, request }) => {
      const body = await readJson(request)
      const groupId = body.groupId
      if (
        !('groupId' in body) ||
        (groupId !== null &&
          (typeof groupId !== 'string' || !/^[0-9a-f]{24}$/.test(groupId)))
      ) {
        return problem(
          400,
          'invalid-request',
          'groupId must be a string or null',
        )
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (title.kind === 'MOVIE') return titleIsMovie()
      const group =
        groupId === null
          ? null
          : episodeGroupsOf(title.tmdbId).find(
              (candidate) => candidate.groupId === groupId,
            )
      if (group === undefined) {
        return problem(
          404,
          'tmdb-episode-group-not-found',
          'episode group is not listed for the title',
        )
      }
      if (group?.unusableReason !== undefined) {
        return problem(
          422,
          'tmdb-episode-group-unusable',
          'episode group is unusable',
          { reason: group.unusableReason },
        )
      }
      const merged = mergeTmdbNumbers(title, group)
      if ('conflicts' in merged) return numberConflict(merged.conflicts)
      // 이력 `from`·`to`는 그룹 ID·이름 한 벌씩이다(api `groupSnapshot`).
      const from = {
        groupId: title.tmdbEpisodeGroup?.groupId ?? null,
        groupName: title.tmdbEpisodeGroup?.name ?? null,
      }
      title.tmdbEpisodeGroup =
        group === null ? null : { groupId: group.groupId, name: group.name }
      title.lastError = null
      title.lastCollectedAt = now()
      title.lastCollectedBy = actor()
      const summary = { added: merged.added, tmdbMissing: [], returned: [] }
      recordFor(title, 'cowatch_title.episode_group_update', {
        from,
        to: {
          groupId: title.tmdbEpisodeGroup?.groupId ?? null,
          groupName: title.tmdbEpisodeGroup?.name ?? null,
        },
        ...summary,
        renumbered: merged.renumbered,
      })
      return HttpResponse.json({ result: toDetail(title), summary })
    },
  ),

  // 번호 고치기·되돌리기(#30) — 둘 다 null이면 자동 번호로(TMDB 회차만, SD-36).
  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId/number',
    async ({ params, request }) => {
      const body = await readJson(request)
      const { seasonNumber, episodeNumber } = body
      const isRevert = seasonNumber === null && episodeNumber === null
      if (
        !isRevert &&
        !(
          numberSchema.safeParse(seasonNumber).success &&
          numberSchema.safeParse(episodeNumber).success
        )
      ) {
        return problem(
          400,
          'invalid-request',
          'seasonNumber and episodeNumber must both be >= 1 or both null',
        )
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (title.kind === 'MOVIE') return titleIsMovie()
      const episode = title.episodes.find(
        (row) => String(row.cowatchEpisodeId) === params.cowatchEpisodeId,
      )
      if (!episode) return episodeNotFound()
      if (isRevert && episode.manuallyAdded) {
        return problem(
          400,
          'invalid-request',
          'a manually added episode has no automatic number',
        )
      }
      const next: SeasonEpisode = isRevert
        ? {
            seasonNumber: episode.autoSeasonNumber ?? episode.seasonNumber,
            episodeNumber: episode.autoEpisodeNumber ?? episode.episodeNumber,
          }
        : {
            seasonNumber: seasonNumber as number,
            episodeNumber: episodeNumber as number,
          }
      const holders = title.episodes.filter(
        (row) =>
          row !== episode && numberKey(currentNumber(row)) === numberKey(next),
      )
      if (holders.length > 0) {
        return numberConflict([
          {
            ...next,
            episodes: [...holders, episode].map((row) => ({
              cowatchEpisodeId: row.cowatchEpisodeId,
              tmdbSeasonNumber: row.tmdbSeasonNumber,
              tmdbEpisodeNumber: row.tmdbEpisodeNumber,
            })),
          },
        ])
      }
      const from = {
        ...currentNumber(episode),
        numberSource: episode.numberSource,
      }
      const to = { ...next, numberSource: isRevert ? 'TMDB' : 'MANUAL' }
      if (episode.manuallyAdded) to.numberSource = 'MANUAL'
      if (
        numberKey(from) === numberKey(to) &&
        from.numberSource === to.numberSource
      ) {
        return write(title)
      }
      episode.seasonNumber = to.seasonNumber
      episode.episodeNumber = to.episodeNumber
      episode.numberSource = to.numberSource
      renumberCumulative(title)
      recordFor(title, 'cowatch_title.episode_number_update', {
        cowatchEpisodeId: episode.cowatchEpisodeId,
        cumulativeNumber: episode.cumulativeNumber,
        from,
        to,
      })
      return write(title)
    },
  ),

  // 회차 직접 추가(#31) — 아무 회차도 쓰지 않는 번호에만(SD-37).
  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes',
    async ({ params, request }) => {
      const body = await readJson(request)
      const text = z.string().max(500).nullable().optional()
      const parsed = z
        .object({
          seasonNumber: numberSchema,
          episodeNumber: numberSchema,
          runtimeSec: runtimeSchema,
          titleKo: text,
          titleEn: text,
          airDate: z
            .string()
            .regex(/^\d{4}-\d{2}-\d{2}$/)
            .nullable()
            .optional(),
        })
        .safeParse(body)
      if (!parsed.success) {
        return problem(400, 'invalid-request', 'invalid episode body')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (title.kind === 'MOVIE') return titleIsMovie()
      const next = {
        seasonNumber: parsed.data.seasonNumber,
        episodeNumber: parsed.data.episodeNumber,
      }
      const holders = title.episodes.filter(
        (row) => numberKey(currentNumber(row)) === numberKey(next),
      )
      if (holders.length > 0) {
        // 받을 회차(지금 추가하려는 회차)는 ID·TMDB 번호가 모두 null이다(api 케이스 210).
        return numberConflict([
          {
            ...next,
            episodes: [
              ...holders.map((row) => ({
                cowatchEpisodeId: row.cowatchEpisodeId,
                tmdbSeasonNumber: row.tmdbSeasonNumber,
                tmdbEpisodeNumber: row.tmdbEpisodeNumber,
              })),
              {
                cowatchEpisodeId: null,
                tmdbSeasonNumber: null,
                tmdbEpisodeNumber: null,
              },
            ],
          },
        ])
      }
      const episode: MockEpisode = {
        cowatchEpisodeId: nextEpisodeId,
        cumulativeNumber: title.episodes.length + 1,
        tving: null,
        ...next,
        numberSource: 'MANUAL',
        autoSeasonNumber: null,
        autoEpisodeNumber: null,
        tmdbSeasonNumber: null,
        tmdbEpisodeNumber: null,
        manuallyAdded: true,
        titleKo: parsed.data.titleKo ?? null,
        titleEn: parsed.data.titleEn ?? null,
        airDate: parsed.data.airDate ?? null,
        tmdbRuntimeMin: null,
        runtimeSec: parsed.data.runtimeSec,
        runtimeSource: 'MANUAL',
        netflixVideoId: null,
        netflixTitleId: null,
        linkSource: null,
        goneVideoId: null,
        tmdbMissing: false,
        episodeId: null,
      }
      nextEpisodeId += 1
      title.episodes.push(episode)
      renumberCumulative(title)
      recordFor(title, 'cowatch_title.episode_add', {
        cowatchEpisodeId: episode.cowatchEpisodeId,
        cumulativeNumber: episode.cumulativeNumber,
        ...next,
        runtimeSec: episode.runtimeSec,
      })
      return HttpResponse.json({
        result: toDetail(title),
        cowatchEpisodeId: episode.cowatchEpisodeId,
      })
    },
  ),

  // 직접 추가한 회차 지우기(#32) — TMDB 회차는 409(SD-37).
  http.delete(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (title.kind === 'MOVIE') return titleIsMovie()
      const episode = title.episodes.find(
        (row) => String(row.cowatchEpisodeId) === params.cowatchEpisodeId,
      )
      if (!episode) return episodeNotFound()
      if (!episode.manuallyAdded) {
        return problem(
          409,
          'cowatch-episode-not-deletable',
          'only manually added episodes can be deleted',
        )
      }
      title.episodes = title.episodes.filter((row) => row !== episode)
      renumberCumulative(title)
      recordFor(title, 'cowatch_title.episode_delete', {
        cowatchEpisodeId: episode.cowatchEpisodeId,
        cumulativeNumber: episode.cumulativeNumber,
        ...currentNumber(episode),
      })
      return write(title)
    },
  ),

  http.get(
    '*/v1/cowatch-titles/:cowatchTitleId/netflix-candidates',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const show = findTmdbShow(title.tmdbId, title.kind)
      return HttpResponse.json({
        netflixTitleIds: show?.netflixTitleIds ?? [],
        wikidataStatus: 'OK',
      })
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/netflix-previews',
    async ({ params, request }) => {
      // 서버 순서: 본문 검사(400) → 작품 404 → 이미 붙음 409. 쓰기·이력 없음.
      const body = await readJson(request)
      const collected = readCollected(body.collected)
      if (
        collected === null ||
        readExtensionVersion(body.extensionVersion) === null
      ) {
        return invalidBody('collected or extensionVersion is invalid')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (!fitsKind(title, collected)) {
        return invalidBody('collected does not fit the title kind')
      }
      if (
        title.netflixTitles.some(
          (row) => row.netflixTitleId === collected.netflixTitleId,
        )
      ) {
        return alreadyAttached()
      }
      const plan = planFill(
        title,
        collected.episodes.map((episode) => episode.videoId),
      )
      return HttpResponse.json({
        netflixTitleId: collected.netflixTitleId,
        netflixTitle: collected.title ?? `넷플릭스 ${collected.netflixTitleId}`,
        titleMismatch: isTitleMismatch(title, collected.title),
        episodes: collected.episodes.map((episode) => ({
          netflixVideoId: episode.videoId,
          seasonName: episode.seasonName,
          number: episode.number,
          title: episode.title,
        })),
        emptyEpisodeCount: title.episodes.filter(isEmptySlot).length,
        leftoverCount: plan.leftover.length,
        inUseSkipped: plan.inUseSkipped,
      })
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/netflix-titles',
    async ({ params, request }) => {
      // 서버 순서: 본문 검사(400) → 작품 404 → 이미 붙음 409 → 끼우기. 다시 모으지 않는다(LD-3).
      const body = await readJson(request)
      const collected = readCollected(body.collected)
      const extensionVersion = readExtensionVersion(body.extensionVersion)
      const { foundBy } = body
      if (collected === null || extensionVersion === null) {
        return invalidBody('collected or extensionVersion is invalid')
      }
      if (foundBy !== 'WIKIDATA' && foundBy !== 'MANUAL') {
        return invalidBody('foundBy must be WIKIDATA or MANUAL')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (!fitsKind(title, collected)) {
        return invalidBody('collected does not fit the title kind')
      }
      if (
        title.netflixTitles.some(
          (row) => row.netflixTitleId === collected.netflixTitleId,
        )
      ) {
        return alreadyAttached()
      }
      const titleMismatch = isTitleMismatch(title, collected.title)
      title.netflixTitles.push({
        netflixTitleId: collected.netflixTitleId,
        foundBy,
        titleMismatch,
        leftoverVideoIds: [],
      })
      const plan = applyFill(title, collected)
      const summary = {
        linked: plan.assignments.length,
        gone: [],
        returned: [],
        leftover: plan.leftover.length,
        inUseSkipped: plan.inUseSkipped,
      }
      recordFor(title, 'cowatch_title.netflix_attach', {
        netflixTitleId: collected.netflixTitleId,
        foundBy,
        titleMismatch,
        ...summary,
        ...collectorOf(extensionVersion),
      })
      return HttpResponse.json({
        result: toDetail(title),
        summary,
        netflixEpisodeTitles: collectedTitlesOf([collected]),
      })
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/netflix-refresh',
    async ({ params, request }) => {
      const body = await readJson(request)
      const extensionVersion = readExtensionVersion(body.extensionVersion)
      const rawCollected = Array.isArray(body.collected) ? body.collected : null
      const collected = (rawCollected ?? []).map(readCollected)
      const checks = manualChecksSchema.safeParse(body.manualChecks)
      if (
        extensionVersion === null ||
        rawCollected === null ||
        !checks.success ||
        collected.some((one) => one === null)
      ) {
        return invalidBody(
          'collected, manualChecks or extensionVersion is invalid',
        )
      }
      const uploaded = collected as CollectedTitle[]
      const allVideoIds = uploaded.flatMap((one) =>
        one.episodes.map((episode) => episode.videoId),
      )
      if (
        new Set(uploaded.map((one) => one.netflixTitleId)).size !==
          uploaded.length ||
        new Set(allVideoIds).size !== allVideoIds.length
      ) {
        return invalidBody('collected titles overlap')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (uploaded.some((one) => !fitsKind(title, one))) {
        return invalidBody('collected does not fit the title kind')
      }
      const summary = {
        linked: 0,
        gone: [] as number[],
        returned: [] as number[],
        leftover: 0,
        inUseSkipped: 0,
      }
      // 붙은 작품이 없으면 빈 요약을 준다 — 쓰기·이력도 없다.
      if (title.netflixTitles.length === 0) {
        return HttpResponse.json({
          result: toDetail(title),
          summary,
          netflixEpisodeTitles: [],
        })
      }
      // 붙지 않은 작품의 결과는 버린다(올리기 전에 뗀 작품). 붙은 작품이 빠지면 400.
      const byTitle = new Map(uploaded.map((one) => [one.netflixTitleId, one]))
      if (title.netflixTitles.some((row) => !byTitle.has(row.netflixTitleId))) {
        return invalidBody('collected misses an attached netflix title')
      }
      const answers = new Map(
        checks.data.map((check) => [check.videoId, check.parentShowId]),
      )
      mergeGoneAndReturned(title, byTitle, answers, summary)
      for (const attached of title.netflixTitles) {
        const one = byTitle.get(attached.netflixTitleId)
        if (one === undefined) continue
        const plan = applyFill(title, one)
        summary.linked += plan.assignments.length
        summary.leftover += plan.leftover.length
        summary.inUseSkipped += plan.inUseSkipped
      }
      summary.gone.sort((a, b) => a - b)
      summary.returned.sort((a, b) => a - b)
      // 넷플릭스 상태 행만 성공으로 — TMDB·TVING 실패는 그대로다(SD-14, §5.4).
      clearNetflixError(title)
      title.ottCollectedAt.NETFLIX = now()
      title.lastCollectedAt = now()
      title.lastCollectedBy = actor()
      recordFor(title, 'cowatch_title.netflix_refresh', {
        ...summary,
        ...collectorOf(extensionVersion),
      })
      return HttpResponse.json({
        result: toDetail(title),
        summary,
        netflixEpisodeTitles: collectedTitlesOf(uploaded),
      })
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/netflix-refresh-failures',
    async ({ params, request }) => {
      // 다시 수집 실패 보고(#23) — 서버 `recordRefreshFailure`처럼 마지막 수집 실패와 실패 줄을 남긴다.
      const body = await readJson(request)
      const extensionVersion = readExtensionVersion(body.extensionVersion)
      const { code } = body
      const reason = body.reason ?? null
      const netflixTitleId = body.netflixTitleId ?? null
      const isValid =
        extensionVersion !== null &&
        typeof code === 'string' &&
        REPORTED_CODES.includes(code) &&
        (code === 'netflix-input-rejected'
          ? typeof reason === 'string' && REPORTED_REASONS.includes(reason)
          : reason === null) &&
        (netflixTitleId === null
          ? code === 'collect-timeout'
          : netflixIdSchema.safeParse(netflixTitleId).success)
      if (!isValid) return invalidBody('failure report is invalid')
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (
        title.netflixTitles.length === 0 ||
        (netflixTitleId !== null &&
          !title.netflixTitles.some(
            (row) => row.netflixTitleId === netflixTitleId,
          ))
      ) {
        return invalidBody('netflix title is not attached')
      }
      // 넷플릭스 상태 행에만 남긴다(SD-14) — 작품 칸은 TMDB 실패만 둔다.
      if (title.lastError?.stage === 'NETFLIX') title.lastError = null
      title.ottErrors.NETFLIX = {
        code,
        message: `reported by admin extension: ${code}${reason === null ? '' : ` ${String(reason)}`}`,
        at: now(),
      }
      title.lastCollectedAt = now()
      title.lastCollectedBy = actor()
      recordFor(title, 'cowatch_title.netflix_refresh', {
        outcome: 'FAILED',
        stage: 'NETFLIX',
        code,
        ...(netflixTitleId === null ? {} : { netflixTitleId }),
        ...(reason === null ? {} : { reason }),
        ...collectorOf(extensionVersion),
      })
      return write(title)
    },
  ),

  http.delete(
    '*/v1/cowatch-titles/:cowatchTitleId/netflix-titles/:netflixTitleId',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const netflixTitleId = Number(params.netflixTitleId)
      const attached = title.netflixTitles.find(
        (row) => row.netflixTitleId === netflixTitleId,
      )
      if (!attached) {
        return problem(
          404,
          'netflix-title-not-attached',
          'netflix title is not attached',
        )
      }
      const cleared: number[] = []
      let autoCount = 0
      let manualCount = 0
      for (const episode of title.episodes) {
        if (episode.netflixTitleId !== netflixTitleId) continue
        // 서버는 직접이 아니면 자동으로 센다 — 사라진 칸도 출처 작품의 칸이라 센다.
        if (episode.linkSource === 'MANUAL') manualCount += 1
        else autoCount += 1
        cleared.push(episode.cumulativeNumber)
        episode.netflixVideoId = null
        episode.netflixTitleId = null
        episode.linkSource = null
        episode.goneVideoId = null
      }
      title.netflixTitles = title.netflixTitles.filter(
        (row) => row !== attached,
      )
      // 그 OTT의 마지막 작품을 떼면 그 상태 행 실패도 비운다(§5.4).
      if (title.netflixTitles.length === 0) clearNetflixError(title)
      recordFor(title, 'cowatch_title.netflix_detach', {
        netflixTitleId,
        cleared,
        autoCount,
        manualCount,
      })
      return write(title)
    },
  ),

  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId/netflix-link',
    async ({ params, request }) => {
      // 서버 순서(api §3.6): 본문(400) → 작품·회차 404 → 붙은 작품 없음 422 → 그 칸의 자동·사라진 ID면
      // owner 없이 → owner 없음 400 → 칸·쓰임 409 → owner가 붙은 작품 아님 422. 넷플릭스는 부르지 않는다.
      const body = await readJson(request)
      const extensionVersion = readExtensionVersion(body.extensionVersion)
      const videoId = netflixIdSchema.safeParse(body.netflixVideoId)
      const rawOwner = body.ownerNetflixTitleId ?? null
      const owner =
        rawOwner === null
          ? null
          : netflixIdSchema.min(10_000).safeParse(rawOwner)
      if (
        extensionVersion === null ||
        !videoId.success ||
        (owner !== null && !owner.success)
      ) {
        return invalidBody('netflix link body is invalid')
      }
      const netflixVideoId = videoId.data
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const episode = title.episodes.find(
        (row) => String(row.cowatchEpisodeId) === params.cowatchEpisodeId,
      )
      if (!episode) return episodeNotFound()
      const rejected = (reason: string) =>
        problem(422, 'netflix-input-rejected', `rejected: ${reason}`, {
          reason,
          netflixTitleId: null,
        })
      if (title.netflixTitles.length === 0) return rejected('NO_ATTACHED_TITLE')
      const usedElsewhere =
        title.episodes.some(
          (row) => row !== episode && row.netflixVideoId === netflixVideoId,
        ) || otherTitlesUsing(title, netflixVideoId)
      const from = {
        netflixVideoId: episode.netflixVideoId,
        linkSource: episode.netflixVideoId === null ? null : episode.linkSource,
      }
      const recordSet = () =>
        recordFor(title, 'cowatch_title.link_set', {
          cowatchEpisodeId: episode.cowatchEpisodeId,
          cumulativeNumber: episode.cumulativeNumber,
          from,
          to: { netflixVideoId, linkSource: 'MANUAL' },
          provider: 'NETFLIX',
          ...collectorOf(extensionVersion),
        })
      // 그 칸의 자동 링크·사라진 링크와 같은 ID — 출처 그대로 직접 링크로(owner를 보지 않는다).
      if (episode.netflixVideoId === netflixVideoId) {
        if (episode.linkSource === 'MANUAL') return write(title)
        episode.linkSource = 'MANUAL'
        recordSet()
        return write(title)
      }
      if (episode.goneVideoId === netflixVideoId) {
        if (usedElsewhere) {
          return problem(
            409,
            'netflix-episode-in-use',
            'netflix episode in use',
          )
        }
        episode.netflixVideoId = netflixVideoId
        episode.goneVideoId = null
        episode.linkSource = 'MANUAL'
        recordSet()
        return write(title)
      }
      if (owner === null) return invalidBody('ownerNetflixTitleId is required')
      if (episode.netflixVideoId !== null || usedElsewhere) {
        return problem(409, 'netflix-episode-in-use', 'netflix episode in use')
      }
      const attached = title.netflixTitles.find(
        (row) => row.netflixTitleId === owner.data,
      )
      if (!attached) return rejected('OTHER_TITLE')
      episode.netflixVideoId = netflixVideoId
      episode.netflixTitleId = attached.netflixTitleId
      episode.linkSource = 'MANUAL'
      episode.goneVideoId = null
      attached.leftoverVideoIds = attached.leftoverVideoIds.filter(
        (leftover) => leftover !== netflixVideoId,
      )
      recordSet()
      return write(title)
    },
  ),

  http.delete(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId/netflix-link',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const episode = title.episodes.find(
        (row) => String(row.cowatchEpisodeId) === params.cowatchEpisodeId,
      )
      if (!episode) return episodeNotFound()
      if (episode.netflixVideoId === null && episode.goneVideoId === null) {
        return write(title)
      }
      const from = {
        netflixVideoId: episode.netflixVideoId,
        linkSource: episode.linkSource,
        goneVideoId: episode.goneVideoId,
      }
      episode.netflixVideoId = null
      episode.netflixTitleId = null
      episode.linkSource = null
      episode.goneVideoId = null
      recordFor(title, 'cowatch_title.link_clear', {
        cowatchEpisodeId: episode.cowatchEpisodeId,
        cumulativeNumber: episode.cumulativeNumber,
        from,
        to: { netflixVideoId: null, linkSource: null },
        provider: 'NETFLIX',
      })
      return write(title)
    },
  ),

  http.get(
    '*/v1/cowatch-titles/:cowatchTitleId/episode-link-suggestions',
    ({ params, request }) => {
      // 서버 순서: `animeId` 검사(400) → 작품 404 → 우리 작품 404.
      const animeId = positiveInt(
        new URL(request.url).searchParams.get('animeId'),
      )
      if (animeId === null) {
        return problem(
          400,
          'invalid-query',
          'animeId must be a positive integer',
        )
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (animeId > MAX_MOCK_ANIME_ID) {
        return problem(404, 'anime-not-found', 'anime does not exist')
      }
      const ours = animeEpisodesOf(animeId)
      const usedByOther = new Map<number, number>()
      for (const other of titles) {
        if (other === title || other.anime?.animeId !== animeId) continue
        for (const episode of other.episodes) {
          if (episode.episodeId !== null) {
            usedByOther.set(episode.episodeId, other.cowatchTitleId)
          }
        }
      }
      // M = 다른 같이보기 작품이 쓴 우리 통산 번호의 최댓값. 같이보기 k화 ↔ 우리 (M + k)화.
      const offset = Math.max(
        0,
        ...ours
          .filter((row) => usedByOther.has(row.episodeId))
          .map((row) => row.absoluteNumber),
      )
      const byCumulative = new Map(
        title.episodes.map((episode) => [episode.cumulativeNumber, episode]),
      )
      return HttpResponse.json({
        anime: { animeId, registrationTmdbId: registrationTmdbIdOf(animeId) },
        rows: ours.map((row) => {
          const usedBy = usedByOther.get(row.episodeId) ?? null
          const current =
            title.episodes.find(
              (episode) => episode.episodeId === row.episodeId,
            )?.cowatchEpisodeId ?? null
          return {
            episodeId: row.episodeId,
            absoluteNumber: row.absoluteNumber,
            seasonNumber: row.seasonNumber,
            episodeNumber: row.episodeNumber,
            suggestedCowatchEpisodeId:
              usedBy === null
                ? (byCumulative.get(row.absoluteNumber - offset)
                    ?.cowatchEpisodeId ?? null)
                : null,
            currentCowatchEpisodeId: current,
            usedByCowatchTitleId: usedBy,
          }
        }),
      })
    },
  ),

  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/episode-links',
    async ({ params, request }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const body = await readJson(request)
      // 키가 없으면 null과 같다(서버 `Long animeId`).
      const animeId = body.animeId ?? null
      const links = body.links
      const invalid = () =>
        problem(400, 'invalid-request', 'invalid episode links body')
      if (!Array.isArray(links)) return invalid()
      const pairs = links as {
        cowatchEpisodeId?: unknown
        episodeId?: unknown
      }[]
      if (
        pairs.some(
          (pair) =>
            typeof pair?.cowatchEpisodeId !== 'number' ||
            typeof pair.episodeId !== 'number',
        ) ||
        (animeId === null && pairs.length > 0) ||
        (animeId !== null && typeof animeId !== 'number')
      ) {
        return invalid()
      }
      if (typeof animeId === 'number' && animeId > MAX_MOCK_ANIME_ID) {
        return problem(404, 'anime-not-found', 'anime does not exist')
      }
      const ours =
        typeof animeId === 'number'
          ? new Set(animeEpisodesOf(animeId).map((row) => row.episodeId))
          : new Set<number>()
      const typed = pairs as { cowatchEpisodeId: number; episodeId: number }[]
      if (
        typed.some(
          (pair) =>
            !title.episodes.some(
              (episode) => episode.cowatchEpisodeId === pair.cowatchEpisodeId,
            ) || !ours.has(pair.episodeId),
        )
      ) {
        return invalid()
      }
      const cowatchIds = typed.map((pair) => pair.cowatchEpisodeId)
      const episodeIds = typed.map((pair) => pair.episodeId)
      const usedElsewhere = titles.some(
        (other) =>
          other !== title &&
          other.episodes.some(
            (episode) =>
              episode.episodeId !== null &&
              episodeIds.includes(episode.episodeId),
          ),
      )
      if (
        new Set(cowatchIds).size !== cowatchIds.length ||
        new Set(episodeIds).size !== episodeIds.length ||
        usedElsewhere
      ) {
        return problem(409, 'episode-link-conflict', 'episode link conflict')
      }
      const fromAnimeId = title.anime?.animeId ?? null
      const desired = new Map(
        typed.map((pair) => [pair.cowatchEpisodeId, pair.episodeId]),
      )
      const changedCount = title.episodes.filter(
        (episode) =>
          episode.episodeId !== (desired.get(episode.cowatchEpisodeId) ?? null),
      ).length
      // 바뀐 짝도 작품도 없으면 무변경이다 — 이력을 남기지 않는다(서버 `unchanged`).
      if (changedCount === 0 && fromAnimeId === animeId) return write(title)
      for (const episode of title.episodes) {
        episode.episodeId = desired.get(episode.cowatchEpisodeId) ?? null
      }
      title.anime =
        typeof animeId === 'number'
          ? { animeId, registrationTmdbId: registrationTmdbIdOf(animeId) }
          : null
      recordFor(title, 'cowatch_title.episode_links_update', {
        animeId: { from: fromAnimeId, to: animeId },
        linkedCount: typed.length,
        changedCount,
      })
      return write(title)
    },
  ),

  ...posterHandlers('cover'),
  ...posterHandlers('banner'),

  // TMDB 배경 목록(#27) — 언어 없는 배경, 대표 배경이 첫 자리. 쓰기·이력 없음.
  http.get(
    '*/v1/cowatch-titles/:cowatchTitleId/tmdb-backdrops',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      return HttpResponse.json({ backdrops: backdropsOf(title) })
    },
  ),

  // 정기 갱신 켜고 끄기(#33, SD-40) — 같은 값이면 아무것도 바꾸지 않고 이력도 없다.
  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/auto-refresh',
    async ({ params, request }) => {
      // 본문 검사(400)가 작품 조회(404)보다 먼저다 — 서버 순서.
      const { autoRefresh } = await readJson(request)
      if (typeof autoRefresh !== 'boolean') {
        return problem(400, 'invalid-request', 'autoRefresh must be a boolean')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (title.autoRefresh !== autoRefresh) {
        title.autoRefresh = autoRefresh
        recordFor(
          title,
          autoRefresh
            ? 'cowatch_title.auto_refresh_on'
            : 'cowatch_title.auto_refresh_off',
          null,
        )
      }
      return write(title)
    },
  ),

  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/publication',
    async ({ params, request }) => {
      // 본문 검사(400)가 작품 조회(404)보다 먼저다 — 서버 순서.
      const { published } = await readJson(request)
      if (typeof published !== 'boolean') {
        return problem(400, 'invalid-request', 'published must be a boolean')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const unselectableEpisodes = published
        ? [...title.episodes]
            .sort((a, b) => a.cumulativeNumber - b.cumulativeNumber)
            .filter((episode) => !hasLink(episode))
            .map((episode) => ({
              cowatchEpisodeId: episode.cowatchEpisodeId,
              cumulativeNumber: episode.cumulativeNumber,
              seasonNumber: episode.seasonNumber,
              episodeNumber: episode.episodeNumber,
              reason: episode.goneVideoId !== null ? 'GONE' : 'NO_LINK',
            }))
        : []
      if (title.published !== published) {
        title.published = published
        recordFor(
          title,
          published ? 'cowatch_title.publish' : 'cowatch_title.unpublish',
          published ? { unselectableCount: unselectableEpisodes.length } : null,
        )
      }
      return HttpResponse.json({
        result: toDetail(title),
        unselectableEpisodes,
      })
    },
  ),
]

/**
 * 픽스처의 우리 작품 3(프리렌) — ③ 우리 작품 고르기가 부르는 대시보드 검색·머리 조회에 싣는다.
 *
 * 실서버도 ③에 같은 두 경로(`GET /v1/anime/search`·`GET /v1/anime/{id}`)를 쓰고 모양도 같다. 대시보드
 * 목(`handlers.ts`)에는 이 작품이 없어 dev에서 ③ 검색이 비었다. 공용 목의 작품 목록은 대시보드
 * 건수·정렬 테스트가 물고 있어 늘리지 않고, 여기서 3번만 답하고 나머지는 흘린다(`undefined` →
 * 다음 핸들러). 이 배열이 `handlers.ts`의 두 핸들러보다 앞에 펼쳐져야 한다.
 */
/* ─────────────── TVING (SPEC-FDH-409-admin §3.1~§3.5·§5.2 흉내) ─────────────── */

/** T1 — 목의 공개 설정. 값은 [미정 — 작업 0 ③]이라 모양만 맞춘 자리 값이다. */
export const MOCK_TVING_CONFIG = {
  apiKey: 'mockTvingApiKey',
  fixedParams: { mockParam: 'MOCKVALUE01' },
}

const TVING_SECONDS_MAX = 86_400
const tvingSecondsSchema = z.number().int().min(0).max(TVING_SECONDS_MAX)
/** 서버는 시작 = 끝(빈 구간)을 받아 두 칸을 비워 저장한다 — 확장 규약보다 너그럽다(§3.2). */
const tvingRangeBodySchema = z
  .tuple([tvingSecondsSchema, tvingSecondsSchema])
  .refine(([start, end]) => start <= end)

const tvingEpisodeBodySchema = z.object({
  videoId: tvingVideoIdSchema,
  number: z.number().int().min(0).max(100_000),
  title: z.string().min(1).max(500).nullable(),
  runtimeSec: z.number().int().min(1).max(TVING_SECONDS_MAX).nullable(),
  openingSec: tvingRangeBodySchema.nullable(),
  recapSec: tvingRangeBodySchema.nullable(),
})

const tvingCollectedBodySchema = z
  .object({
    tvingTitleId: tvingTitleIdSchema,
    bundleCode: tvingBundleCodeSchema.nullable(),
    seasonNo: z.number().int().min(0).max(10_000).nullable(),
    title: z.string().min(1).max(500).nullable(),
    episodes: z.array(tvingEpisodeBodySchema),
  })
  .refine(
    (collected) =>
      new Set(collected.episodes.map((episode) => episode.videoId)).size ===
      collected.episodes.length,
  )
type TvingCollectedBody = z.infer<typeof tvingCollectedBodySchema>

/** 작품 사이 겹침·회차 합(§3.2) — 같은 작품 두 번, 작품 사이 `videoId` 겹침, 회차 합 5,001개 이상 금지. */
function isDisjoint(collected: TvingCollectedBody[]) {
  const titleIds = collected.map((one) => one.tvingTitleId)
  const videoIds = collected.flatMap((one) =>
    one.episodes.map((episode) => episode.videoId),
  )
  return (
    new Set(titleIds).size === titleIds.length &&
    new Set(videoIds).size === videoIds.length &&
    videoIds.length <= 5_000
  )
}

const tvingTitlesBodySchema = z
  .object({
    titles: z
      .array(
        z.object({
          collected: tvingCollectedBodySchema,
          version: z.enum(['SUB', 'DUB']),
          startCowatchEpisodeId: z.number().int().min(1).nullable(),
        }),
      )
      .min(1)
      .max(100),
    extensionVersion: z.string(),
  })
  .refine(
    (body) =>
      new Set(body.titles.map((row) => row.version)).size === 1 &&
      isDisjoint(body.titles.map((row) => row.collected)),
  )

/** 빈 구간(시작 = 끝)은 저장 전에 비운다(§3.2). */
function storedRange(
  range: readonly [number, number] | null,
): [number, number] | null {
  return range === null || range[0] === range[1] ? null : [range[0], range[1]]
}

function tvingInputRejected(reason: string, tvingTitleId: string | null) {
  return problem(422, 'tving-input-rejected', `rejected: ${reason}`, {
    reason,
    tvingTitleId,
  })
}

function tvingEpisodeInUse() {
  return problem(409, 'tving-episode-in-use', 'tving episode in use')
}

/**
 * T6 영화(SD-40, A54·A57) — 붙은 TVING 작품 행이 없으면 영화 코드로 만들고(`MANUAL`·판) 직접 링크를
 * 넣는다(이력 `tving_attach` → `link_set`). 붙은 행이 같은 영화면 링크만(판은 그대로), 다른 영화면 422
 * `OTHER_TITLE`. 그 칸에 다른 코드가 있거나 다른 같이보기 작품이 쓰면 409.
 */
function setMovieTvingLink(
  title: MockCowatchTitle,
  episode: MockEpisode,
  body: {
    videoId: string
    version: 'SUB' | 'DUB'
    runtimeSec: number | null
    extensionVersion: string
  },
) {
  const attached = title.tvingTitles.find(
    (row) => row.tvingTitleId === body.videoId,
  )
  if (title.tvingTitles.length > 0 && !attached) {
    return tvingInputRejected('OTHER_TITLE', null)
  }
  const current = episode.tving
  if (current !== null && current.videoId === body.videoId) {
    if (current.linkSource === 'MANUAL') return write(title)
  } else if (
    (current !== null && current.videoId !== null) ||
    otherTitlesUsingTving(title, body.videoId)
  ) {
    return tvingEpisodeInUse()
  }
  const collector = collectorOf(body.extensionVersion)
  if (!attached) {
    title.tvingTitles = [
      {
        tvingTitleId: body.videoId,
        foundBy: 'MANUAL',
        version: body.version,
        bundleCode: null,
        startCowatchEpisodeId: null,
        titleMismatch: false,
        leftoverVideoIds: [],
      },
    ]
    recordFor(title, 'cowatch_title.tving_attach', {
      tvingTitleId: body.videoId,
      version: body.version,
      bundleCode: null,
      startCowatchEpisodeId: null,
      titleMismatch: false,
      // 링크는 뒤 link_set 줄이 남긴다 — 끼우기로 이은 회차는 없다(백엔드와 같음).
      linked: 0,
      gone: [],
      returned: [],
      leftover: 0,
      inUseSkipped: 0,
      ...collector,
    })
  }
  episode.tving = {
    videoId: body.videoId,
    titleId: body.videoId,
    linkSource: 'MANUAL',
    goneVideoId: null,
    runtimeSec: body.runtimeSec,
    openingSec: null,
    recapSec: null,
  }
  recordFor(title, 'cowatch_title.link_set', {
    cowatchEpisodeId: episode.cowatchEpisodeId,
    cumulativeNumber: episode.cumulativeNumber,
    from: {
      videoId: current?.videoId ?? null,
      linkSource: current?.videoId == null ? null : current.linkSource,
    },
    to: { videoId: body.videoId, linkSource: 'MANUAL' },
    provider: 'TVING',
    ...collector,
  })
  return write(title)
}

/** 다른 같이보기 작품이 그 TVING 회차를 쓰는가 — 살아 있는 링크만 유일 제약에 걸린다. */
function otherTitlesUsingTving(title: MockCowatchTitle, videoId: string) {
  return titles.some(
    (other) =>
      other.cowatchTitleId !== title.cowatchTitleId &&
      other.episodes.some((episode) => episode.tving?.videoId === videoId),
  )
}

/** 정규화한 TVING 제목이 TMDB 한·영 이름 하나로 시작하면 같다. 제목이 없으면 같다(§5.6). */
function isTvingTitleMismatch(
  title: MockCowatchTitle,
  tvingTitle: string | null,
) {
  if (tvingTitle === null) return false
  const tving = normalize(tvingTitle)
  return ![title.titleKo, title.titleEn].some(
    (name) => name !== null && tving.startsWith(normalize(name)),
  )
}

function sortedEpisodes(episodes: MockEpisode[]) {
  return [...episodes].sort((a, b) => a.cumulativeNumber - b.cumulativeNumber)
}

/** 채울 수 있는 빈 행 — TVING 링크 행(사라짐 포함)이 없고 TMDB에서 빠지지 않은 회차(§5.2). */
function isTvingFillable(episode: MockEpisode) {
  return episode.tving === null && !episode.tmdbMissing
}

/**
 * 시작 커서(§5.2 표) — 저장한 시작 회차가 살아 있으면 그 회차, 아니면 붙인 순서 바로 앞 TVING 작품이
 * 출처인 링크 행(링크·사라짐) 중 가장 뒤 회차의 다음, 앞 작품 행이 없으면 앞 작품의 시작, 앞 작품이 없으면
 * 통산 1.
 */
function tvingStartIndex(
  episodes: MockEpisode[],
  attached: readonly MockTvingAttached[],
  index: number,
): number {
  const row = attached[index]
  if (row.startCowatchEpisodeId !== null) {
    const stored = episodes.findIndex(
      (episode) => episode.cowatchEpisodeId === row.startCowatchEpisodeId,
    )
    if (stored >= 0) return stored
  }
  if (index === 0) return 0
  const previous = attached[index - 1].tvingTitleId
  let last = -1
  episodes.forEach((episode, position) => {
    if (episode.tving?.titleId === previous) last = position
  })
  return last >= 0 ? last + 1 : tvingStartIndex(episodes, attached, index - 1)
}

interface TvingFill {
  startIndex: number
  pairs: { cowatchEpisodeId: number; videoId: string }[]
  leftover: string[]
  inUseSkipped: number
}

/** §5.2 3단계 채우기 — 커서부터 빈 행을 차례로 채운다. 이미 끼운 회차는 닻이다. `episodes`를 고친다. */
function fillTving(
  title: MockCowatchTitle,
  episodes: MockEpisode[],
  attached: readonly MockTvingAttached[],
  index: number,
  collected: TvingCollectedBody,
): TvingFill {
  const startIndex = tvingStartIndex(episodes, attached, index)
  const fill: TvingFill = {
    startIndex,
    pairs: [],
    leftover: [],
    inUseSkipped: 0,
  }
  let cursor = startIndex
  for (const item of collected.episodes) {
    const own = episodes.findIndex(
      (episode) => episode.tving?.videoId === item.videoId,
    )
    if (own >= 0) {
      cursor = own + 1
      continue
    }
    if (otherTitlesUsingTving(title, item.videoId)) {
      fill.inUseSkipped += 1
      continue
    }
    let slot = cursor
    while (slot < episodes.length && !isTvingFillable(episodes[slot])) {
      slot += 1
    }
    if (slot >= episodes.length) {
      fill.leftover.push(item.videoId)
      continue
    }
    episodes[slot].tving = {
      videoId: item.videoId,
      titleId: collected.tvingTitleId,
      linkSource: 'AUTO',
      goneVideoId: null,
      runtimeSec: item.runtimeSec,
      openingSec: storedRange(item.openingSec),
      recapSec: storedRange(item.recapSec),
    }
    fill.pairs.push({
      cowatchEpisodeId: episodes[slot].cowatchEpisodeId,
      videoId: item.videoId,
    })
    cursor = slot + 1
  }
  return fill
}

type TvingTitlesBody = z.infer<typeof tvingTitlesBodySchema>

/**
 * 미리보기·붙이기 공통 검사(§3.2 서비스 순서) — 본문 400 → 작품 404 → 영화 422 → 시작 회차 400 →
 * 이미 붙음 409 → 판 409. 통과하면 null.
 */
function checkTvingTitles(title: MockCowatchTitle, body: TvingTitlesBody) {
  if (title.kind === 'MOVIE') return tvingInputRejected('MOVIE', null)
  for (const row of body.titles) {
    if (
      row.startCowatchEpisodeId !== null &&
      !title.episodes.some(
        (episode) => episode.cowatchEpisodeId === row.startCowatchEpisodeId,
      )
    ) {
      return invalidBody('startCowatchEpisodeId is invalid')
    }
  }
  for (const row of body.titles) {
    if (
      title.tvingTitles.some(
        (attached) => attached.tvingTitleId === row.collected.tvingTitleId,
      )
    ) {
      return problem(
        409,
        'tving-title-already-attached',
        'tving title already attached',
        { tvingTitleId: row.collected.tvingTitleId },
      )
    }
  }
  const attachedVersion = title.tvingTitles[0]?.version
  if (
    attachedVersion !== undefined &&
    body.titles.some((row) => row.version !== attachedVersion)
  ) {
    return problem(409, 'tving-version-conflict', 'tving version conflict', {
      version: attachedVersion,
    })
  }
  return null
}

/** 요청 작품을 붙인 순서 뒤에 붙였을 때의 붙은 작품 목록. */
function attachedWith(title: MockCowatchTitle, body: TvingTitlesBody) {
  return [
    ...title.tvingTitles,
    ...body.titles.map((row) => ({
      tvingTitleId: row.collected.tvingTitleId,
      foundBy: 'SEARCH' as const,
      version: row.version,
      bundleCode: row.collected.bundleCode,
      startCowatchEpisodeId: row.startCowatchEpisodeId,
      titleMismatch: isTvingTitleMismatch(title, row.collected.title),
      leftoverVideoIds: [] as string[],
    })),
  ]
}

function tvingEpisodeTitlesOf(collected: TvingCollectedBody[]) {
  return collected.flatMap((one) =>
    one.episodes.flatMap((episode) =>
      episode.title === null
        ? []
        : [{ videoId: episode.videoId, title: episode.title }],
    ),
  )
}

async function readTvingTitlesBody(request: Request) {
  const parsed = tvingTitlesBodySchema.safeParse(await readJson(request))
  if (!parsed.success) return null
  return readExtensionVersion(parsed.data.extensionVersion) === null
    ? null
    : parsed.data
}

const TVING_REPORTED_CODES = [
  'tving-unavailable',
  'tving-changed',
  'collect-timeout',
  'tving-input-rejected',
]

function findEpisode(
  title: MockCowatchTitle,
  rawId: string | readonly string[] | undefined,
) {
  return title.episodes.find((row) => String(row.cowatchEpisodeId) === rawId)
}

const tvingConfigHandlers: RequestHandler[] = [
  // 리터럴 경로라 `/:cowatchTitleId`보다 먼저 맞아야 한다(§3.1).
  http.get('*/v1/cowatch-titles/tving-config', () =>
    HttpResponse.json(MOCK_TVING_CONFIG),
  ),
]

const tvingHandlers: RequestHandler[] = [
  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/tving-previews',
    async ({ params, request }) => {
      const body = await readTvingTitlesBody(request)
      if (body === null) return invalidBody('tving titles body is invalid')
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const rejected = checkTvingTitles(title, body)
      if (rejected) return rejected
      // 쓰기 없음 — 메모리 사본에 앞 작품 결과를 반영하며 차례로 센다(§5.2).
      const episodes = sortedEpisodes(structuredClone(title.episodes))
      const emptyEpisodeCount = episodes.filter(isTvingFillable).length
      const attached = attachedWith(title, body)
      const preview: TvingPreview = {
        titles: body.titles.map((row, offset) => {
          const index = title.tvingTitles.length + offset
          const fill = fillTving(
            title,
            episodes,
            attached,
            index,
            row.collected,
          )
          return {
            tvingTitleId: row.collected.tvingTitleId,
            title: row.collected.title ?? `TVING ${row.collected.tvingTitleId}`,
            titleMismatch: attached[index].titleMismatch,
            startCowatchEpisodeId:
              episodes[fill.startIndex]?.cowatchEpisodeId ?? null,
            pairs: fill.pairs,
            leftoverCount: fill.leftover.length,
            inUseSkipped: fill.inUseSkipped,
          }
        }),
        emptyEpisodeCount,
      }
      return HttpResponse.json(preview)
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/tving-titles',
    async ({ params, request }) => {
      const body = await readTvingTitlesBody(request)
      if (body === null) return invalidBody('tving titles body is invalid')
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const rejected = checkTvingTitles(title, body)
      if (rejected) return rejected
      const extensionVersion = body.extensionVersion
      const attached = attachedWith(title, body)
      const episodes = sortedEpisodes(title.episodes)
      const summary = {
        linked: 0,
        gone: [] as number[],
        returned: [] as number[],
        leftover: 0,
        inUseSkipped: 0,
      }
      title.tvingTitles = attached
      body.titles.forEach((row, offset) => {
        const index = attached.length - body.titles.length + offset
        const fill = fillTving(title, episodes, attached, index, row.collected)
        attached[index].leftoverVideoIds = fill.leftover
        summary.linked += fill.pairs.length
        summary.leftover += fill.leftover.length
        summary.inUseSkipped += fill.inUseSkipped
        recordFor(title, 'cowatch_title.tving_attach', {
          tvingTitleId: row.collected.tvingTitleId,
          version: row.version,
          bundleCode: row.collected.bundleCode,
          startCowatchEpisodeId: row.startCowatchEpisodeId,
          titleMismatch: attached[index].titleMismatch,
          linked: fill.pairs.length,
          gone: [],
          returned: [],
          leftover: fill.leftover.length,
          inUseSkipped: fill.inUseSkipped,
          ...collectorOf(extensionVersion),
        })
      })
      return HttpResponse.json({
        result: toDetail(title),
        summary,
        tvingEpisodeTitles: tvingEpisodeTitlesOf(
          body.titles.map((row) => row.collected),
        ),
      })
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/tving-refresh',
    async ({ params, request }) => {
      const raw = await readJson(request)
      const parsed = z
        .object({
          collected: z.array(tvingCollectedBodySchema).min(1).max(100),
          extensionVersion: z.string(),
        })
        .safeParse(raw)
      if (
        !parsed.success ||
        readExtensionVersion(parsed.data.extensionVersion) === null ||
        !isDisjoint(parsed.data.collected)
      ) {
        return invalidBody('tving refresh body is invalid')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      // 영화는 다시 수집하지 않는다 — 직접 넣은 영화 링크가 있어도 422(SD-40, A59).
      if (title.kind === 'MOVIE') return tvingInputRejected('MOVIE', null)
      const uploaded = parsed.data.collected
      const summary = {
        linked: 0,
        gone: [] as number[],
        returned: [] as number[],
        leftover: 0,
        inUseSkipped: 0,
      }
      // 붙은 TVING 작품이 없으면 빈 요약 — 쓰기·이력 없음.
      if (title.tvingTitles.length === 0) {
        return HttpResponse.json({
          result: toDetail(title),
          summary,
          tvingEpisodeTitles: [],
        })
      }
      const byTitle = new Map(uploaded.map((one) => [one.tvingTitleId, one]))
      if (title.tvingTitles.some((row) => !byTitle.has(row.tvingTitleId))) {
        return invalidBody('collected misses an attached tving title')
      }
      const listed = new Map(
        [...byTitle].map(([tvingTitleId, one]) => [
          tvingTitleId,
          new Map(one.episodes.map((episode) => [episode.videoId, episode])),
        ]),
      )
      const episodes = sortedEpisodes(title.episodes)
      // 1단계 사라짐 — 출처 작품 목록에 없으면 자동·직접 모두 사라진다(SD-15).
      for (const episode of episodes) {
        const link = episode.tving
        if (link === null || link.videoId === null) continue
        const list = listed.get(link.titleId)
        if (list === undefined || list.has(link.videoId)) continue
        link.goneVideoId = link.videoId
        link.videoId = null
        summary.gone.push(episode.cumulativeNumber)
      }
      // 2단계 돌아옴 — 목록에 다시 있으면 그 칸으로.
      for (const episode of episodes) {
        const link = episode.tving
        if (link === null || link.goneVideoId === null) continue
        const goneId = link.goneVideoId
        if (!listed.get(link.titleId)?.has(goneId)) continue
        if (
          episodes.some((row) => row.tving?.videoId === goneId) ||
          otherTitlesUsingTving(title, goneId)
        ) {
          continue
        }
        link.videoId = goneId
        link.goneVideoId = null
        summary.returned.push(episode.cumulativeNumber)
      }
      // 목록에 있는 링크는 길이·구간을 목록 값으로 덮는다.
      for (const episode of episodes) {
        const link = episode.tving
        if (link === null || link.videoId === null) continue
        const item = listed.get(link.titleId)?.get(link.videoId)
        if (item === undefined) continue
        link.runtimeSec = item.runtimeSec
        link.openingSec = storedRange(item.openingSec)
        link.recapSec = storedRange(item.recapSec)
      }
      // 3단계 채우기 — 붙인 순서대로 시작 커서를 다시 계산한다(LD-13).
      title.tvingTitles.forEach((attached, index) => {
        const one = byTitle.get(attached.tvingTitleId)
        if (one === undefined) return
        const fill = fillTving(title, episodes, title.tvingTitles, index, one)
        attached.leftoverVideoIds = fill.leftover
        summary.linked += fill.pairs.length
        summary.leftover += fill.leftover.length
        summary.inUseSkipped += fill.inUseSkipped
      })
      summary.gone.sort((a, b) => a - b)
      summary.returned.sort((a, b) => a - b)
      // TVING 상태 행만 성공으로 — 넷플릭스·TMDB 실패는 그대로다(SD-14).
      title.ottErrors.TVING = null
      title.ottCollectedAt.TVING = now()
      title.lastCollectedAt = now()
      title.lastCollectedBy = actor()
      if (
        summary.linked > 0 ||
        summary.gone.length > 0 ||
        summary.returned.length > 0
      ) {
        recordFor(title, 'cowatch_title.tving_refresh', {
          ...summary,
          ...collectorOf(parsed.data.extensionVersion),
        })
      }
      return HttpResponse.json({
        result: toDetail(title),
        summary,
        tvingEpisodeTitles: tvingEpisodeTitlesOf(uploaded),
      })
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/tving-refresh-failures',
    async ({ params, request }) => {
      const body = await readJson(request)
      const extensionVersion = readExtensionVersion(body.extensionVersion)
      const { code } = body
      const reason = body.reason ?? null
      const tvingTitleId = body.tvingTitleId ?? null
      const isValid =
        extensionVersion !== null &&
        typeof code === 'string' &&
        TVING_REPORTED_CODES.includes(code) &&
        (code === 'tving-input-rejected'
          ? reason === 'NOT_FOUND'
          : reason === null) &&
        (tvingTitleId === null
          ? code === 'collect-timeout'
          : tvingTitleIdSchema.safeParse(tvingTitleId).success)
      if (!isValid) return invalidBody('failure report is invalid')
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      if (title.kind === 'MOVIE') return tvingInputRejected('MOVIE', null)
      if (title.tvingTitles.length === 0) {
        return invalidBody('no tving title is attached')
      }
      if (
        tvingTitleId !== null &&
        !title.tvingTitles.some((row) => row.tvingTitleId === tvingTitleId)
      ) {
        return invalidBody('tving title is not attached')
      }
      title.ottErrors.TVING = {
        code,
        message: `reported by admin extension: ${code}${reason === null ? '' : ` ${String(reason)}`}`,
        at: now(),
      }
      title.lastCollectedAt = now()
      title.lastCollectedBy = actor()
      recordFor(title, 'cowatch_title.tving_refresh', {
        outcome: 'FAILED',
        stage: 'TVING',
        code,
        ...(tvingTitleId === null ? {} : { tvingTitleId }),
        ...(reason === null ? {} : { reason }),
        ...collectorOf(extensionVersion),
      })
      return write(title)
    },
  ),

  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId/tving-link',
    async ({ params, request }) => {
      // 서버 순서(§3.2 T6): 본문 400 → 회차 404 → TVING 작품 없음 422 → (자동·사라진 코드가 아니면) owner
      // 없음 400·칸 참 409 → 다른 칸·다른 작품이 씀 409 → 안 붙은 owner 422. 영화는 `setMovieTvingLink`.
      const raw = await readJson(request)
      const parsed = z
        .object({
          videoId: z.union([tvingVideoIdSchema, tvingMovieIdSchema]),
          ownerTvingTitleId: z
            .union([tvingTitleIdSchema, tvingMovieIdSchema])
            .nullable(),
          runtimeSec: z.number().int().min(1).max(TVING_SECONDS_MAX).nullable(),
          openingSec: tvingRangeBodySchema.nullable(),
          recapSec: tvingRangeBodySchema.nullable(),
          version: tvingVersionSchema.nullable().optional(),
          extensionVersion: z.string(),
        })
        .safeParse(raw)
      if (
        !parsed.success ||
        readExtensionVersion(parsed.data.extensionVersion) === null
      ) {
        return invalidBody('tving link body is invalid')
      }
      const body = parsed.data
      const title = findTitle(params.cowatchTitleId)
      // 작품 종류마다 칸 규칙(A55·A56) — 영화는 M 코드·같은 owner·판 필수, TV는 E 코드·P owner·판 없음.
      if (title?.kind === 'MOVIE') {
        if (
          !tvingMovieIdSchema.safeParse(body.videoId).success ||
          body.ownerTvingTitleId !== body.videoId ||
          body.version == null
        ) {
          return invalidBody('tving movie link body is invalid')
        }
      } else if (
        !tvingVideoIdSchema.safeParse(body.videoId).success ||
        (body.ownerTvingTitleId !== null &&
          !tvingTitleIdSchema.safeParse(body.ownerTvingTitleId).success) ||
        body.version != null
      ) {
        return invalidBody('tving link body is invalid')
      }
      if (!title) return titleNotFound()
      const episode = findEpisode(title, params.cowatchEpisodeId)
      if (!episode) return episodeNotFound()
      if (title.kind === 'MOVIE') {
        return setMovieTvingLink(title, episode, {
          videoId: body.videoId,
          version: body.version ?? 'SUB',
          runtimeSec: body.runtimeSec,
          extensionVersion: body.extensionVersion,
        })
      }
      if (title.tvingTitles.length === 0) {
        return tvingInputRejected('NO_ATTACHED_TITLE', null)
      }
      const usedElsewhere =
        title.episodes.some(
          (row) => row !== episode && row.tving?.videoId === body.videoId,
        ) || otherTitlesUsingTving(title, body.videoId)
      const current = episode.tving
      const from = {
        videoId: current?.videoId ?? null,
        linkSource: current?.videoId == null ? null : current.linkSource,
      }
      const lengths = {
        runtimeSec: body.runtimeSec,
        openingSec: storedRange(body.openingSec),
        recapSec: storedRange(body.recapSec),
      }
      const recordSet = () =>
        recordFor(title, 'cowatch_title.link_set', {
          cowatchEpisodeId: episode.cowatchEpisodeId,
          cumulativeNumber: episode.cumulativeNumber,
          from,
          to: { videoId: body.videoId, linkSource: 'MANUAL' },
          provider: 'TVING',
          ...collectorOf(body.extensionVersion),
        })
      // 그 칸의 자동·사라진 코드와 같다 — 출처 그대로 직접 링크로(owner를 보지 않는다).
      if (current !== null && current.videoId === body.videoId) {
        if (current.linkSource === 'MANUAL') return write(title)
        episode.tving = { ...current, ...lengths, linkSource: 'MANUAL' }
        recordSet()
        return write(title)
      }
      if (current !== null && current.goneVideoId === body.videoId) {
        if (usedElsewhere) return tvingEpisodeInUse()
        episode.tving = {
          ...current,
          ...lengths,
          videoId: body.videoId,
          goneVideoId: null,
          linkSource: 'MANUAL',
        }
        recordSet()
        return write(title)
      }
      if (body.ownerTvingTitleId === null) {
        return invalidBody('ownerTvingTitleId is required')
      }
      if ((current !== null && current.videoId !== null) || usedElsewhere) {
        return tvingEpisodeInUse()
      }
      const owner = title.tvingTitles.find(
        (row) => row.tvingTitleId === body.ownerTvingTitleId,
      )
      if (!owner)
        return tvingInputRejected('OTHER_TITLE', body.ownerTvingTitleId)
      episode.tving = {
        videoId: body.videoId,
        titleId: owner.tvingTitleId,
        linkSource: 'MANUAL',
        goneVideoId: null,
        ...lengths,
      }
      owner.leftoverVideoIds = owner.leftoverVideoIds.filter(
        (leftover) => leftover !== body.videoId,
      )
      recordSet()
      return write(title)
    },
  ),

  http.delete(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId/tving-link',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const episode = findEpisode(title, params.cowatchEpisodeId)
      if (!episode) return episodeNotFound()
      const current = episode.tving
      if (current === null) return write(title)
      episode.tving = null
      recordFor(title, 'cowatch_title.link_clear', {
        cowatchEpisodeId: episode.cowatchEpisodeId,
        cumulativeNumber: episode.cumulativeNumber,
        from: {
          videoId: current.videoId,
          linkSource: current.linkSource,
          goneVideoId: current.goneVideoId,
        },
        to: { videoId: null, linkSource: null },
        provider: 'TVING',
      })
      // 영화는 링크를 지우면 TVING 작품 행도 뗀다 — 상태는 「링크 있음·없음」 하나다(SD-40, A58).
      if (title.kind === 'MOVIE') {
        for (const attached of title.tvingTitles) {
          recordFor(title, 'cowatch_title.tving_detach', {
            tvingTitleId: attached.tvingTitleId,
            cleared: [],
            autoCount: 0,
            manualCount: 0,
          })
        }
        title.tvingTitles = []
        title.ottErrors.TVING = null
      }
      return write(title)
    },
  ),

  http.delete(
    '*/v1/cowatch-titles/:cowatchTitleId/tving-titles/:tvingTitleId',
    ({ params }) => {
      const tvingTitleId = String(params.tvingTitleId)
      const isMovieId = tvingMovieIdSchema.safeParse(tvingTitleId).success
      if (!tvingTitleIdSchema.safeParse(tvingTitleId).success && !isMovieId) {
        return invalidBody('tvingTitleId is invalid')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      // 영화 코드 경로는 영화 작품에서만 받는다(A60).
      if (isMovieId && title.kind !== 'MOVIE') {
        return invalidBody('tvingTitleId is invalid')
      }
      const attached = title.tvingTitles.find(
        (row) => row.tvingTitleId === tvingTitleId,
      )
      if (!attached) {
        return problem(
          404,
          'tving-title-not-attached',
          'tving title is not attached',
        )
      }
      const cleared: number[] = []
      let autoCount = 0
      let manualCount = 0
      for (const episode of sortedEpisodes(title.episodes)) {
        if (episode.tving?.titleId !== tvingTitleId) continue
        if (episode.tving.linkSource === 'MANUAL') manualCount += 1
        else autoCount += 1
        cleared.push(episode.cumulativeNumber)
        episode.tving = null
      }
      title.tvingTitles = title.tvingTitles.filter((row) => row !== attached)
      // 마지막 TVING 작품을 떼면 TVING 상태 행 실패도 비운다(§5.4).
      if (title.tvingTitles.length === 0) title.ottErrors.TVING = null
      recordFor(title, 'cowatch_title.tving_detach', {
        tvingTitleId,
        cleared,
        autoCount,
        manualCount,
      })
      return write(title)
    },
  ),
]

/* ─────────────── 쿠팡플레이 (cowatch-extension#66 계약서 §5.3 흉내) ─────────────── */

const COUPANG_PLAY_SECONDS_MAX = 86_400

const coupangPlayEpisodeBodySchema = z.object({
  videoId: coupangPlayVideoIdSchema,
  season: z.number().int().min(0).max(1_000),
  number: z.number().int().min(0).max(100_000),
  title: z.string().min(1).max(500).nullable(),
  runtimeSec: z.number().int().min(1).max(COUPANG_PLAY_SECONDS_MAX).nullable(),
})

const coupangPlayCollectedBodySchema = z
  .object({
    coupangPlayTitleId: coupangPlayTitleIdSchema,
    title: z.string().min(1).max(500).nullable(),
    episodes: z.array(coupangPlayEpisodeBodySchema),
  })
  .refine(
    (collected) =>
      new Set(collected.episodes.map((episode) => episode.videoId)).size ===
      collected.episodes.length,
  )
type CoupangPlayCollectedBody = z.infer<typeof coupangPlayCollectedBodySchema>

/** 작품 사이 겹침·회차 합 — 같은 작품 두 번, 작품 사이 `videoId` 겹침, 회차 합 5,001개 이상 금지. */
function isCoupangPlayDisjoint(collected: CoupangPlayCollectedBody[]) {
  const titleIds = collected.map((one) => one.coupangPlayTitleId)
  const videoIds = collected.flatMap((one) =>
    one.episodes.map((episode) => episode.videoId),
  )
  return (
    new Set(titleIds).size === titleIds.length &&
    new Set(videoIds).size === videoIds.length &&
    videoIds.length <= 5_000
  )
}

const coupangPlayTitlesBodySchema = z
  .object({
    titles: z
      .array(
        z.object({
          collected: coupangPlayCollectedBodySchema,
          startCowatchEpisodeId: z.number().int().min(1).nullable(),
        }),
      )
      .min(1)
      .max(100),
    extensionVersion: z.string(),
  })
  .refine((body) =>
    isCoupangPlayDisjoint(body.titles.map((row) => row.collected)),
  )
type CoupangPlayTitlesBody = z.infer<typeof coupangPlayTitlesBodySchema>

function coupangPlayInputRejected(
  reason: string,
  coupangPlayTitleId: string | null,
) {
  return problem(422, 'coupang-play-input-rejected', `rejected: ${reason}`, {
    reason,
    coupangPlayTitleId,
  })
}

function coupangPlayEpisodeInUse() {
  return problem(
    409,
    'coupang-play-episode-in-use',
    'coupang play episode in use',
  )
}

/** 다른 같이보기 작품이 그 쿠팡플레이 회차를 쓰는가 — 살아 있는 링크만 유일 제약에 걸린다. */
function otherTitlesUsingCoupangPlay(title: MockCowatchTitle, videoId: string) {
  return titles.some(
    (other) =>
      other.cowatchTitleId !== title.cowatchTitleId &&
      other.episodes.some(
        (episode) => episode.coupangPlay?.videoId === videoId,
      ),
  )
}

/** 채울 수 있는 빈 행 — 쿠팡플레이 링크 행(사라짐 포함)이 없고 TMDB에서 빠지지 않은 회차. */
function isCoupangPlayFillable(episode: MockEpisode) {
  return episode.coupangPlay == null && !episode.tmdbMissing
}

/** 시작 커서 — TVING `tvingStartIndex`와 같은 규칙. */
function coupangPlayStartIndex(
  episodes: MockEpisode[],
  attached: readonly MockCoupangPlayAttached[],
  index: number,
): number {
  const row = attached[index]
  if (row.startCowatchEpisodeId !== null) {
    const stored = episodes.findIndex(
      (episode) => episode.cowatchEpisodeId === row.startCowatchEpisodeId,
    )
    if (stored >= 0) return stored
  }
  if (index === 0) return 0
  const previous = attached[index - 1].coupangPlayTitleId
  let last = -1
  episodes.forEach((episode, position) => {
    if (episode.coupangPlay?.titleId === previous) last = position
  })
  return last >= 0
    ? last + 1
    : coupangPlayStartIndex(episodes, attached, index - 1)
}

interface CoupangPlayFill {
  startIndex: number
  pairs: { cowatchEpisodeId: number; videoId: string }[]
  leftover: string[]
  inUseSkipped: number
}

/** 채우기 — 커서부터 빈 행을 (시즌, 화) 순으로 차례로 채운다. 이미 끼운 회차는 닻이다. `episodes`를 고친다. */
function fillCoupangPlay(
  title: MockCowatchTitle,
  episodes: MockEpisode[],
  attached: readonly MockCoupangPlayAttached[],
  index: number,
  collected: CoupangPlayCollectedBody,
): CoupangPlayFill {
  const startIndex = coupangPlayStartIndex(episodes, attached, index)
  const fill: CoupangPlayFill = {
    startIndex,
    pairs: [],
    leftover: [],
    inUseSkipped: 0,
  }
  let cursor = startIndex
  for (const item of collected.episodes) {
    const own = episodes.findIndex(
      (episode) => episode.coupangPlay?.videoId === item.videoId,
    )
    if (own >= 0) {
      cursor = own + 1
      continue
    }
    if (otherTitlesUsingCoupangPlay(title, item.videoId)) {
      fill.inUseSkipped += 1
      continue
    }
    let slot = cursor
    while (slot < episodes.length && !isCoupangPlayFillable(episodes[slot])) {
      slot += 1
    }
    if (slot >= episodes.length) {
      fill.leftover.push(item.videoId)
      continue
    }
    episodes[slot].coupangPlay = {
      videoId: item.videoId,
      titleId: collected.coupangPlayTitleId,
      linkSource: 'AUTO',
      goneVideoId: null,
      runtimeSec: item.runtimeSec,
    }
    fill.pairs.push({
      cowatchEpisodeId: episodes[slot].cowatchEpisodeId,
      videoId: item.videoId,
    })
    cursor = slot + 1
  }
  return fill
}

/** 미리보기·붙이기 공통 검사 — 영화 422 → 시작 회차 400 → 이미 붙음 409. 통과하면 null. */
function checkCoupangPlayTitles(
  title: MockCowatchTitle,
  body: CoupangPlayTitlesBody,
) {
  if (title.kind === 'MOVIE') return coupangPlayInputRejected('MOVIE', null)
  for (const row of body.titles) {
    if (
      row.startCowatchEpisodeId !== null &&
      !title.episodes.some(
        (episode) => episode.cowatchEpisodeId === row.startCowatchEpisodeId,
      )
    ) {
      return invalidBody('startCowatchEpisodeId is invalid')
    }
  }
  for (const row of body.titles) {
    if (
      coupangPlayTitlesOf(title).some(
        (attached) =>
          attached.coupangPlayTitleId === row.collected.coupangPlayTitleId,
      )
    ) {
      return problem(
        409,
        'coupang-play-title-already-attached',
        'coupang play title already attached',
        { coupangPlayTitleId: row.collected.coupangPlayTitleId },
      )
    }
  }
  return null
}

function coupangPlayAttachedWith(
  title: MockCowatchTitle,
  body: CoupangPlayTitlesBody,
): MockCoupangPlayAttached[] {
  return [
    ...coupangPlayTitlesOf(title),
    ...body.titles.map((row) => ({
      coupangPlayTitleId: row.collected.coupangPlayTitleId,
      startCowatchEpisodeId: row.startCowatchEpisodeId,
      // 대조 규칙은 TVING과 같다 — 정규화한 제목이 TMDB 한·영 이름 하나로 시작하면 같다.
      titleMismatch: isTvingTitleMismatch(title, row.collected.title),
      leftoverVideoIds: [] as string[],
    })),
  ]
}

function coupangPlayEpisodeTitlesOf(collected: CoupangPlayCollectedBody[]) {
  return collected.flatMap((one) =>
    one.episodes.flatMap((episode) =>
      episode.title === null
        ? []
        : [{ videoId: episode.videoId, title: episode.title }],
    ),
  )
}

async function readCoupangPlayTitlesBody(request: Request) {
  const parsed = coupangPlayTitlesBodySchema.safeParse(await readJson(request))
  if (!parsed.success) return null
  return readExtensionVersion(parsed.data.extensionVersion) === null
    ? null
    : parsed.data
}

const COUPANG_PLAY_REPORTED_CODES = [
  'coupang-play-unavailable',
  'coupang-play-changed',
  'collect-timeout',
  'coupang-play-input-rejected',
]

const coupangPlayHandlers: RequestHandler[] = [
  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/coupang-play-previews',
    async ({ params, request }) => {
      const body = await readCoupangPlayTitlesBody(request)
      if (body === null) {
        return invalidBody('coupang play titles body is invalid')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const rejected = checkCoupangPlayTitles(title, body)
      if (rejected) return rejected
      // 쓰기 없음 — 메모리 사본에 앞 작품 결과를 반영하며 차례로 센다.
      const episodes = sortedEpisodes(structuredClone(title.episodes))
      const emptyEpisodeCount = episodes.filter(isCoupangPlayFillable).length
      const attached = coupangPlayAttachedWith(title, body)
      const already = coupangPlayTitlesOf(title).length
      const preview: CoupangPlayPreview = {
        titles: body.titles.map((row, offset) => {
          const index = already + offset
          const fill = fillCoupangPlay(
            title,
            episodes,
            attached,
            index,
            row.collected,
          )
          return {
            coupangPlayTitleId: row.collected.coupangPlayTitleId,
            title:
              row.collected.title ??
              `쿠팡플레이 ${row.collected.coupangPlayTitleId}`,
            titleMismatch: attached[index].titleMismatch,
            startCowatchEpisodeId:
              episodes[fill.startIndex]?.cowatchEpisodeId ?? null,
            pairs: fill.pairs,
            leftoverCount: fill.leftover.length,
            inUseSkipped: fill.inUseSkipped,
          }
        }),
        emptyEpisodeCount,
      }
      return HttpResponse.json(preview)
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/coupang-play-titles',
    async ({ params, request }) => {
      const body = await readCoupangPlayTitlesBody(request)
      if (body === null) {
        return invalidBody('coupang play titles body is invalid')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const rejected = checkCoupangPlayTitles(title, body)
      if (rejected) return rejected
      const attached = coupangPlayAttachedWith(title, body)
      const episodes = sortedEpisodes(title.episodes)
      const summary = {
        linked: 0,
        gone: [] as number[],
        returned: [] as number[],
        leftover: 0,
        inUseSkipped: 0,
      }
      title.coupangPlayTitles = attached
      body.titles.forEach((row, offset) => {
        const index = attached.length - body.titles.length + offset
        const fill = fillCoupangPlay(
          title,
          episodes,
          attached,
          index,
          row.collected,
        )
        attached[index].leftoverVideoIds = fill.leftover
        summary.linked += fill.pairs.length
        summary.leftover += fill.leftover.length
        summary.inUseSkipped += fill.inUseSkipped
        recordFor(title, 'cowatch_title.coupang_play_attach', {
          coupangPlayTitleId: row.collected.coupangPlayTitleId,
          startCowatchEpisodeId: row.startCowatchEpisodeId,
          titleMismatch: attached[index].titleMismatch,
          linked: fill.pairs.length,
          gone: [],
          returned: [],
          leftover: fill.leftover.length,
          inUseSkipped: fill.inUseSkipped,
          ...collectorOf(body.extensionVersion),
        })
      })
      return HttpResponse.json({
        result: toDetail(title),
        summary,
        coupangPlayEpisodeTitles: coupangPlayEpisodeTitlesOf(
          body.titles.map((row) => row.collected),
        ),
      })
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/coupang-play-refresh',
    async ({ params, request }) => {
      const raw = await readJson(request)
      const parsed = z
        .object({
          collected: z.array(coupangPlayCollectedBodySchema).min(1).max(100),
          extensionVersion: z.string(),
        })
        .safeParse(raw)
      if (
        !parsed.success ||
        readExtensionVersion(parsed.data.extensionVersion) === null ||
        !isCoupangPlayDisjoint(parsed.data.collected)
      ) {
        return invalidBody('coupang play refresh body is invalid')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const uploaded = parsed.data.collected
      const summary = {
        linked: 0,
        gone: [] as number[],
        returned: [] as number[],
        leftover: 0,
        inUseSkipped: 0,
      }
      const attachedTitles = coupangPlayTitlesOf(title)
      if (attachedTitles.length === 0) {
        return HttpResponse.json({
          result: toDetail(title),
          summary,
          coupangPlayEpisodeTitles: [],
        })
      }
      const byTitle = new Map(
        uploaded.map((one) => [one.coupangPlayTitleId, one]),
      )
      if (attachedTitles.some((row) => !byTitle.has(row.coupangPlayTitleId))) {
        return invalidBody('collected misses an attached coupang play title')
      }
      const listed = new Map(
        [...byTitle].map(([coupangPlayTitleId, one]) => [
          coupangPlayTitleId,
          new Map(one.episodes.map((episode) => [episode.videoId, episode])),
        ]),
      )
      const episodes = sortedEpisodes(title.episodes)
      // 사라짐 — 출처 작품 목록에 없으면 자동·직접 모두 사라진다(SD-15 꼴).
      for (const episode of episodes) {
        const link = episode.coupangPlay
        if (link == null || link.videoId === null) continue
        const list = listed.get(link.titleId)
        if (list === undefined || list.has(link.videoId)) continue
        link.goneVideoId = link.videoId
        link.videoId = null
        summary.gone.push(episode.cumulativeNumber)
      }
      // 돌아옴 — 목록에 다시 있으면 그 칸으로.
      for (const episode of episodes) {
        const link = episode.coupangPlay
        if (link == null || link.goneVideoId === null) continue
        const goneId = link.goneVideoId
        if (!listed.get(link.titleId)?.has(goneId)) continue
        if (
          episodes.some((row) => row.coupangPlay?.videoId === goneId) ||
          otherTitlesUsingCoupangPlay(title, goneId)
        ) {
          continue
        }
        link.videoId = goneId
        link.goneVideoId = null
        summary.returned.push(episode.cumulativeNumber)
      }
      // 목록에 있는 링크는 길이를 목록 값으로 덮는다.
      for (const episode of episodes) {
        const link = episode.coupangPlay
        if (link == null || link.videoId === null) continue
        const item = listed.get(link.titleId)?.get(link.videoId)
        if (item !== undefined) link.runtimeSec = item.runtimeSec
      }
      // 채우기 — 붙인 순서대로 시작 커서를 다시 계산한다.
      attachedTitles.forEach((attached, index) => {
        const one = byTitle.get(attached.coupangPlayTitleId)
        if (one === undefined) return
        const fill = fillCoupangPlay(
          title,
          episodes,
          attachedTitles,
          index,
          one,
        )
        attached.leftoverVideoIds = fill.leftover
        summary.linked += fill.pairs.length
        summary.leftover += fill.leftover.length
        summary.inUseSkipped += fill.inUseSkipped
      })
      summary.gone.sort((a, b) => a - b)
      summary.returned.sort((a, b) => a - b)
      // 쿠팡플레이 상태 행만 성공으로 — 다른 OTT·TMDB 실패는 그대로다.
      title.ottErrors.COUPANG_PLAY = null
      title.ottCollectedAt.COUPANG_PLAY = now()
      title.lastCollectedAt = now()
      title.lastCollectedBy = actor()
      if (
        summary.linked > 0 ||
        summary.gone.length > 0 ||
        summary.returned.length > 0
      ) {
        recordFor(title, 'cowatch_title.coupang_play_refresh', {
          ...summary,
          ...collectorOf(parsed.data.extensionVersion),
        })
      }
      return HttpResponse.json({
        result: toDetail(title),
        summary,
        coupangPlayEpisodeTitles: coupangPlayEpisodeTitlesOf(uploaded),
      })
    },
  ),

  http.post(
    '*/v1/cowatch-titles/:cowatchTitleId/coupang-play-refresh-failures',
    async ({ params, request }) => {
      const body = await readJson(request)
      const extensionVersion = readExtensionVersion(body.extensionVersion)
      const { code } = body
      const reason = body.reason ?? null
      const coupangPlayTitleId = body.coupangPlayTitleId ?? null
      const isValid =
        extensionVersion !== null &&
        typeof code === 'string' &&
        COUPANG_PLAY_REPORTED_CODES.includes(code) &&
        (code === 'coupang-play-input-rejected'
          ? reason === 'NOT_FOUND'
          : reason === null) &&
        (coupangPlayTitleId === null
          ? code === 'collect-timeout'
          : coupangPlayTitleIdSchema.safeParse(coupangPlayTitleId).success)
      if (!isValid) return invalidBody('failure report is invalid')
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const attachedTitles = coupangPlayTitlesOf(title)
      if (attachedTitles.length === 0) {
        return invalidBody('no coupang play title is attached')
      }
      if (
        coupangPlayTitleId !== null &&
        !attachedTitles.some(
          (row) => row.coupangPlayTitleId === coupangPlayTitleId,
        )
      ) {
        return invalidBody('coupang play title is not attached')
      }
      title.ottErrors.COUPANG_PLAY = {
        code,
        message: `reported by admin extension: ${code}${reason === null ? '' : ` ${String(reason)}`}`,
        at: now(),
      }
      title.lastCollectedAt = now()
      title.lastCollectedBy = actor()
      recordFor(title, 'cowatch_title.coupang_play_refresh', {
        outcome: 'FAILED',
        stage: 'COUPANG_PLAY',
        code,
        ...(coupangPlayTitleId === null ? {} : { coupangPlayTitleId }),
        ...(reason === null ? {} : { reason }),
        ...collectorOf(extensionVersion),
      })
      return write(title)
    },
  ),

  http.put(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId/coupang-play-link',
    async ({ params, request }) => {
      // TVING T6과 같은 순서: 본문 400 → 회차 404 → 작품 없음 422 → (자동·사라진 ID가 아니면) owner 없음
      // 400·칸 참 409 → 다른 칸·다른 작품이 씀 409 → 안 붙은 owner 422.
      const raw = await readJson(request)
      const parsed = z
        .object({
          videoId: coupangPlayVideoIdSchema,
          ownerCoupangPlayTitleId: coupangPlayTitleIdSchema.nullable(),
          runtimeSec: z
            .number()
            .int()
            .min(1)
            .max(COUPANG_PLAY_SECONDS_MAX)
            .nullable(),
          extensionVersion: z.string(),
        })
        .safeParse(raw)
      if (
        !parsed.success ||
        readExtensionVersion(parsed.data.extensionVersion) === null
      ) {
        return invalidBody('coupang play link body is invalid')
      }
      const body = parsed.data
      const title = findTitle(params.cowatchTitleId)
      // 영화는 재생 UUID = 작품 UUID라 owner가 videoId와 같아야 한다(계약서 §14, admin-api 400).
      if (
        title?.kind === 'MOVIE' &&
        body.ownerCoupangPlayTitleId !== body.videoId
      ) {
        return invalidBody('coupang play movie link body is invalid')
      }
      if (!title) return titleNotFound()
      const episode = findEpisode(title, params.cowatchEpisodeId)
      if (!episode) return episodeNotFound()
      if (title.kind === 'MOVIE') {
        return setMovieCoupangPlayLink(title, episode, {
          videoId: body.videoId,
          runtimeSec: body.runtimeSec,
          extensionVersion: body.extensionVersion,
        })
      }
      const attachedTitles = coupangPlayTitlesOf(title)
      if (attachedTitles.length === 0) {
        return coupangPlayInputRejected('NO_ATTACHED_TITLE', null)
      }
      const usedElsewhere =
        title.episodes.some(
          (row) => row !== episode && row.coupangPlay?.videoId === body.videoId,
        ) || otherTitlesUsingCoupangPlay(title, body.videoId)
      const current = episode.coupangPlay ?? null
      const from = {
        videoId: current?.videoId ?? null,
        linkSource: current?.videoId == null ? null : current.linkSource,
      }
      const recordSet = () =>
        recordFor(title, 'cowatch_title.link_set', {
          cowatchEpisodeId: episode.cowatchEpisodeId,
          cumulativeNumber: episode.cumulativeNumber,
          from,
          to: { videoId: body.videoId, linkSource: 'MANUAL' },
          provider: 'COUPANG_PLAY',
          ...collectorOf(body.extensionVersion),
        })
      // 그 칸의 자동·사라진 ID와 같다 — 출처 그대로 직접 링크로(owner를 보지 않는다). 길이는 그대로 둔다.
      if (current !== null && current.videoId === body.videoId) {
        if (current.linkSource === 'MANUAL') return write(title)
        episode.coupangPlay = { ...current, linkSource: 'MANUAL' }
        recordSet()
        return write(title)
      }
      if (current !== null && current.goneVideoId === body.videoId) {
        if (usedElsewhere) return coupangPlayEpisodeInUse()
        episode.coupangPlay = {
          ...current,
          videoId: body.videoId,
          goneVideoId: null,
          linkSource: 'MANUAL',
        }
        recordSet()
        return write(title)
      }
      if (body.ownerCoupangPlayTitleId === null) {
        return invalidBody('ownerCoupangPlayTitleId is required')
      }
      if ((current !== null && current.videoId !== null) || usedElsewhere) {
        return coupangPlayEpisodeInUse()
      }
      const owner = attachedTitles.find(
        (row) => row.coupangPlayTitleId === body.ownerCoupangPlayTitleId,
      )
      if (!owner) {
        return coupangPlayInputRejected(
          'OTHER_TITLE',
          body.ownerCoupangPlayTitleId,
        )
      }
      episode.coupangPlay = {
        videoId: body.videoId,
        titleId: owner.coupangPlayTitleId,
        linkSource: 'MANUAL',
        goneVideoId: null,
        runtimeSec: body.runtimeSec,
      }
      owner.leftoverVideoIds = owner.leftoverVideoIds.filter(
        (leftover) => leftover !== body.videoId,
      )
      recordSet()
      return write(title)
    },
  ),

  http.delete(
    '*/v1/cowatch-titles/:cowatchTitleId/episodes/:cowatchEpisodeId/coupang-play-link',
    ({ params }) => {
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const episode = findEpisode(title, params.cowatchEpisodeId)
      if (!episode) return episodeNotFound()
      const current = episode.coupangPlay ?? null
      if (current === null) return write(title)
      episode.coupangPlay = null
      recordFor(title, 'cowatch_title.link_clear', {
        cowatchEpisodeId: episode.cowatchEpisodeId,
        cumulativeNumber: episode.cumulativeNumber,
        from: {
          videoId: current.videoId,
          linkSource: current.linkSource,
          goneVideoId: current.goneVideoId,
        },
        to: { videoId: null, linkSource: null },
        provider: 'COUPANG_PLAY',
      })
      // 영화는 링크를 지우면 쿠팡플레이 작품 행도 뗀다 — 상태는 「링크 있음·없음」 하나다(계약서 §14).
      if (title.kind === 'MOVIE') {
        for (const attached of coupangPlayTitlesOf(title)) {
          recordFor(title, 'cowatch_title.coupang_play_detach', {
            coupangPlayTitleId: attached.coupangPlayTitleId,
            cleared: [],
            autoCount: 0,
            manualCount: 0,
          })
        }
        title.coupangPlayTitles = []
        title.ottErrors.COUPANG_PLAY = null
      }
      return write(title)
    },
  ),

  http.delete(
    '*/v1/cowatch-titles/:cowatchTitleId/coupang-play-titles/:coupangPlayTitleId',
    ({ params }) => {
      const coupangPlayTitleId = String(params.coupangPlayTitleId)
      if (!coupangPlayTitleIdSchema.safeParse(coupangPlayTitleId).success) {
        return invalidBody('coupangPlayTitleId is invalid')
      }
      const title = findTitle(params.cowatchTitleId)
      if (!title) return titleNotFound()
      const attachedTitles = coupangPlayTitlesOf(title)
      const attached = attachedTitles.find(
        (row) => row.coupangPlayTitleId === coupangPlayTitleId,
      )
      if (!attached) {
        return problem(
          404,
          'coupang-play-title-not-attached',
          'coupang play title is not attached',
        )
      }
      const cleared: number[] = []
      let autoCount = 0
      let manualCount = 0
      for (const episode of sortedEpisodes(title.episodes)) {
        if (episode.coupangPlay?.titleId !== coupangPlayTitleId) continue
        if (episode.coupangPlay.linkSource === 'MANUAL') manualCount += 1
        else autoCount += 1
        cleared.push(episode.cumulativeNumber)
        episode.coupangPlay = null
      }
      title.coupangPlayTitles = attachedTitles.filter((row) => row !== attached)
      // 마지막 쿠팡플레이 작품을 떼면 쿠팡플레이 상태 행 실패도 비운다.
      if (title.coupangPlayTitles.length === 0) {
        title.ottErrors.COUPANG_PLAY = null
      }
      recordFor(title, 'cowatch_title.coupang_play_detach', {
        coupangPlayTitleId,
        cleared,
        autoCount,
        manualCount,
      })
      return write(title)
    },
  ),
]

/**
 * 시험 장면(작품 17 「주술회전」)에 쿠팡플레이 주술회전(시즌 2 23화)을 붙인 상태 — 기본 시작은 2기 1화
 * (4152)라 2기 23화가 자동 링크로 찬다. `addTvingSceneMock()` 뒤에 부른다.
 */
export function attachCoupangPlaySceneMock(start: number | null = 4152): void {
  const title = titles.find(
    (row) => row.cowatchTitleId === TVING_SCENE_TITLE_ID,
  )
  if (!title) throw new Error('시험 장면이 없다 — addTvingSceneMock()')
  title.coupangPlayTitles = [
    {
      coupangPlayTitleId: COUPANG_PLAY_JJK,
      startCowatchEpisodeId: start,
      titleMismatch: false,
      leftoverVideoIds: [],
    },
  ]
  const episodes = sortedEpisodes(title.episodes)
  fillCoupangPlay(
    title,
    episodes,
    title.coupangPlayTitles,
    0,
    fakeCoupangPlayCollected(COUPANG_PLAY_JJK),
  )
  title.ottCollectedAt.COUPANG_PLAY = title.lastCollectedAt
}

/* ─────────────── TVING 시험 장면 (SPEC-FDH-409-admin §4) ─────────────── */

/** 같이보기 작품 17 「주술회전」 — 1기 24화(4127~4150)·2기 23화(4152~4174), 넷플릭스 1기만, TVING 없음. */
export const TVING_SCENE_TITLE_ID = 17

/**
 * 시험 장면 작품을 더한다(같은 번호가 있으면 바꾼다). 기본 목록(6작품)에는 넣지 않는다 — 목록·정기 갱신
 * 테스트의 행 수를 지킨다. dev 목(`browser.ts`)과 TVING 테스트가 부른다. `resetCowatchTitleMocks()`가
 * 다시 지운다.
 */
export function addTvingSceneMock(): void {
  const scene = seedTitle({
    cowatchTitleId: TVING_SCENE_TITLE_ID,
    tmdbId: 95479,
    firstEpisodeId: 4127,
    createdAt: '2026-10-30T05:00:00Z',
    published: true,
    netflix: { netflixTitleId: 81234500, foundBy: 'WIKIDATA' },
  })
  // 4151은 지운 직접 추가 회차다 — 2기는 4152부터.
  for (const episode of scene.episodes) {
    if (episode.cumulativeNumber > 24) episode.cowatchEpisodeId += 1
  }
  const index = titles.findIndex(
    (row) => row.cowatchTitleId === TVING_SCENE_TITLE_ID,
  )
  if (index >= 0) titles[index] = scene
  else titles.push(scene)
}

/** 묶음 코드 — 목 TVING 세계(`netflix-extension.ts`)와 같다. */
export const TVING_SCENE_BUNDLE_CODE = TVING_BUNDLE_CODE

/**
 * 시험 장면에 TVING을 붙인 상태 — 기본은 다 붙인 상태(넷플릭스 24 · TVING 47, 케이스 A30): 1기(시작
 * 4127)·회옥·옥절(시작 4152)·시부야 사변(시작 비움)을 자막판으로 붙여 47화를 자동 링크로 채운다. `plan`
 * (작품 코드·시작 회차, 붙인 순)으로 일부만 붙일 수 있다. 길이는 목 TVING 세계 값이다(1화 1,446초·
 * 회옥·옥절 1,436초). 구간은 실측대로 없다(null). `addTvingSceneMock()` 뒤에 부른다.
 */
export function attachTvingSceneMock(
  plan: readonly [tvingTitleId: string, start: number | null][] = [
    ['P001336142', 4127],
    ['P001733984', 4152],
    ['P001743574', null],
  ],
): void {
  const title = titles.find(
    (row) => row.cowatchTitleId === TVING_SCENE_TITLE_ID,
  )
  if (!title) throw new Error('TVING 시험 장면이 없다 — addTvingSceneMock()')
  title.tvingTitles = plan.map(([tvingTitleId, start]) => ({
    tvingTitleId,
    foundBy: 'SEARCH',
    version: 'SUB',
    bundleCode: TVING_BUNDLE_CODE,
    startCowatchEpisodeId: start,
    titleMismatch: false,
    leftoverVideoIds: [],
  }))
  const episodes = sortedEpisodes(title.episodes)
  title.tvingTitles.forEach((attached, index) => {
    const collected = fakeTvingCollected(attached.tvingTitleId)
    fillTving(title, episodes, title.tvingTitles, index, collected)
  })
  title.ottCollectedAt.TVING = title.lastCollectedAt
}

/**
 * 영화 작품에 TVING 영화 링크를 붙인 상태로 만든다(SD-40) — 첫 직접 넣기(T6) 뒤와 같다: 영화 코드 행
 * 하나(`MANUAL`·판)와 그 회차의 직접 링크. dev·테스트가 부른다.
 */
export function attachTvingMovieMock(
  cowatchTitleId: number,
  movieId: string,
  version: 'SUB' | 'DUB' = 'SUB',
  runtimeSec: number | null = 6060,
): void {
  const title = titles.find((row) => row.cowatchTitleId === cowatchTitleId)
  if (!title || title.kind !== 'MOVIE') {
    throw new Error(`목 영화 작품이 없다: ${cowatchTitleId}`)
  }
  title.tvingTitles = [
    {
      tvingTitleId: movieId,
      foundBy: 'MANUAL',
      version,
      bundleCode: null,
      startCowatchEpisodeId: null,
      titleMismatch: false,
      leftoverVideoIds: [],
    },
  ]
  title.episodes[0].tving = {
    videoId: movieId,
    titleId: movieId,
    linkSource: 'MANUAL',
    goneVideoId: null,
    runtimeSec,
    openingSec: null,
    recapSec: null,
  }
}

const OUR_ANIME = {
  animeId: 3,
  titleKo: '장송의 프리렌',
  titleNative: '葬送のフリーレン',
  titleRomaji: 'Sousou no Frieren',
  titleEnglish: "Frieren: Beyond Journey's End",
}

const ourAnimeHandlers: RequestHandler[] = [
  http.get('*/v1/anime/search', ({ request }) => {
    const query = (new URL(request.url).searchParams.get('query') ?? '').trim()
    const needle = normalize(query)
    const matches =
      query === String(OUR_ANIME.animeId) ||
      (needle !== '' &&
        [
          OUR_ANIME.titleKo,
          OUR_ANIME.titleNative,
          OUR_ANIME.titleRomaji,
          OUR_ANIME.titleEnglish,
        ].some((axis) => normalize(axis).includes(needle)))
    if (!matches) return undefined
    return HttpResponse.json({
      items: [
        {
          animeId: OUR_ANIME.animeId,
          displayTitle: OUR_ANIME.titleKo,
          isOpened: true,
          coverUrl: null,
        },
      ],
    })
  }),
  http.get('*/v1/anime/:animeId', ({ params }) =>
    params.animeId === String(OUR_ANIME.animeId)
      ? HttpResponse.json(OUR_ANIME)
      : undefined,
  ),
]

export const cowatchTitleHandlers: RequestHandler[] = [
  ...collectionHandlers,
  ...tvingConfigHandlers,
  ...tvingHandlers,
  ...coupangPlayHandlers,
  ...titleHandlers,
  ...ourAnimeHandlers,
  ...tmdbImageHandlers,
]
