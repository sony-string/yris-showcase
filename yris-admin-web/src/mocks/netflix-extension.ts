import { setNetflixExtensionConnect } from '@/lib/netflix-extension'
import type { ExtensionConnect, ExtensionPort } from '@/lib/netflix-extension'
import {
  NETFLIX_EXTENSION_PROTOCOL,
  extensionRequestSchema,
} from '@/schemas/netflix-extension'
import type {
  CollectedTitle,
  CoupangPlayCollectedTitle,
  ExtensionRejectReason,
  ExtensionRequest,
  ExtensionResponse,
  TvingCollectedTitle,
  TvingVersion,
} from '@/schemas/netflix-extension'

/**
 * 목 dev·E2E의 가짜 어드민 OTT 수집 확장 (SPEC-FDH-230-web §3.6 · SPEC-FDH-409-admin §3.8).
 *
 * 넷플릭스 판정(제공 안 됨·없는 ID·회차 ID)과 영화 읽기는 확장 몫이라 이 파일이 **목의 넷플릭스 세계**를
 * 가진다 — 같이보기 목(`cowatch-title-handlers.ts`)은 시작 상태의 자동 링크를 만들 때만 이 픽스처를
 * 읽는다. 답은 규약(`schemas/netflix-extension.ts`) 그대로라 화면은 실물과 같은 길로 받는다.
 *
 * 영화(SD-32)는 영화를 읽는 확장(0.3.0 이후)처럼 회차 하나인 `collected`로 모은다 — 회차 ID가 작품
 * ID이고 시즌 이름은 없고 번호는 1이다(SPEC-288 §5.1). 옛 확장의 `failed` `MOVIE`는 테스트 가짜가 낸다.
 *
 * TVING(규약 4)도 같은 방식으로 **목의 TVING 세계**를 가진다 — 묶음 `T100003269`(주술회전 작품 넷,
 * SPEC-FDH-409-admin §4 시험 장면). 모양은 작업 0 실측(11-04, §3.9)을 따른다: 회차 목록·작품 정보에 구간
 * 칸이 없어 `openingSec`·`recapSec`은 늘 null, 묶음 답에 회차 수 칸이 없어 `episodeCount`는 늘 null, 검색은
 * 한 번 부르기라 20개 이하다. 1기 1·2화와 회옥·옥절 5화는 실측 코드이고 나머지는 시험용 가짜 코드다.
 * 영화(SD-40·SD-41)는 직접 넣기(`tving-resolve`)만 답한다 — 작품 코드가 곧 영화 코드이고 판이 있다.
 * `M000369589`(4,334초·자막판)는 11-17 실측 값이다. `M38433`은 실측된 옛 영화의 짧은 코드(숫자 5자리)이고
 * 길이·판은 가짜다. 나머지는 시험용 가짜 코드다.
 *
 * 쿠팡플레이(규약 6)는 **목의 쿠팡플레이 세계**를 가진다 — 주술회전(작품 `84b84af0-…`) 시즌 2 23화
 * (cowatch-extension#66 계약서 §2, 11-17 실측). 1·2화는 실측 ID이고 나머지는 시험용 가짜 ID다. 구간·판
 * 칸은 없다. 영화(계약서 §14)는 직접 넣기(`coupang-play-resolve`)만 답한다 — 영화 ID가 곧 작품 ID다.
 * 극장판 귀멸의 칼날 무한성편 제1장 `f741cb7f-…`은 11-17 실측 ID(별도 구매)이고 길이는 가짜다.
 *
 * `enableMocking`(`main.tsx`)이 설치한다. `VITE_USE_MOCKS=false`면 설치하지 않아 실물 확장에 붙는다.
 */

/** 가짜 확장의 매니페스트 버전 — 올리기 본문 `extensionVersion`에 실린다. 쿠팡플레이 영화까지 읽는 판(규약 6)이다. */
export const FAKE_EXTENSION_VERSION = '0.7.0'

type NetflixKind = 'SHOW' | 'MOVIE' | 'UNAVAILABLE'

export interface MockNetflixShow {
  netflixTitleId: number
  /** 넷플릭스 작품명 — 「제목 다름」은 서버가 이 이름을 TMDB 작품명 한·영과 정규화해 견준다(SD-18). */
  name: string
  kind: NetflixKind
  /** 첫 회차 ID − 1. 회차 ID = base + 통산 순번. */
  videoBase: number
  seasons: { seasonName: string; count: number }[]
}

export const NETFLIX_SHOWS: MockNetflixShow[] = [
  {
    netflixTitleId: 81726714,
    name: '장송의 프리렌',
    kind: 'SHOW',
    videoBase: 81700000,
    seasons: [
      { seasonName: '시즌 1', count: 28 },
      { seasonName: '시즌 2', count: 10 },
    ],
  },
  // 2기가 넷플릭스에 별도 작품으로 올라온 경우(SD-7) — 둘째 작품 끼우기를 dev·테스트에서 본다.
  // 이름이 TMDB 작품명과 달라 「제목 다름」이 켜진다.
  {
    netflixTitleId: 81726799,
    name: '장송의 프리렌 2기',
    kind: 'SHOW',
    videoBase: 81710000,
    seasons: [{ seasonName: '시즌 1', count: 10 }],
  },
  {
    netflixTitleId: 81735473,
    name: '약사의 혼잣말',
    kind: 'SHOW',
    videoBase: 81736000,
    seasons: [
      { seasonName: '시즌 1', count: 24 },
      { seasonName: '시즌 2', count: 24 },
    ],
  },
  {
    netflixTitleId: 81275353,
    name: '코타로는 1인 가구',
    kind: 'SHOW',
    videoBase: 81276000,
    seasons: [{ seasonName: '시즌 1', count: 10 }],
  },
  {
    netflixTitleId: 81769856,
    name: '전생 귀족, 감정 스킬로 성공하다',
    kind: 'SHOW',
    videoBase: 81770000,
    seasons: [{ seasonName: '시즌 1', count: 24 }],
  },
  {
    netflixTitleId: 80156387,
    name: '리틀 위치 아카데미아',
    kind: 'SHOW',
    videoBase: 80157000,
    seasons: [{ seasonName: '시즌 1', count: 25 }],
  },
  {
    netflixTitleId: 81653371,
    name: '귀환자의 마법은 특별해야 합니다',
    kind: 'SHOW',
    videoBase: 81654000,
    seasons: [{ seasonName: '시즌 1', count: 12 }],
  },
  // TVING 시험 장면(SPEC-FDH-409-admin §4) — 넷플릭스에는 1기 24화만 있다. 1기 n화 = 81234566 + n.
  {
    netflixTitleId: 81234500,
    name: '주술회전',
    kind: 'SHOW',
    videoBase: 81234566,
    seasons: [{ seasonName: '시즌 1', count: 24 }],
  },
  {
    netflixTitleId: 81947352,
    name: '극장판 예시',
    kind: 'MOVIE',
    videoBase: 0,
    seasons: [],
  },
  {
    netflixTitleId: 70106454,
    name: '벼랑 위의 포뇨',
    kind: 'MOVIE',
    videoBase: 0,
    seasons: [],
  },
  {
    netflixTitleId: 81999001,
    name: '제공 안 되는 작품',
    kind: 'UNAVAILABLE',
    videoBase: 0,
    seasons: [],
  },
]

export interface MockNetflixVideo {
  netflixVideoId: number
  seasonName: string
  number: number
  title: string
}

/** 지금 넷플릭스 목록 — 시즌 순, 화 순. 목에서는 고정이다. */
export function netflixVideosOf(show: MockNetflixShow): MockNetflixVideo[] {
  const videos: MockNetflixVideo[] = []
  let ordinal = 0
  for (const season of show.seasons) {
    for (let number = 1; number <= season.count; number += 1) {
      ordinal += 1
      videos.push({
        netflixVideoId: show.videoBase + ordinal,
        seasonName: season.seasonName,
        number,
        title: `넷플릭스 ${season.seasonName} ${number}화`,
      })
    }
  }
  return videos
}

export function netflixShow(netflixTitleId: number): MockNetflixShow {
  const show = NETFLIX_SHOWS.find(
    (candidate) => candidate.netflixTitleId === netflixTitleId,
  )
  if (!show) throw new Error(`목 넷플릭스 작품이 없다: ${netflixTitleId}`)
  return show
}

export function findNetflixVideo(
  videoId: number,
): { show: MockNetflixShow; video: MockNetflixVideo } | null {
  for (const show of NETFLIX_SHOWS) {
    const video = netflixVideosOf(show).find(
      (candidate) => candidate.netflixVideoId === videoId,
    )
    if (video) return { show, video }
  }
  return null
}

/** 넷플릭스 영화인가 — 옛 확장(영화를 거부하던 판)을 흉내 낼 때 테스트 가짜가 묻는다. */
export function isFakeNetflixMovie(netflixTitleId: number): boolean {
  return NETFLIX_SHOWS.some(
    (show) => show.netflixTitleId === netflixTitleId && show.kind === 'MOVIE',
  )
}

/**
 * 확장이 모아 올 작품 하나 — 테스트가 이 값을 바탕으로 답을 고쳐 쓴다. 영화는 회차 하나다(회차 ID =
 * 작품 ID, 시즌 이름 없음, 번호 1, 제목 = 작품명).
 */
export function fakeCollectedTitle(netflixTitleId: number): CollectedTitle {
  const show = netflixShow(netflixTitleId)
  if (show.kind === 'MOVIE') {
    return {
      netflixTitleId: show.netflixTitleId,
      title: show.name,
      episodes: [
        {
          videoId: show.netflixTitleId,
          seasonName: null,
          number: 1,
          title: show.name,
        },
      ],
    }
  }
  return {
    netflixTitleId: show.netflixTitleId,
    title: show.name,
    episodes: netflixVideosOf(show).map((video) => ({
      videoId: video.netflixVideoId,
      seasonName: video.seasonName,
      number: video.number,
      title: video.title,
    })),
  }
}

/** 작품 페이지 한 장에 시즌마다 앞 10화씩 실린다(실측) — 그 뒤는 `Videos`로 찾는다. */
const PAGE_EPISODES_PER_SEASON = 10

function fakeCollect(netflixTitleId: number): ExtensionResponse[] {
  const rejected = (reason: ExtensionRejectReason): ExtensionResponse[] => [
    { type: 'failed', code: 'netflix-input-rejected', reason, netflixTitleId },
  ]
  const show = NETFLIX_SHOWS.find(
    (candidate) => candidate.netflixTitleId === netflixTitleId,
  )
  if (!show) {
    return rejected(
      findNetflixVideo(netflixTitleId) ? 'NOT_TITLE' : 'NOT_FOUND',
    )
  }
  if (show.kind === 'UNAVAILABLE') return rejected('NOT_AVAILABLE')
  if (show.kind === 'MOVIE') {
    // 영화는 페이지 한 장으로 끝난다 — `Videos`를 부르지 않는다(SPEC-288 §5.1 3a).
    return [
      { type: 'progress', stage: 'page', lookups: 0, found: 1 },
      { type: 'collected', title: fakeCollectedTitle(netflixTitleId) },
    ]
  }
  const title = fakeCollectedTitle(netflixTitleId)
  const onPage = show.seasons.reduce(
    (sum, season) => sum + Math.min(season.count, PAGE_EPISODES_PER_SEASON),
    0,
  )
  const replies: ExtensionResponse[] = [
    { type: 'progress', stage: 'page', lookups: 0, found: onPage },
  ]
  if (onPage < title.episodes.length) {
    replies.push({
      type: 'progress',
      stage: 'probe',
      lookups: 1,
      found: title.episodes.length,
    })
  }
  replies.push({ type: 'collected', title })
  return replies
}

function fakeVideo(videoId: number) {
  const found = findNetflixVideo(videoId)
  if (found) {
    return {
      videoId,
      type: 'Episode',
      title: found.video.title,
      parentShowId: found.show.netflixTitleId,
    }
  }
  const show = NETFLIX_SHOWS.find(
    (candidate) => candidate.netflixTitleId === videoId,
  )
  return show
    ? {
        videoId,
        type: show.kind === 'MOVIE' ? 'Movie' : 'Show',
        title: show.name,
        parentShowId: null,
      }
    : { videoId, type: null, title: null, parentShowId: null }
}

function fakeResolve(videoId: number): ExtensionResponse {
  const found = findNetflixVideo(videoId)
  if (found) {
    return { type: 'resolved', netflixTitleId: found.show.netflixTitleId }
  }
  const isTitle = NETFLIX_SHOWS.some((show) => show.netflixTitleId === videoId)
  return {
    type: 'failed',
    code: 'netflix-input-rejected',
    reason: isTitle ? 'NOT_EPISODE' : 'NOT_FOUND',
  }
}

/* ─────────── 목 TVING 세계 (SPEC-FDH-409-admin §4 시험 장면) ─────────── */

export interface MockTvingTitle {
  tvingTitleId: string
  /** 묶음 항목 `name`·작품 정보 `title`(실측). */
  title: string
  seasonNo: number
  episodes: TvingCollectedTitle['episodes']
}

/** 검색 한 번이 주는 최대 수(`pageSize` 20, 작업 0 ⑥ 실측(11-03)). */
const TVING_SEARCH_LIMIT = 20

/** TVING 묶음 — 묶음 순서가 이 배열 순서다. */
export const TVING_BUNDLE_CODE = 'T100003269'

function tvingEpisodes(
  count: number,
  code: (number: number) => string,
  runtimeSec: number,
): TvingCollectedTitle['episodes'] {
  return Array.from({ length: count }, (_, index) => ({
    videoId: code(index + 1),
    number: index + 1,
    title: `${index + 1}화`,
    runtimeSec,
    openingSec: null,
    recapSec: null,
  }))
}

const pad = (value: number, width: number) => String(value).padStart(width, '0')

/** 1기 — 1화는 실측 코드·길이(1,446초), 2화는 실측 코드, 3~24화는 가짜 코드. 구간은 없다(실측). */
function firstSeasonEpisodes(): TvingCollectedTitle['episodes'] {
  return tvingEpisodes(24, (number) => `E0033000${pad(number, 2)}`, 1440).map(
    (episode) => {
      if (episode.number === 1) {
        return {
          ...episode,
          videoId: 'E003278306',
          title: '료멘스쿠나',
          runtimeSec: 1446,
        }
      }
      if (episode.number === 2) return { ...episode, videoId: 'E003285159' }
      return episode
    },
  )
}

export const TVING_TITLES: MockTvingTitle[] = [
  {
    tvingTitleId: 'P001336142',
    title: '주술회전',
    seasonNo: 1,
    episodes: firstSeasonEpisodes(),
  },
  {
    tvingTitleId: 'P001733984',
    title: '주술회전 2기 : 회옥 · 옥절',
    seasonNo: 2,
    // 실측 5화(11-04) — 코드·`display_title`·길이 1,436초.
    episodes: [
      ['E003937963', '1. 회옥'],
      ['E003940997', '2. 회옥 -2-'],
      ['E003944589', '3. 회옥 -3-'],
      ['E003947784', '4. 회옥 -4-'],
      ['E003951350', '5. 옥절'],
    ].map(([videoId, title], index) => ({
      videoId,
      number: index + 1,
      title,
      runtimeSec: 1436,
      openingSec: null,
      recapSec: null,
    })),
  },
  {
    tvingTitleId: 'P001743574',
    title: '주술회전 2기 : 시부야 사변',
    seasonNo: 2,
    episodes: tvingEpisodes(18, (number) => `E0042000${pad(number, 2)}`, 1440),
  },
  {
    tvingTitleId: 'P001781419',
    title: '주술회전 3기: 사멸회유 전편',
    seasonNo: 3,
    episodes: tvingEpisodes(12, (number) => `E0043000${pad(number, 2)}`, 1440),
  },
]

/** 목 TVING 영화 — 직접 넣기의 답(작품 코드 = 영화 코드, 판). */
export interface MockTvingMovie {
  movieId: string
  runtimeSec: number
  version: TvingVersion
}

export const TVING_MOVIES: MockTvingMovie[] = [
  // 11-17 실측 — 4,334초, `dub_ver_yn` N.
  { movieId: 'M000369589', runtimeSec: 4334, version: 'SUB' },
  // 옛 영화의 짧은 코드(11-17 실측 코드, 길이·판은 가짜) — 9자리로 바뀌지 않는다.
  { movieId: 'M38433', runtimeSec: 6600, version: 'SUB' },
  // 포뇨(작품 40)에 넣어 보는 가짜 코드 — 자막판·더빙판 하나씩.
  { movieId: 'M000300001', runtimeSec: 6060, version: 'SUB' },
  { movieId: 'M000300002', runtimeSec: 6060, version: 'DUB' },
]

export function findTvingTitle(tvingTitleId: string): MockTvingTitle | null {
  return (
    TVING_TITLES.find((title) => title.tvingTitleId === tvingTitleId) ?? null
  )
}

/** 확장이 모아 올 TVING 작품 하나 — 테스트가 이 값을 바탕으로 답을 고쳐 쓴다. */
export function fakeTvingCollected(tvingTitleId: string): TvingCollectedTitle {
  const found = findTvingTitle(tvingTitleId)
  if (!found) throw new Error(`목 TVING 작품이 없다: ${tvingTitleId}`)
  return {
    tvingTitleId: found.tvingTitleId,
    bundleCode: TVING_BUNDLE_CODE,
    seasonNo: found.seasonNo,
    title: found.title,
    episodes: found.episodes.map((episode) => ({ ...episode })),
  }
}

function findTvingVideo(videoId: string) {
  for (const title of TVING_TITLES) {
    const episode = title.episodes.find((row) => row.videoId === videoId)
    if (episode) return { title, episode }
  }
  return null
}

function fakeTvingReplies(
  request: Extract<ExtensionRequest, { type: `tving-${string}` }>,
): ExtensionResponse[] {
  switch (request.type) {
    case 'tving-search': {
      // 검색은 제목에 검색어가 든 작품(공백 무시)만 — 영화(M 코드)는 담지 않는다.
      const keyword = request.keyword.replace(/\s/g, '')
      return [
        {
          type: 'tving-results',
          items: TVING_TITLES.filter((title) =>
            title.title.replace(/\s/g, '').includes(keyword),
          )
            .slice(0, TVING_SEARCH_LIMIT)
            .map((title) => ({
              tvingTitleId: title.tvingTitleId,
              title: title.title,
            })),
        },
      ]
    }
    case 'tving-bundle':
      return findTvingTitle(request.tvingTitleId)
        ? [
            {
              type: 'tving-bundle',
              bundleCode: TVING_BUNDLE_CODE,
              titles: TVING_TITLES.map((title) => ({
                tvingTitleId: title.tvingTitleId,
                title: title.title,
                seasonNo: title.seasonNo,
                // 묶음 답에 회차 수 칸이 없다(작업 0 실측(11-04)) — 화면은 「—」.
                episodeCount: null,
              })),
            },
          ]
        : [
            {
              type: 'failed',
              code: 'tving-input-rejected',
              reason: 'NOT_FOUND',
              tvingTitleId: request.tvingTitleId,
            },
          ]
    case 'tving-collect':
      return findTvingTitle(request.tvingTitleId)
        ? [
            {
              type: 'tving-collected',
              title: fakeTvingCollected(request.tvingTitleId),
            },
          ]
        : [
            {
              type: 'failed',
              code: 'tving-input-rejected',
              reason: 'NOT_FOUND',
              tvingTitleId: request.tvingTitleId,
            },
          ]
    case 'tving-resolve': {
      const movie = TVING_MOVIES.find((row) => row.movieId === request.videoId)
      if (movie) {
        return [
          {
            type: 'tving-resolved',
            tvingTitleId: movie.movieId,
            runtimeSec: movie.runtimeSec,
            openingSec: null,
            recapSec: null,
            version: movie.version,
          },
        ]
      }
      const found = findTvingVideo(request.videoId)
      return found
        ? [
            {
              type: 'tving-resolved',
              tvingTitleId: found.title.tvingTitleId,
              runtimeSec: found.episode.runtimeSec,
              openingSec: found.episode.openingSec,
              recapSec: found.episode.recapSec,
              version: null,
            },
          ]
        : [
            {
              type: 'failed',
              code: 'tving-input-rejected',
              reason: 'NOT_FOUND',
            },
          ]
    }
  }
}

/* ─────────── 목 쿠팡플레이 세계 (cowatch-extension#66 계약서 §2·§5) ─────────── */

export interface MockCoupangPlayTitle {
  coupangPlayTitleId: string
  /** 작품 정보 `data.title`(실측). */
  title: string
  episodes: CoupangPlayCollectedTitle['episodes']
}

/** 주술회전 작품 ID(실측). */
export const COUPANG_PLAY_JJK = '84b84af0-277f-4e7f-b936-11c5825c005d'

/** 시험용 가짜 쿠팡플레이 ID(소문자 UUID) — n번째. */
export function fakeCoupangPlayId(n: number): string {
  return `00000000-0000-4000-8000-${pad(n, 12)}`
}

/** 주술회전 시즌 2 — 1·2화는 실측 ID, 3~23화는 가짜 ID, 길이 1,440초(실측). */
function jujutsuSeasonTwo(): CoupangPlayCollectedTitle['episodes'] {
  return Array.from({ length: 23 }, (_, index) => {
    const number = index + 1
    const videoId =
      number === 1
        ? '21d1ec6a-7c50-402e-acda-8bf722bf65af'
        : number === 2
          ? 'fb5c2a8e-6774-452a-b5d5-c9602fe90aec'
          : fakeCoupangPlayId(200 + number)
    return {
      videoId,
      season: 2,
      number,
      title: number === 1 ? '1. 회옥' : `${number}. 시험 회차`,
      runtimeSec: 1440,
    }
  })
}

export const COUPANG_PLAY_TITLES: MockCoupangPlayTitle[] = [
  {
    coupangPlayTitleId: COUPANG_PLAY_JJK,
    title: '주술회전',
    episodes: jujutsuSeasonTwo(),
  },
]

/** 목 쿠팡플레이 영화(계약서 §14) — 영화 ID가 곧 재생 ID·작품 ID다. */
export interface MockCoupangPlayMovie {
  coupangPlayTitleId: string
  title: string
  runtimeSec: number | null
}

export const COUPANG_PLAY_MOVIES: MockCoupangPlayMovie[] = [
  {
    coupangPlayTitleId: 'f741cb7f-ad1a-4b25-94bb-f9d4eb7bd7a1',
    title: '극장판 귀멸의 칼날: 무한성편 제1장',
    runtimeSec: 9300,
  },
]

function findCoupangPlayMovie(videoId: string): MockCoupangPlayMovie | null {
  return (
    COUPANG_PLAY_MOVIES.find((movie) => movie.coupangPlayTitleId === videoId) ??
    null
  )
}

export function findCoupangPlayTitle(
  coupangPlayTitleId: string,
): MockCoupangPlayTitle | null {
  return (
    COUPANG_PLAY_TITLES.find(
      (title) => title.coupangPlayTitleId === coupangPlayTitleId,
    ) ?? null
  )
}

/** 확장이 모아 올 쿠팡플레이 작품 하나 — 테스트가 이 값을 바탕으로 답을 고쳐 쓴다. */
export function fakeCoupangPlayCollected(
  coupangPlayTitleId: string,
): CoupangPlayCollectedTitle {
  const found = findCoupangPlayTitle(coupangPlayTitleId)
  if (!found)
    throw new Error(`목 쿠팡플레이 작품이 없다: ${coupangPlayTitleId}`)
  return {
    coupangPlayTitleId: found.coupangPlayTitleId,
    title: found.title,
    episodes: found.episodes.map((episode) => ({ ...episode })),
  }
}

function findCoupangPlayVideo(videoId: string) {
  for (const title of COUPANG_PLAY_TITLES) {
    const episode = title.episodes.find((row) => row.videoId === videoId)
    if (episode) return { title, episode }
  }
  return null
}

function fakeCoupangPlayReplies(
  request: Extract<ExtensionRequest, { type: `coupang-play-${string}` }>,
): ExtensionResponse[] {
  switch (request.type) {
    case 'coupang-play-collect':
      // 영화는 모으지 않는다(실측 회차 목록 400) — 확장은 작품 정보에서 `MOVIE`로 거절한다.
      if (findCoupangPlayMovie(request.coupangPlayTitleId)) {
        return [
          {
            type: 'failed',
            code: 'coupang-play-input-rejected',
            reason: 'MOVIE',
            coupangPlayTitleId: request.coupangPlayTitleId,
          },
        ]
      }
      return findCoupangPlayTitle(request.coupangPlayTitleId)
        ? [
            {
              type: 'coupang-play-collected',
              title: fakeCoupangPlayCollected(request.coupangPlayTitleId),
            },
          ]
        : [
            {
              type: 'failed',
              code: 'coupang-play-input-rejected',
              reason: 'NOT_FOUND',
              coupangPlayTitleId: request.coupangPlayTitleId,
            },
          ]
    case 'coupang-play-resolve': {
      // 영화는 소속 작품이 자기 자신이고 길이는 영화의 `running_time`이다(규약 6).
      const movie = findCoupangPlayMovie(request.videoId)
      if (movie) {
        return [
          {
            type: 'coupang-play-resolved',
            coupangPlayTitleId: movie.coupangPlayTitleId,
            runtimeSec: movie.runtimeSec,
          },
        ]
      }
      const found = findCoupangPlayVideo(request.videoId)
      if (found) {
        return [
          {
            type: 'coupang-play-resolved',
            coupangPlayTitleId: found.title.coupangPlayTitleId,
            runtimeSec: found.episode.runtimeSec,
          },
        ]
      }
      // 작품 ID를 넣었으면 회차가 아니다(실측 `data.as` `TVSHOW`).
      return findCoupangPlayTitle(request.videoId)
        ? [
            {
              type: 'failed',
              code: 'coupang-play-input-rejected',
              reason: 'NOT_EPISODE',
            },
          ]
        : [
            {
              type: 'failed',
              code: 'coupang-play-input-rejected',
              reason: 'NOT_FOUND',
            },
          ]
    }
  }
}

/** 요청 하나에 가짜 확장이 보낼 메시지 — 마지막이 결과다(`ping`은 답이 없다). */
export function fakeNetflixReplies(
  request: ExtensionRequest,
): ExtensionResponse[] {
  switch (request.type) {
    case 'hello':
      return [
        {
          type: 'hello',
          protocol: NETFLIX_EXTENSION_PROTOCOL,
          version: FAKE_EXTENSION_VERSION,
          enabled: true,
        },
      ]
    case 'collect':
      return fakeCollect(request.netflixTitleId)
    case 'lookup':
      return [{ type: 'videos', videos: request.videoIds.map(fakeVideo) }]
    case 'resolve':
      return [fakeResolve(request.videoId)]
    case 'tving-search':
    case 'tving-bundle':
    case 'tving-collect':
    case 'tving-resolve':
      return fakeTvingReplies(request)
    case 'coupang-play-collect':
    case 'coupang-play-resolve':
      return fakeCoupangPlayReplies(request)
    case 'ping':
      return []
  }
}

/* ─────────── 가짜 포트 (dev·테스트 가짜가 같이 쓴다) ─────────── */

/** 가짜 포트의 확장 쪽 끝. */
export interface FakeExtensionSide {
  /** 화면에 보낸다. 닫힌 포트면 버린다. */
  send: (message: unknown) => void
  /** 확장이 포트를 끊는다(서비스 워커 종료 흉내) — 화면의 onDisconnect가 돈다. */
  drop: () => void
  /** 화면이 닫았거나 확장이 끊었다. */
  readonly isClosed: boolean
}

/**
 * 크롬 포트처럼 도는 가짜 — 메시지는 비동기로 복사해 건네고, 화면이 `disconnect()`한 쪽에는 화면의
 * onDisconnect가 돌지 않으며, 닫힌 포트에 보내면 던진다.
 */
export function createFakePort(
  onPageMessage: (message: unknown, side: FakeExtensionSide) => void,
): { port: ExtensionPort; side: FakeExtensionSide } {
  const messageListeners: ((message: unknown) => void)[] = []
  const disconnectListeners: (() => void)[] = []
  let isClosed = false

  const side: FakeExtensionSide = {
    get isClosed() {
      return isClosed
    },
    send(message) {
      if (isClosed) return
      const copy = structuredClone(message)
      queueMicrotask(() => {
        if (isClosed) return
        for (const listener of messageListeners) listener(copy)
      })
    },
    drop() {
      if (isClosed) return
      isClosed = true
      queueMicrotask(() => {
        for (const listener of disconnectListeners) listener()
      })
    },
  }
  const port: ExtensionPort = {
    postMessage(message) {
      if (isClosed) {
        throw new Error('Attempting to use a disconnected port object')
      }
      const copy = structuredClone(message)
      queueMicrotask(() => {
        if (!isClosed) onPageMessage(copy, side)
      })
    },
    disconnect() {
      isClosed = true
    },
    onMessage: { addListener: (listener) => messageListeners.push(listener) },
    onDisconnect: {
      addListener: (listener) => disconnectListeners.push(listener),
    },
  }
  return { port, side }
}

/** dev 가짜 확장의 연결 — 답마다 조금씩 늦춰 진행 표시가 눈에 보이게 한다. */
export function createFakeNetflixConnect(delayMs = 300): ExtensionConnect {
  return () =>
    createFakePort((message, side) => {
      const parsed = extensionRequestSchema.safeParse(message)
      if (!parsed.success) {
        side.send({ type: 'failed', code: 'invalid-request' })
        side.drop()
        return
      }
      const request = parsed.data
      const step = request.type === 'hello' ? 50 : delayMs
      fakeNetflixReplies(request).forEach((reply, index) => {
        setTimeout(() => side.send(reply), step * (index + 1))
      })
    }).port
}

export function installFakeNetflixExtension(): void {
  setNetflixExtensionConnect(createFakeNetflixConnect())
}
