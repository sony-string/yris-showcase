import { delay, http, HttpResponse } from 'msw'
import { SUPPORTED_LANGUAGES } from '@/lib/i18n'
import { markSessionHint } from '@/lib/session-hint'
import { isAtLeastFourteen } from '@/lib/signup-rules'
import { blockViewFixtures } from '@/mocks/block-views'
import {
  acceptMockTurn,
  adoptMockVisitorConversations,
  isMockChatExhausted,
  listMockConversations,
  loadMockConversation,
  mockChatUsage,
  mockVisitorCanAsk,
  ndjsonResponse,
  replayMockTurn,
  type MockChatOwner,
} from '@/mocks/chat'
import {
  blockMockUser,
  getMockBlockedUsers,
  unblockMockUser,
} from '@/mocks/blocked-users'
import { addMockRoom, getMockCowatchRooms } from '@/mocks/cowatch-rooms'
import {
  addMockScheduleSlot,
  cancelMockScheduleSlot,
  getMockWeekSchedule,
} from '@/mocks/cowatch-schedule'
import {
  getMockCleanbot,
  getMockJoinNotice,
  setMockCleanbot,
  setMockJoinNotice,
  toMockSyncState,
} from '@/mocks/cowatch-chat'
import { eventCommentHandlers } from '@/mocks/event-comments'
import { eventKurumiHandlers } from '@/mocks/event-kurumi'
import { guideRequestHandlers } from '@/mocks/guide-requests'
import { eventListHandlers } from '@/mocks/event-list'
import { mainBannerHandlers } from '@/mocks/main-banners'
import { noticeSnackbarHandlers } from '@/mocks/notice-snackbar'
import { trendingHandlers } from '@/mocks/trending'
import { animeLikeHandlers } from '@/mocks/anime-like'
import {
  issueMockGuestCookie,
  mockGuestAccessToken,
  mockGuestCookieValue,
  mockGuestOf,
  mockRequesterOf,
  resetMockGuestCookie,
} from '@/mocks/guest'
import { tierListHandlers } from '@/mocks/tier-list'
import {
  readMockVisitorId,
  resolveMockVisitorId,
  visitorIdHeader,
} from '@/mocks/visitor'
import {
  MOCK_COWATCH_TITLES,
  MOCK_JOIN_CODE,
  MOCK_REQUESTER,
  MOCK_ROOM_R3_ID,
  addMockParticipation,
  isMockParticipating,
  mockCowatchTitleCover,
  mockCowatchTitles,
  ottLinkOf,
  toMockSnapshot,
} from '@/mocks/cowatch-catalog'
import type { Language } from '@/lib/i18n'
import { nicknameSchema, type ProfileSaved } from '@/schemas/user-profile'
import type { EpisodeRef, LobbyPage, RoomSummary } from '@/schemas/cowatch'
import type { AnimeCard } from '@/schemas/anime'

/**
 * 저작 텍스트의 언어별 값 — 서버의 번역 행 하나(ko·en 두 컬럼)에 대응한다.
 * 목이 언어를 실제로 갈라야 `?lang=` 왕복과 queryKey 분리가 목 위에서도 재현된다.
 */
type LocalizedText = Record<Language, string>

interface MockCard {
  animeId: number
  title: LocalizedText
  coverAssetUrl: string
  genreCode: string | null
  totalEpisodes: number | null
  recommendationReason: LocalizedText | null
}

interface MockSection {
  slug: string
  title: LocalizedText
  /** 부제 없는 섹션이 기본 목에 섞여 있어야 "부제가 없으면 노드를 렌더하지 않는다"가 목 위에서도 드러난다. */
  sectionSubtitle: LocalizedText | null
  displayOrder: number
  items: MockCard[]
}

/**
 * 큐레이션 기본 성공 픽스처 — "MSW 핸들러 한 벌을 dev와 test가 공유한다"라 dev 화면과 통합
 * 테스트가 같은 데이터를 본다.
 *
 * 어드민 쪽 저작 경로가 아직 막혀 있어 1차에서는 이 목이 사실상 유일한 데이터 원천이다.
 *
 * 커버 URL이 상대경로인 것은 목 픽스처 편의다 — dev 서버(public/covers)가 서빙해 화면 인상이
 * 시안(커버 찬 카드)과 같아진다. 실계약은 서버 조립 절대 URL(D-42)이고 스키마는 min(1)이라 무관.
 *
 * **export 하는 이유**: 통합 테스트가 "목이 준 섹션이 전부 렌더된다"를 단언하려면 개수를 알아야 한다.
 * 테스트에 숫자를 적어 두면 목에 섹션을 하나 더 넣는 순간 무관한 테스트가 깨진다 — 목은 dev 화면의
 * 데이터이기도 해서 변경 압력이 상시 있다. 개수가 아니라 이 배열이 원천이다.
 */
export const curationSections: MockSection[] = [
  {
    slug: 'now-trending',
    title: { ko: '지금 뜨는 작품', en: 'Trending now' },
    sectionSubtitle: {
      ko: '이번 주 가장 많이 읽힌 가이드',
      en: 'Most read guides this week',
    },
    displayOrder: 0,
    items: [
      {
        animeId: 101,
        title: { ko: '별의 항해자', en: 'Voyager of Stars' },
        coverAssetUrl: '/covers/101.svg',
        genreCode: 'action',
        totalEpisodes: 24,
        recommendationReason: {
          ko: '1화부터 세계관이 열린다',
          en: 'The world opens up from episode one',
        },
      },
      {
        // nullable 3개가 전부 빈 카드 — "그 필드만 생략하고 카드는 정상 렌더"가 기본 목에서도 찍힌다.
        animeId: 102,
        title: { ko: '느린 계절', en: 'Slow Season' },
        coverAssetUrl: '/covers/102.svg',
        genreCode: null,
        totalEpisodes: null,
        recommendationReason: null,
      },
    ],
  },
  {
    slug: 'beginner-friendly',
    title: { ko: '입문자 추천', en: 'Great first watches' },
    sectionSubtitle: null,
    displayOrder: 1,
    items: [
      {
        animeId: 201,
        title: { ko: '첫 번째 여름', en: 'The First Summer' },
        coverAssetUrl: '/covers/201.svg',
        genreCode: 'fantasy',
        totalEpisodes: 12,
        recommendationReason: {
          ko: '사전 지식 없이 볼 수 있다',
          en: 'No background knowledge needed',
        },
      },
    ],
  },
  {
    slug: 'long-running',
    title: { ko: '장편 정주행', en: 'Long-running epics' },
    sectionSubtitle: { ko: '완주까지 함께', en: 'All the way to the finale' },
    displayOrder: 2,
    items: [
      {
        animeId: 301,
        title: { ko: '끝없는 항로', en: 'Endless Route' },
        coverAssetUrl: '/covers/301.svg',
        genreCode: 'action',
        totalEpisodes: 865,
        recommendationReason: null,
      },
    ],
  },
]

/**
 * 이어보기 — 계약(부트스트랩 응답 필드)은 이 스토리가 지고, 화면 렌더는 FDH-101이 진다.
 * 그래서 이 목은 FDH-101이 그대로 소비하는 공유 자산이지 임시물이 아니다.
 */
const recentlyViewedGuides = [
  {
    animeId: 101,
    title: { ko: '별의 항해자', en: 'Voyager of Stars' },
    coverAssetUrl: '/covers/101.svg',
  },
  {
    animeId: 201,
    title: { ko: '첫 번째 여름', en: 'The First Summer' },
    coverAssetUrl: '/covers/201.svg',
  },
]

/**
 * 회차 목록 목 — BE 계약 동결분(SPEC-FDH-26-episode-dialog §3 BE)을 이 목이 대신한다.
 *
 * 다시즌(101)·단일시즌(그 외)이 기본 목에 섞여 있어야 시즌 UI 생략 분기가 목 위에서도 드러난다.
 * 빈 목록·실패·제목 부재 시나리오는 테스트 안 `server.use()`로 덮는다.
 */
const episodeSeasonsByAnimeId: Record<
  number,
  {
    seasonNumber: number
    episodes: { episodeNumber: number; title: LocalizedText | null }[]
  }[]
> = {
  101: [
    {
      seasonNumber: 1,
      episodes: [
        {
          episodeNumber: 1,
          title: { ko: '출항', en: 'Setting Sail' },
        },
        {
          episodeNumber: 2,
          title: { ko: '첫 기항지', en: 'First Port of Call' },
        },
      ],
    },
    {
      seasonNumber: 2,
      episodes: [
        {
          episodeNumber: 1,
          title: { ko: '귀환', en: 'The Return' },
        },
      ],
    },
  ],
}

/** 기본 단일 시즌 목 — 시즌 없는 작품은 default 1이다(domain.md §1). */
const defaultEpisodeSeasons = [
  {
    seasonNumber: 1,
    episodes: [
      { episodeNumber: 1, title: { ko: '1화 제목', en: 'Episode One Title' } },
      { episodeNumber: 2, title: null },
    ],
  },
]

function readLanguage(request: Request): Language | null {
  const value = new URL(request.url).searchParams.get('lang')
  return SUPPORTED_LANGUAGES.find((language) => language === value) ?? null
}

/** RFC 9457 ProblemDetail — `type` URI 체계는 전역 🔴 동결이라 Spring 내장 기본형만 흉내 낸다. */
function problemDetail(status: number, title: string) {
  return HttpResponse.json(
    { type: 'about:blank', title, status },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

/* ────────────────────────────── 인증·정책·프로필 (FDH-105 §3.8) ────────────────────────────── */

/**
 * **OAuth 왕복은 목으로 모사하지 않는다**(§3.8) — `GET /auth/oauth/google`은 브라우저 전체
 * 이동이라 서비스 워커가 가로챌 대상이 아니다. dev·테스트는 **콜백 착지 상태**
 * (`?auth=…` + 쿠키 전제)에서 시작하고, 왕복 자체는 실서버 통합·E2E(FDH-107) 몫이다.
 */

/**
 * 목이 들고 있는 세션·프로필 상태.
 *
 * 상태 없는 목으로는 dev에서 "가입 → 로그인 상태 → 프로필 수정"이 이어지지 않는다(가입 204
 * 다음의 부팅 refresh가 영원히 401을 준다). 테스트는 대개 `server.use()`로 덮으므로 이 상태에
 * 의존하지 않지만, 의존하는 테스트를 위해 `setup.ts`의 `afterEach`가 초기화한다.
 */
interface MockAuthState {
  isSignedIn: boolean
  /** 프로필 5종 — 저장 응답의 모양 그대로다(ARCH-FDH-209 §6 LD-6). 계정 정보는 원천이 달라 따로 둔다. */
  profile: ProfileSaved
}

const initialMockProfile: ProfileSaved = {
  birthDate: '2001-04-16',
  nickname: 'meowing',
  // 식별 코드는 국가 접두 없는 난수 6자리다(SD-33 · ARCH-FDH-128 §6 D-13).
  nicknameCode: '184233',
  gender: 'MALE',
  countryCode: 'KR',
}

const mockAuthState: MockAuthState = {
  isSignedIn: false,
  profile: { ...initialMockProfile },
}

/**
 * 코드 재발급의 목 — 난수 대신 일련번호다. 실물은 `SecureRandom`이지만 목이 난수면 완료 화면의
 * 코드를 단언할 수 없고, 그렇다고 고정값이면 "닉네임이 바뀌면 코드도 바뀐다"가 드러나지 않는다.
 */
let mockCodeSerial = 0

function issueMockCode(): string {
  mockCodeSerial += 1
  return String(184233 + mockCodeSerial).padStart(6, '0')
}

/**
 * 금칙어 목록의 대역 — 판정 정본은 서버다(moderation SPEC §3.5).
 *
 * `바보짱`은 프로필 저장의 금칙어 케이스용이다(SPEC-FDH-209-web 케이스 13). `바보온달`은 실서버
 * 허용 목록에 있어 실제로는 막히지 않지만, 그 목 어긋남은 FDH-128 소유라 여기서 걷지 않는다.
 */
const blockedMockNicknames = new Set(['바보온달', '바보짱'])

/**
 * 저장 거절을 손으로 재현하는 이름 — 목 모드에서 이 이름으로 저장하면 그 거절이 온다.
 *
 * 실서버 쿨다운은 「세 번째 변경부터 직전 변경 + 12시간」이다. 목이 그 횟수를 상태로 세면 이름을
 * 여러 번 바꾸는 다른 테스트가 걸리므로, 이름 하나에 거절 하나를 묶는다.
 */
const attemptsExceededMockNickname = '시도초과'
const cooldownMockNickname = '쿨다운'
const checkUnavailableMockNickname = '검사불가'

/** 닉네임 변경 쿨다운 — 방금 바꾼 셈으로 12시간 뒤를 싣는다. 시각은 ISO-8601 UTC 초 단위다. */
const NICKNAME_COOLDOWN_MS = 12 * 60 * 60 * 1000

/** 닉네임 거절 시도 한도 — 한 시간 뒤에 다시 시도할 수 있는 셈이다. 시각은 ISO-8601 UTC 초 단위다. */
const NICKNAME_ATTEMPT_RETRY_MS = 60 * 60 * 1000

/** 테스트 격리용 — 목 세션은 모듈 싱글턴이라 테스트 사이에 로그인 상태가 샌다. */
export function resetMockAuthState(): void {
  mockAuthState.isSignedIn = false
  mockAuthState.profile = { ...initialMockProfile }
  mockCodeSerial = 0
  // 비회원 쿠키도 목 브라우저의 쿠키다 — 앞 테스트가 만든 비회원이 다음 테스트로 새지 않게.
  resetMockGuestCookie()
}

/**
 * 목 서버가 보는 로그인 여부를 세운다.
 *
 * auth 스토어에 토큰만 심어 두는 것으로는 부족하다 — 부팅 refresh가 돌면서 목이 401을 주면
 * 스토어가 도로 비워지고, 그 경합의 승자가 실행 속도에 따라 갈린다. 화면 상태와 서버 상태를
 * 함께 세워야 테스트가 결정적이다.
 *
 * 로그인으로 세우면 브라우저 쪽 로그인 흔적도 함께 남긴다(FDH-234 SD-33). 살아 있는 RT 쿠키를 가진
 * 브라우저는 OAuth 시작이나 재발급 성공을 거쳐 흔적을 이미 갖고 있다 — 흔적 없이 세우면 부팅이
 * 재발급을 건너뛰어 「로그인해 둔 사용자」가 재현되지 않는다. 로그아웃으로 세울 때는 흔적을
 * 건드리지 않는다(세션이 끝난 브라우저에도 흔적은 남아 있을 수 있다).
 */
export function setMockSignedIn(isSignedIn: boolean): void {
  mockAuthState.isSignedIn = isSignedIn
  if (isSignedIn) markSessionHint()
}

/** 재발급 목이 주는 토큰 — 테스트는 이 문자열을 그대로 본다. 브라우저 목(dev)은 JWT 모양으로 바꾼다(`browser.ts`). */
let issueMockAccessToken = (): string => 'mock-access-token'

export function setMockAccessTokenIssuer(issue: () => string): void {
  issueMockAccessToken = issue
}

/**
 * 표시 계약의 이메일 — 값의 원천은 `user_email` 현재 행이라 프로필 상세와 별개다(ARCH §6 D-9).
 * 닉네임·코드는 `mockAuthState.profile`에서 읽는다 — 퍼널 저장이 헤더에 반영되는 것이 §3.8이다.
 */
const mockUserEmail = 'member01@example.com'

/**
 * 계정 정보의 이름 — `users.name`이 원천이다(ARCH-FDH-209 §4). 이 화면이 바꾸지 못하는 값이라
 * 저장 목이 건드리지 않는다. 로그인 수단은 1차가 Google뿐이라 고정이다(SPEC-FDH-209-web §3.8).
 */
const mockUserName = '의현'

const policyDocuments: Record<
  string,
  { version: number; body: LocalizedText }
> = {
  'privacy-policy': {
    version: 3,
    body: {
      ko: '개인정보처리방침 본문(1차 Stub). 법무 확인 후 교체됩니다.',
      en: 'Privacy Policy body (initial stub). To be replaced after legal review.',
    },
  },
  terms: {
    version: 2,
    body: {
      ko: '이용약관 본문(1차 Stub). 법무 확인 후 교체됩니다.',
      en: 'Terms of Service body (initial stub). To be replaced after legal review.',
    },
  },
}

/**
 * 실서버 와이어를 그대로 흉내 낸다 — **`instance`를 반드시 싣는다**(§3.6).
 *
 * 목의 오류 본문이 실물보다 좁았던 탓에 `problemDetailSchema`의 strict 위반이 목에서 안 잡히고
 * 실서버 통합에서야 터졌다(2026-07-22). 목이 실물보다 좁으면 계약 검증이 헛돈다.
 */
function errorProblem(
  status: number,
  type: string,
  extra: Record<string, unknown> = {},
) {
  return HttpResponse.json(
    {
      type,
      title: type,
      status,
      detail: `mock: ${type}`,
      instance: '/mock',
      ...extra,
    },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

/** AT 부착 여부 — 목은 토큰 값을 검증하지 않고 **있는지만** 본다(서명 검증은 서버 몫). */
function isAuthenticated(request: Request): boolean {
  return request.headers.get('Authorization')?.startsWith('Bearer ') === true
}

/** 동기화 요청 축 항목 — `updatedAt`만 epoch ms다(SPEC-FDH-121-progress-be §3.3). */
interface MockAxisEntry {
  season: number
  episode: number
  updatedAt: number
}

/**
 * 병합 응답 조립 — 두 축의 **합집합**이 항목이 되고 `landing`은 최근 조회, 없으면 진행도다.
 *
 * "축별 최신 채택"은 흉내 내지 않는다: 목에는 서버 기존 이벤트가 없어 올린 값이 곧 결과다.
 * 그 규칙의 검증은 서버 통합 테스트 몫이고(progress-be 케이스 16), FE가 확인할 것은
 * "올린 그대로 왕복하고 응답 모양이 계약과 같은가"까지다.
 */
function mergeMockAxes(
  progress: Record<string, MockAxisEntry>,
  recentView: Record<string, MockAxisEntry>,
) {
  const animeIds = [
    ...new Set([...Object.keys(progress), ...Object.keys(recentView)]),
  ]
  return animeIds.map((key) => {
    const animeId = Number(key)
    const catalogEntry = animeCatalog.find((anime) => anime.animeId === animeId)
    const toState = (entry: MockAxisEntry | undefined) =>
      entry
        ? {
            season: entry.season,
            episode: entry.episode,
            updatedAt: new Date(entry.updatedAt).toISOString(),
          }
        : null
    const landingSource = recentView[key] ?? progress[key]
    return {
      animeId,
      title: catalogEntry?.title ?? {
        ko: `작품 ${animeId}`,
        en: `Title ${animeId}`,
      },
      landing: {
        season: landingSource?.season ?? 1,
        episode: landingSource?.episode ?? 1,
      },
      progress: toState(progress[key]),
      recentView: toState(recentView[key]),
    }
  })
}

/**
 * 작품 목록·검색 기본 성공 픽스처(FDH-27 list). 큐레이션 목과 겹치지 않는 전용 카탈로그다 —
 * 목록은 "게시 작품 전량"이라 큐레이션의 편성 부분집합과 의미가 다르다.
 *
 * **`q`를 해석해 필터링하는 시늉을 하지 않는다**(SPEC-FDH-27-list §3) — 목이 필터하면 FE
 * 테스트가 서버와 다른 매칭 규칙을 검증하게 되어 거짓 통과가 난다. 언어 해소는 시늉이 아니라
 * 와이어 계약(`?lang=` 왕복)이라 가른다.
 *
 * 목록 강조(`listBadge`)는 앞 두 작품에 UPDATE·NEW로 켜 둔다 — 한국어 제목 가나다순으로도 두 작품이
 * 앞이라 배열 순서가 서버의 목록 순서(강조 작품 → 나머지, 각각 가나다순)와 같다.
 */
export const animeCatalog = [
  {
    animeId: 1,
    title: {
      ko: '강철의 연금술사',
      en: 'Fullmetal Alchemist',
    } as LocalizedText,
    coverAssetUrl: 'https://cdn.yris.test/covers/1.jpg',
    genreCode: 'action' as string | null,
    totalEpisodes: 64 as number | null,
    listBadge: 'update' as AnimeCard['listBadge'],
  },
  {
    animeId: 2,
    title: { ko: '진격의 거인', en: 'Attack on Titan' } as LocalizedText,
    coverAssetUrl: 'https://cdn.yris.test/covers/2.jpg',
    genreCode: 'action' as string | null,
    totalEpisodes: 87 as number | null,
    listBadge: 'new' as AnimeCard['listBadge'],
  },
  {
    // nullable 2개가 전부 빈 카드 — "그 필드만 생략하고 카드는 정상 렌더"가 기본 목에서도 찍힌다.
    animeId: 3,
    title: {
      ko: '진격의 거인: 최종장',
      en: 'Attack on Titan: Final Season',
    } as LocalizedText,
    coverAssetUrl: 'https://cdn.yris.test/covers/3.jpg',
    genreCode: null as string | null,
    totalEpisodes: null as number | null,
    listBadge: null as AnimeCard['listBadge'],
  },
]

/* ────────────────────────────── 가이드 (FDH-117 §3.8) ────────────────────────────── */

/**
 * 가이드 목 작품 — 시즌 2 × 회차 12(통산 24). 501 = 게시본 5블록 · 502 = "준비 중"(빈 blocks) · 6 = 랜딩
 * 데모가 여는 작품(운영 장송의 프리렌 id — 「프리렌 가이드 열기」 · 챗봇 데모의 넘김), 501과 같은 게시본.
 * 블록 view는 `block-views.ts`의 스키마 유효 예시를 그대로 쓴다(내용 계약은 FDH-118).
 */
export const guideAnime = {
  animeId: 501,
  notReadyId: 502,
  landingDemoId: 6,
  seasons: 2,
  episodesPerSeason: 12,
  title: { ko: '장송의 프리렌', en: "Frieren: Beyond Journey's End" },
  blockTypes: [
    'battle-record',
    'character-graph',
    'clue-board',
    'episode-summary',
    'music-releases',
    'season-summary',
    'world-memo',
  ],
} as const

function guideEpisodeLink(season: number, episode: number) {
  if (season < 1 || season > guideAnime.seasons) return null
  if (episode < 1 || episode > guideAnime.episodesPerSeason) {
    if (episode === 0 && season > 1)
      return {
        seasonNumber: season - 1,
        episodeNumber: guideAnime.episodesPerSeason,
        title: null,
      }
    if (episode > guideAnime.episodesPerSeason && season < guideAnime.seasons)
      return { seasonNumber: season + 1, episodeNumber: 1, title: null }
    return null
  }
  return {
    seasonNumber: season,
    episodeNumber: episode,
    title: episode === 4 ? '마차 여정과 휴식' : null,
  }
}

function buildGuideResponse(
  language: Language,
  animeId: number,
  season: number,
  episode: number,
) {
  const notReady = animeId === guideAnime.notReadyId
  return {
    anime: {
      animeId,
      title: guideAnime.title[language],
      coverAssetUrl: 'https://cdn.mock.example/covers/frieren.jpg',
      totalEpisodes: guideAnime.seasons * guideAnime.episodesPerSeason,
      genreCode: 'fantasy',
    },
    episode: {
      seasonNumber: season,
      episodeNumber: episode,
      title: language === 'ko' ? '검의 마을' : 'Village of the Sword',
      prev: guideEpisodeLink(season, episode - 1),
      next: guideEpisodeLink(season, episode + 1),
    },
    publishedCeiling: { seasonNumber: 1, episodeNumber: 12 },
    blocks: notReady
      ? []
      : guideAnime.blockTypes.map((type) => ({
          type,
          view: blockViewFixtures[type],
          fillerOverlay: null,
        })),
  }
}

/* ────────────────────────────── 고객센터 문의 (FDH-14) ────────────────────────────── */

type MockFormType =
  'anime-request' | 'guide-error-report' | 'free-text' | 'titled-text'

interface MockInquiryCategory {
  slug: string
  formType: MockFormType
  label: LocalizedText
  description: LocalizedText | null
  visitorEmailRequired: boolean
}

/**
 * 문의 카테고리 6종 — 서버 마이그레이션의 시드와 같은 내용·같은 순서다. 라벨·안내는 **서버
 * 저작 텍스트**라 번들이 아니라 응답으로 내려오고, 그래서 목이 그 문구를 들고 있어야 화면이
 * 실물과 같은 모양이 된다.
 *
 * **export 하는 이유**: 테스트가 "목이 준 카테고리가 전부 칩으로 선다"를 단언하려면 개수·순서를
 * 알아야 한다. 숫자를 테스트에 적어 두면 창구가 하나 늘 때 무관한 테스트가 깨진다.
 */
export const inquiryCategories: MockInquiryCategory[] = [
  {
    slug: 'anime-request',
    formType: 'anime-request',
    label: { ko: '작품 추가 요청', en: 'Request a title' },
    description: {
      ko: '아직 없는 작품의 가이드를 요청해요',
      en: 'Ask us to add a guide for a new title',
    },
    visitorEmailRequired: false,
  },
  {
    slug: 'guide-error-report',
    formType: 'guide-error-report',
    label: { ko: '가이드 오류 신고', en: 'Report a guide error' },
    description: {
      ko: '잘못된 내용이나 스포일러를 알려 주세요',
      en: 'Tell us about wrong info or spoilers',
    },
    visitorEmailRequired: false,
  },
  {
    slug: 'bug-report',
    formType: 'free-text',
    label: { ko: '버그 리포트', en: 'Report a bug' },
    description: {
      ko: '이용 중 겪은 오류를 알려 주세요',
      en: 'Tell us about a problem you ran into',
    },
    visitorEmailRequired: false,
  },
  {
    slug: 'feature-request',
    formType: 'free-text',
    label: { ko: '기능 추가 요청', en: 'Request a feature' },
    description: {
      ko: '있었으면 하는 기능을 제안해 주세요',
      en: "Suggest a feature you'd like to see",
    },
    visitorEmailRequired: false,
  },
  {
    slug: 'partnership',
    formType: 'titled-text',
    label: { ko: '제휴 문의', en: 'Partnership' },
    description: {
      ko: '협업·제휴 제안',
      en: 'Collaboration and partnership proposals',
    },
    visitorEmailRequired: true,
  },
  {
    slug: 'other',
    formType: 'free-text',
    label: { ko: '기타', en: 'Other' },
    description: {
      ko: '저작권·권리 침해 등 그 밖의 문의',
      en: 'Copyright claims and other inquiries',
    },
    visitorEmailRequired: false,
  },
]

/** 신고 유형 5종 — 서버 폼 정의가 내려 주는 선택지 그대로다. */
const REPORT_TYPES = [
  'fact-error',
  'spoiler',
  'omission',
  'expression-translation',
  'other',
]

/** 목차 선택지 — 서버가 아는 가이드 블록 어휘 전량이고, 화면이 여기서 교집합을 뽑는다. */
export const INQUIRY_BLOCK_TYPES = [
  'episode-summary',
  'character-graph',
  'season-summary',
  'clue-board',
  'timeline',
  'music-releases',
  'world-memo',
  'battle-record',
  'deduction-board',
  'ability-table',
]

interface MockFormField {
  name: string
  kind: string
  required: boolean
  maxLength: number | null
  options: string[] | null
}

function field(
  name: string,
  kind: string,
  required: boolean,
  maxLength: number | null = null,
  options: string[] | null = null,
): MockFormField {
  return { name, kind, required, maxLength, options }
}

/**
 * 폼 종류별 회원 필드 — 서버의 폼 종류 정의를 그대로 옮긴 것이다. 배열 순서가 화면 순서다.
 *
 * 카테고리마다 폼을 두지 않고 종류를 공유하는 것이 서버 설계라, 목도 같은 모양이어야 "카테고리를
 * 늘려도 FE는 그대로"가 목 위에서 재현된다.
 */
const MEMBER_FORM_FIELDS: Record<MockFormType, MockFormField[]> = {
  'anime-request': [
    field('requestedAnimeTitle', 'text', true, 200),
    field('content', 'textarea', false, 2000),
    field('extra', 'hidden', false),
  ],
  'guide-error-report': [
    field('episode', 'episode', true),
    field('reportType', 'select', true, null, REPORT_TYPES),
    field('blockType', 'select', false, null, INQUIRY_BLOCK_TYPES),
    field('lang', 'display-language', false),
    field('content', 'textarea', true, 2000),
    field('extra', 'hidden', false),
  ],
  'free-text': [
    field('content', 'textarea', true, 2000),
    field('extra', 'hidden', false),
  ],
  'titled-text': [
    field('title', 'text', true, 200),
    field('content', 'textarea', true, 2000),
    field('extra', 'hidden', false),
  ],
}

/** 비회원 폼 = 회원 폼 + 회신 이메일. 필수 여부는 카테고리가 정한다. */
function inquiryFormFields(
  category: MockInquiryCategory,
  isVisitor: boolean,
): MockFormField[] {
  const fields = MEMBER_FORM_FIELDS[category.formType]
  if (!isVisitor) return fields
  return [
    ...fields,
    field('replyEmail', 'email', category.visitorEmailRequired, 254),
  ]
}

function inquiryCategoryList(language: Language) {
  return HttpResponse.json({
    categories: inquiryCategories.map((category, index) => ({
      slug: category.slug,
      label: category.label[language],
      description: category.description?.[language] ?? null,
      displayOrder: index + 1,
    })),
  })
}

/** 폼 정의 응답. 없는 slug 는 404다 — 창구는 전부 두 경로에 열려 있어 경로로 갈리지 않는다. */
function inquiryFormDefinition(slug: string, isVisitor: boolean) {
  const category = inquiryCategories.find((entry) => entry.slug === slug)
  if (!category) {
    return errorProblem(404, 'inquiry-category-not-found')
  }
  return HttpResponse.json({
    slug: category.slug,
    fields: inquiryFormFields(category, isVisitor),
  })
}

/**
 * 접수 응답 — 성공에 본문이 없다.
 *
 * 허니팟에 값이 있으면 저장하는 척도 하지 않지만 **응답은 통과한 요청과 같다**: 거절을 알려 주면
 * 그 응답이 곧 「어느 칸이 함정인가」를 가리킨다. 목이 여기서 400을 내면 그 계약이 목 위에서
 * 뒤집힌다. 칸이 아예 없는 것은 함정이 아니라 폼 정의와 다른 본문이라 400이다.
 */
async function inquirySubmission(request: Request, slug: string) {
  const category = inquiryCategories.find((entry) => entry.slug === slug)
  if (!category) {
    return errorProblem(400, 'invalid-request')
  }
  const body = (await request.json()) as { extra?: unknown }
  // 칸이 아예 없는 것은 폼 정의와 다른 본문이다.
  if (typeof body.extra !== 'string') {
    return errorProblem(400, 'invalid-request')
  }
  // 값이 차 있으면 봇이다. 서버는 저장하지 않고 **접수된 요청과 같은 응답**을 돌려준다 — 거절을
  // 알려 주면 그 응답이 곧 「어느 칸이 함정인가」를 가리킨다. 본문이 없으니 견줄 것도 없다.
  if (body.extra !== '') {
    return new HttpResponse(null, { status: 200 })
  }
  return new HttpResponse(null, { status: 200 })
}

/** 같이보기 로비 목의 페이지 크기 — 서버와 같은 24개다. */
const MOCK_LOBBY_PAGE_SIZE = 24

const MOCK_LOBBY_SORTS = new Set([
  'viewer_count_desc',
  'viewer_count_asc',
  'created_at_desc',
])

/** 로비 검색 정규화 — 서버와 같이 앞뒤 공백 걷기 → NFC → 소문자 → 모든 공백 제거. */
function normalizeLobbySearch(value: string): string {
  return value.trim().normalize('NFC').toLowerCase().replace(/\s+/g, '')
}

function matchesLobbySearch(room: RoomSummary, query: string): boolean {
  return [room.title, room.anime.title.ko, room.anime.title.en]
    .filter((text): text is string => text !== null)
    .some((text) => normalizeLobbySearch(text).includes(query))
}

/**
 * 정렬 — 같은 시청자 수끼리는 시청자 많은 순이면 나중에 생긴 방이, 적은 순이면 먼저 생긴 방이
 * 앞이다(서버 점수에 생성 일련번호가 섞여 있는 것과 같은 결과).
 */
function compareLobbyRooms(sort: string) {
  return (a: RoomSummary, b: RoomSummary): number => {
    const created = a.createdAt.localeCompare(b.createdAt)
    if (sort === 'created_at_desc') return -created
    if (sort === 'viewer_count_asc') {
      return a.viewerCount - b.viewerCount || created
    }
    return b.viewerCount - a.viewerCount || -created
  }
}

/** 작품 후보 — 조건과 무관한 LIVE 전체 기준. 방 수 내림차순, 같으면 작품 ID 오름차순. */
function lobbyFacets(rooms: readonly RoomSummary[]): LobbyPage['facets'] {
  const byAnime = new Map<number, LobbyPage['facets']['animes'][number]>()
  for (const room of rooms) {
    const { cowatchTitleId, animeId, title } = room.anime
    if (title.ko === null && title.en === null) continue
    const entry = byAnime.get(cowatchTitleId) ?? {
      cowatchTitleId,
      animeId,
      title,
      roomCount: 0,
    }
    entry.roomCount += 1
    byAnime.set(cowatchTitleId, entry)
  }
  return {
    animes: [...byAnime.values()].sort(
      (a, b) =>
        b.roomCount - a.roomCount || a.cowatchTitleId - b.cowatchTitleId,
    ),
  }
}

/**
 * `GET /v1/visitors/rooms` 목 — 로비 서버 규칙을 흉내 낸다. 커서는 목 안에서만 쓰는 오프셋
 * 문자열이다. 허용값이 아닌 파라미터는 400 `invalid-request`.
 */
function lobbyRooms(request: Request) {
  const params = new URL(request.url).searchParams
  const sort = params.get('sort') || 'viewer_count_desc'
  const visibility = params.get('visibility') || null
  const cowatchTitleIdRaw = params.get('cowatchTitleId') || null
  const title = normalizeLobbySearch(params.get('title') ?? '')
  const cursor = params.get('cursor') || null

  const cowatchTitleId =
    cowatchTitleIdRaw === null ? null : Number(cowatchTitleIdRaw)
  const offset = cursor === null ? 0 : Number(cursor)
  const titleLength = [...(params.get('title') ?? '').trim().normalize('NFC')]
    .length
  if (
    !MOCK_LOBBY_SORTS.has(sort) ||
    (visibility !== null &&
      visibility !== 'PUBLIC' &&
      visibility !== 'PRIVATE') ||
    (cowatchTitleId !== null &&
      (!Number.isInteger(cowatchTitleId) || cowatchTitleId < 1)) ||
    titleLength > 50 ||
    !Number.isInteger(offset) ||
    offset < 0
  ) {
    return errorProblem(400, 'invalid-request')
  }

  const live = getMockCowatchRooms().filter((room) => room.status === 'LIVE')
  const matched = live
    .filter((room) => visibility === null || room.visibility === visibility)
    .filter(
      (room) =>
        cowatchTitleId === null || room.anime.cowatchTitleId === cowatchTitleId,
    )
    .filter((room) => title === '' || matchesLobbySearch(room, title))
    .sort(compareLobbyRooms(sort))

  const next = offset + MOCK_LOBBY_PAGE_SIZE
  const page: LobbyPage = {
    items: matched.slice(offset, next),
    facets: lobbyFacets(live),
    nextCursor: next < matched.length ? String(next) : null,
    total: matched.length,
  }
  return HttpResponse.json(page)
}

const JOIN_CODE_PATTERN = /^[A-Za-z0-9]{4,20}$/

/** 끝난 방 R3 — 로비에는 없고 단건만 한 시간 전에 끝난 방으로 온다. */
function endedRoomR3(): RoomSummary {
  const a1 = MOCK_COWATCH_TITLES.find((title) => title.cowatchTitleId === 17)
  const first = a1?.seasons[0]?.episodes[0]
  const ref: EpisodeRef = {
    cowatchEpisodeId: first?.cowatchEpisodeId ?? 4127,
    season: 2,
    episode: 1,
  }
  return {
    roomId: MOCK_ROOM_R3_ID,
    title: '끝난 진격 방',
    status: 'ENDED',
    visibility: 'PUBLIC',
    anime: {
      cowatchTitleId: 17,
      animeId: 9,
      title: { ko: '진격의 거인', en: 'Attack on Titan' },
      coverAssetUrl: '/covers/101.svg',
      bannerAssetUrl: '/covers/101.svg',
    },
    episodeRange: { start: ref, end: ref },
    nowEpisode: null,
    host: {
      userId: '00000000-0000-7000-8000-000000000001',
      nickname: '민우',
      nicknameCode: '001233',
    },
    viewerCount: 0,
    createdAt: new Date(Date.now() - 3 * 3_600_000).toISOString(),
    endedAt: new Date(Date.now() - 3_600_000).toISOString(),
    scheduledStartsAt: null,
  }
}

function mockRoomById(roomId: string): RoomSummary | undefined {
  if (roomId === MOCK_ROOM_R3_ID) return endedRoomR3()
  return getMockCowatchRooms().find((room) => room.roomId === roomId)
}

function episodeRefOf(
  cowatchTitleId: number,
  cowatchEpisodeId: unknown,
): EpisodeRef | null {
  const title = mockCowatchTitles().find(
    (candidate) => candidate.cowatchTitleId === cowatchTitleId,
  )
  for (const season of title?.seasons ?? []) {
    const episode = season.episodes.find(
      (candidate) => candidate.cowatchEpisodeId === cowatchEpisodeId,
    )
    if (episode) {
      return {
        cowatchEpisodeId: episode.cowatchEpisodeId,
        season: season.number,
        episode: episode.number,
      }
    }
  }
  return null
}

/**
 * `POST /v1/rooms` 목 — 서버 입력 규칙을 흉내 내고, 만든 방은 공용 목에 더해 로비에 보이게 한다.
 *
 * 방 OTT(`provider`)는 없거나 null이면 넷플릭스, 아는 세 값 밖이면 400이다. 시작 회차에 그 OTT 링크가 없으면 422
 * `episode-range-invalid`다(SD-24, 넷플릭스 방도).
 */
async function createMockRoom(request: Request) {
  const body = (await request.json()) as Record<string, unknown>
  const provider = body.provider ?? 'NETFLIX'
  if (
    provider !== 'NETFLIX' &&
    provider !== 'TVING' &&
    provider !== 'COUPANG_PLAY'
  ) {
    return errorProblem(400, 'invalid-request')
  }
  const title = typeof body.title === 'string' ? body.title.trim() : ''
  const titleLength = [...title].length
  const range = body.episodeRange as Record<string, unknown> | undefined
  const visibility = body.visibility
  if (
    titleLength < 1 ||
    titleLength > 50 ||
    (visibility !== 'PUBLIC' && visibility !== 'PRIVATE') ||
    typeof body.cowatchTitleId !== 'number' ||
    range === undefined ||
    (visibility === 'PUBLIC' && 'joinCode' in body) ||
    (visibility === 'PRIVATE' &&
      (typeof body.joinCode !== 'string' ||
        !JOIN_CODE_PATTERN.test(body.joinCode)))
  ) {
    return errorProblem(400, 'invalid-request')
  }
  const anime = mockCowatchTitles().find(
    (candidate) => candidate.cowatchTitleId === body.cowatchTitleId,
  )
  if (anime === undefined) return errorProblem(422, 'anime-not-supported')
  const start = episodeRefOf(anime.cowatchTitleId, range.startCowatchEpisodeId)
  const end = episodeRefOf(anime.cowatchTitleId, range.endCowatchEpisodeId)
  if (
    start === null ||
    end === null ||
    (start.season ?? 0) * 1_000 + (start.episode ?? 0) >
      (end.season ?? 0) * 1_000 + (end.episode ?? 0)
  ) {
    return errorProblem(422, 'episode-range-invalid')
  }
  if (ottLinkOf(start.cowatchEpisodeId, provider) === null) {
    return errorProblem(422, 'episode-range-invalid')
  }
  const created = addMockRoom({
    roomId: `r_${crypto.randomUUID().replaceAll('-', '')}`,
    title,
    visibility,
    anime: {
      cowatchTitleId: anime.cowatchTitleId,
      animeId: anime.animeId,
      title: anime.title,
      coverAssetUrl: null,
      bannerAssetUrl: null,
    },
    episodeRange: { start, end },
    nowEpisode: null,
    host: MOCK_REQUESTER,
    provider,
  })
  addMockParticipation(created.roomId)
  return HttpResponse.json(
    toMockSnapshot(created, { isMember: true, isHost: true }),
  )
}

/**
 * `POST /v1/rooms/{id}/join` 목 — 비번방은 공용 목 비밀번호로 대조한다. 들어오면 그 신원(회원·비회원)이 참여
 * 중인 방이 되어 단건 조회의 `me`가 선다(채팅 화면이 참여자인지 본다).
 */
async function joinMockRoom(request: Request, roomId: string) {
  const room = mockRoomById(roomId)
  if (room === undefined) return errorProblem(404, 'room-not-found')
  if (room.status === 'ENDED') return errorProblem(409, 'room-ended')
  const body = (await request.json()) as { joinCode?: unknown }
  if (room.visibility === 'PRIVATE') {
    if (
      typeof body.joinCode !== 'string' ||
      !JOIN_CODE_PATTERN.test(body.joinCode)
    ) {
      return body.joinCode === undefined
        ? errorProblem(403, 'join-condition-failed')
        : errorProblem(400, 'invalid-request')
    }
    if (body.joinCode !== MOCK_JOIN_CODE) {
      return errorProblem(403, 'join-condition-failed')
    }
  }
  const requester = mockRequesterOf(request)
  addMockParticipation(room.roomId, requester.userId)
  return HttpResponse.json(toMockSnapshot(room, { isMember: true, requester }))
}

/** 같이보기 회원 전용(방 만들기·차단 4종)을 비회원 토큰으로 불렀다. */
function memberRequired(request: Request) {
  return mockGuestOf(request) === null
    ? null
    : errorProblem(403, 'member-required')
}

/** 작품 목록 목 — 20개씩, 검색어가 없으면 작품명 순, 있으면 두 언어 작품명 부분 일치. 목록용 포스터를 싣는다. */
function cowatchTitleList(request: Request) {
  const params = new URL(request.url).searchParams
  const page = Number(params.get('page') ?? '1')
  const rawQuery = params.get('query') ?? ''
  // 서버는 앞뒤 공백을 뺀 코드 포인트로 100자를 넘는 검색어를 거절한다.
  if ([...rawQuery.trim()].length > 100) {
    return errorProblem(400, 'invalid-request')
  }
  const query = rawQuery.toLowerCase().replace(/\s+/g, '')
  const matched = mockCowatchTitles()
    .filter(
      (title) =>
        query === '' ||
        [title.title.ko, title.title.en].some(
          (name) =>
            name !== null &&
            name.toLowerCase().replace(/\s+/g, '').includes(query),
        ),
    )
    // 서버와 같은 순서 — 가이드 있는 작품(이은 우리 작품) 먼저, 그다음 한국어 작품명 순.
    .sort(
      (a, b) =>
        Number(a.animeId === null) - Number(b.animeId === null) ||
        (a.title.ko ?? '').localeCompare(b.title.ko ?? '', 'ko'),
    )
  const size = 20
  return HttpResponse.json({
    items: matched
      .slice((page - 1) * size, page * size)
      .map(({ cowatchTitleId, animeId, title }) => ({
        cowatchTitleId,
        animeId,
        title,
        coverAssetUrl: mockCowatchTitleCover(cowatchTitleId),
      })),
    page,
    size,
    total: matched.length,
  })
}

/* ────────────────────────────── 회차 추론 (FDH-257 · ARCH-FDH-112 §5) ────────────────────────────── */

/**
 * 회차 목록의 게시 상한 기본값 — 가이드 목 축(2시즌 × 12화)의 (2, 8)이다. 기본 추론 후보
 * (2, 11)이 상한 뒤라 dev 화면에서 「가이드 준비 중」이 바로 보인다(SPEC-FDH-112-web §2.8).
 */
export const mockPublishedCeiling = { seasonNumber: 2, episodeNumber: 8 }

/** 기본 추론 후보 — 검색 점수 순이라는 계약만 흉내 낸다(엔진 판정은 SPEC-FDH-112-engine 몫). */
export const mockRecallCandidates = [
  { seasonNumber: 1, episodeNumber: 3 },
  { seasonNumber: 2, episodeNumber: 5 },
  { seasonNumber: 2, episodeNumber: 11 },
]

type MockRecallStatus = 'queued' | 'succeeded' | 'failed' | 'timed_out'

interface MockRecallTurn {
  text: string
  status: MockRecallStatus
  deadlineAt: string
  result?: {
    status: 'candidates' | 'need_more' | 'exhausted' | 'off_topic'
    candidates: { seasonNumber: number; episodeNumber: number }[]
    canSubmit: boolean
    turn: number
  }
  error?: { code: string }
}

interface MockRecallChat {
  animeId: number
  lang: Language
  lastSeq: number
  turns: number
  charged: boolean
  messages: Map<number, MockRecallTurn>
}

/**
 * 목 chatbot-api의 상태 — 대화 해시·한도 계수를 흉내 낸다. 동일 순번 규칙(ARCH §5)은 계약이라
 * 목도 지킨다: 같은 순번·같은 입력의 재전송은 재실행 없이 현재 스냅샷, 다른 입력은 409.
 *
 * 작업은 GET이 올 때 끝난다(대기 GET이 최종을 받아 오는 흐름). dev에서는 `searchDelayMs`만큼
 * 기다려 「지금 찾고있어요」가 보이게 하고, 테스트는 0이다(`browser.ts`가 켠다).
 */
const mockRecall = {
  chats: new Map<string, MockRecallChat>(),
  used: 0,
  resetsAt: null as string | null,
  searchDelayMs: 0,
}

/** 테스트 격리용 — 목 대화·한도는 모듈 싱글턴이라 테스트 사이에 샌다. */
export function resetMockRecallState(): void {
  mockRecall.chats.clear()
  mockRecall.used = 0
  mockRecall.resetsAt = null
}

/** dev 전용 — 대기 GET이 결과를 돌려주기까지의 시간. */
export function setMockRecallSearchDelay(ms: number): void {
  mockRecall.searchDelayMs = ms
}

const RECALL_LIMIT = 5
const RECALL_UUID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/** 시각은 ISO-8601 UTC 초 단위다(SPEC-FDH-112-api §3.3). */
function isoSeconds(epochMs: number): string {
  return new Date(Math.ceil(epochMs / 1000) * 1000)
    .toISOString()
    .replace('.000Z', 'Z')
}

function recallProblem(
  status: number,
  type: string,
  extra: Record<string, unknown> = {},
  headers: Record<string, string> = {},
) {
  return HttpResponse.json(
    {
      type,
      title: type,
      status,
      detail: `mock: ${type}`,
      instance: '/mock',
      ...extra,
    },
    {
      status,
      headers: { 'Content-Type': 'application/problem+json', ...headers },
    },
  )
}

function mockRecallQuota() {
  return {
    remaining: Math.max(0, RECALL_LIMIT - mockRecall.used),
    resetsAt: mockRecall.resetsAt,
  }
}

function mockRecallSnapshot(chatId: string, chat: MockRecallChat) {
  const turn = chat.messages.get(chat.lastSeq)
  if (!turn) throw new Error('mock: 대화에 마지막 순번이 없다')
  const isFinal = turn.status !== 'queued'
  const last =
    turn.status === 'succeeded'
      ? { seq: chat.lastSeq, status: turn.status, result: turn.result }
      : turn.status === 'queued'
        ? { seq: chat.lastSeq, status: turn.status }
        : { seq: chat.lastSeq, status: turn.status, error: turn.error }
  return {
    chatId,
    nextSeq: chat.lastSeq + 1,
    deadlineAt: isFinal ? null : turn.deadlineAt,
    pollAfterMs: 0,
    last,
    quota: mockRecallQuota(),
  }
}

/** 작업 흉내 — 주제 밖 단어가 있으면 `off_topic`, 아니면 기본 후보. 5번째면 입력을 닫는다. */
function settleMockRecallTurn(chat: MockRecallChat, turn: MockRecallTurn) {
  chat.turns += 1
  const isLast = chat.turns >= RECALL_LIMIT
  const offTopic = /날씨|weather/i.test(turn.text)
  turn.status = 'succeeded'
  turn.result = {
    status: offTopic ? 'off_topic' : 'candidates',
    candidates: offTopic ? [] : mockRecallCandidates,
    canSubmit: !isLast,
    turn: chat.turns,
  }
  if (!chat.charged) {
    chat.charged = true
    mockRecall.used += 1
    mockRecall.resetsAt ??= isoSeconds(Date.now() + 24 * 60 * 60 * 1000)
  }
}

interface MockRecallBody {
  seq?: unknown
  animeId?: unknown
  lang?: unknown
  text?: unknown
}

function isValidRecallBody(body: MockRecallBody): body is {
  seq: number
  animeId: number
  lang: Language
  text: string
} {
  return (
    Number.isInteger(body.seq) &&
    (body.seq as number) >= 1 &&
    Number.isInteger(body.animeId) &&
    (body.animeId as number) >= 1 &&
    SUPPORTED_LANGUAGES.some((language) => language === body.lang) &&
    typeof body.text === 'string' &&
    body.text.trim().length >= 1 &&
    [...body.text.trim()].length <= 500
  )
}

const recallHandlers = [
  http.get('*/v1/episode-recall/quota', ({ request }) => {
    if (!isAuthenticated(request)) {
      return recallProblem(401, 'unauthenticated')
    }
    return HttpResponse.json({ ...mockRecallQuota(), limit: RECALL_LIMIT })
  }),

  http.post(
    '*/v1/episode-recall/chats/:chatId/messages',
    async ({ request, params }) => {
      if (!isAuthenticated(request)) {
        return recallProblem(401, 'unauthenticated')
      }
      const chatId = String(params.chatId)
      const body = (await request.json()) as MockRecallBody
      if (!RECALL_UUID.test(chatId) || !isValidRecallBody(body)) {
        return recallProblem(400, 'invalid-request')
      }
      const chat = mockRecall.chats.get(chatId)
      const register = (target: MockRecallChat) => {
        target.lastSeq = body.seq
        target.messages.set(body.seq, {
          text: body.text,
          status: 'queued',
          deadlineAt: isoSeconds(Date.now() + 45_000),
        })
        return HttpResponse.json(mockRecallSnapshot(chatId, target), {
          status: 202,
        })
      }

      if (!chat) {
        if (body.seq !== 1) return recallProblem(409, 'recall-state-stale')
        if (mockRecall.used >= RECALL_LIMIT) {
          return recallProblem(
            429,
            'recall-quota-exhausted',
            { resetsAt: mockRecall.resetsAt },
            { 'Retry-After': '60' },
          )
        }
        const created: MockRecallChat = {
          animeId: body.animeId,
          lang: body.lang,
          lastSeq: 0,
          turns: 0,
          charged: false,
          messages: new Map(),
        }
        mockRecall.chats.set(chatId, created)
        return register(created)
      }

      const existing = chat.messages.get(body.seq)
      if (existing) {
        return existing.text === body.text
          ? HttpResponse.json(mockRecallSnapshot(chatId, chat), { status: 202 })
          : recallProblem(409, 'recall-request-conflict')
      }
      if (body.seq !== chat.lastSeq + 1) {
        return recallProblem(409, 'recall-state-stale')
      }
      if (chat.messages.get(chat.lastSeq)?.status === 'queued') {
        return recallProblem(409, 'recall-in-progress')
      }
      if (chat.turns >= RECALL_LIMIT) {
        return recallProblem(409, 'recall-turn-limit')
      }
      if (chat.animeId !== body.animeId || chat.lang !== body.lang) {
        return recallProblem(400, 'recall-state-invalid')
      }
      return register(chat)
    },
  ),

  http.get('*/v1/episode-recall/chats/:chatId', async ({ request, params }) => {
    if (!isAuthenticated(request)) {
      return recallProblem(401, 'unauthenticated')
    }
    const chatId = String(params.chatId)
    if (!RECALL_UUID.test(chatId)) {
      return recallProblem(400, 'invalid-request')
    }
    const chat = mockRecall.chats.get(chatId)
    if (!chat) return recallProblem(404, 'recall-chat-not-found')
    const turn = chat.messages.get(chat.lastSeq)
    if (turn?.status === 'queued') {
      if (mockRecall.searchDelayMs > 0) await delay(mockRecall.searchDelayMs)
      // 대기 중 다른 GET이 먼저 끝냈으면 두 번 정산하지 않는다(같은 순번 정산 1회 — LD-21).
      if (turn.status === 'queued') settleMockRecallTurn(chat, turn)
    }
    return HttpResponse.json(mockRecallSnapshot(chatId, chat))
  }),
]

/** MSW 요청 핸들러. 브라우저(dev)와 Node(test)에서 함께 쓴다. */
export const handlers = [
  ...recallHandlers,
  ...guideRequestHandlers,
  ...eventKurumiHandlers,
  ...eventCommentHandlers,
  ...mainBannerHandlers,
  ...noticeSnackbarHandlers,
  ...eventListHandlers,
  ...trendingHandlers,
  ...animeLikeHandlers,
  ...tierListHandlers,

  // ── 디스코드 초대 링크 (SPEC-FDH-404) — cowatch-api 공개 조회. 없음·실패는 테스트가 `server.use()`로 덮는다.
  http.get('*/v1/discord', () =>
    HttpResponse.json({ inviteUrl: 'https://discord.gg/yris-mock' }),
  ),

  // ── 회차 목록 (FDH-100 · SPEC-FDH-26-episode-dialog ED-d) — 무인증 공개. 축은 가이드
  // 목과 동일(2시즌 × 12화 — guideAnime). 제목은 s1e4에만 있다(가이드 목의 회차 제목 규약과
  // 정합 — 나머지는 null이라 번호만 표시하는 케이스 #9가 기본 목에서 바로 보인다).
  // 표시 번호(SPEC-FDH-371-core-web)는 가이드 목 작품(501)만 시즌 2를 0화부터 센다 — 무직전생 2기처럼
  // 주소 `/guide/2/1`이 「S2 · 0화」로 보이는 경우를 목에서 바로 본다. 나머지 작품은 시즌 안 번호와 같다. ──
  http.get('*/v1/anime/:animeId/episodes', ({ request, params }) => {
    const language = readLanguage(request)
    const startsAtZero = Number(params.animeId) === guideAnime.animeId
    if (!language) {
      return problemDetail(400, 'Invalid lang')
    }
    return HttpResponse.json({
      // 게시 상한(FDH-257 · ARCH-FDH-112 §5) — 회차 추론 후보의 「준비 중」 판정 원천.
      publishedCeiling: mockPublishedCeiling,
      seasons: Array.from({ length: guideAnime.seasons }, (_, s) => ({
        seasonNumber: s + 1,
        episodes: Array.from(
          { length: guideAnime.episodesPerSeason },
          (_, e) => ({
            episodeNumber: e + 1,
            displayEpisodeNumber: startsAtZero && s === 1 ? e : e + 1,
            title:
              s === 0 && e === 3
                ? language === 'ko'
                  ? '마차 여정과 휴식'
                  : 'Wagon Ride and Rest'
                : null,
          }),
        ),
      })),
    })
  }),

  // ── 가이드 조회 (FDH-116 계약 목 — optional 인증·404 마스킹·준비 중) ──
  http.get('*/v1/anime/:animeId/guide', ({ request, params }) => {
    const language = readLanguage(request)
    const url = new URL(request.url)
    const season = Number(url.searchParams.get('season'))
    const episode = Number(url.searchParams.get('episode'))
    if (
      !language ||
      !Number.isInteger(season) ||
      season < 1 ||
      !Number.isInteger(episode) ||
      episode < 1
    ) {
      return errorProblem(400, 'invalid-request')
    }
    const animeId = Number(params.animeId)
    if (
      animeId !== guideAnime.animeId &&
      animeId !== guideAnime.notReadyId &&
      animeId !== guideAnime.landingDemoId
    ) {
      // 여섯 사유 공통 단일 404 — 사유 구분 없음(FR-11 마스킹).
      return errorProblem(404, 'guide-not-found')
    }
    if (season > guideAnime.seasons || episode > guideAnime.episodesPerSeason) {
      return errorProblem(404, 'guide-not-found')
    }
    // core-api의 `/v1` 필터처럼 방문자 번호를 싣는다 — 가이드 화면의 챗봇이 비로그인으로 물을 번호다.
    return HttpResponse.json(
      buildGuideResponse(language, animeId, season, episode),
      { headers: visitorIdHeader(resolveMockVisitorId(request)) },
    )
  }),

  // ── 읽음 이력(FDH-28 소유 계약의 소비 목) — 가이드 착지 입력. 기본은 이력 없음. ──
  http.get('*/v1/users/me/reading-history', ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    return HttpResponse.json({ items: [] })
  }),

  // ── 동기화 병합(FDH-121 progress-be §3.3). 기본 목은 **전량 수용·skipped 없음**이다 —
  // 제외 안내·400 거부는 각 테스트가 `server.use()`로 덮어 만든다. ──
  http.post('*/v1/users/me/reading-history/sync', async ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    const body = (await request.json()) as {
      v?: number
      progress?: Record<string, MockAxisEntry>
      recentView?: Record<string, MockAxisEntry>
    }
    // 형식 위반은 **전체 거부**다(부분 수용 없음). 목이 검사하는 것은 계약의 문턱인 `v`와
    // 두 축 객체의 존재뿐 — 값 범위 검증까지 흉내 내면 목이 서버를 재구현하게 된다.
    if (body?.v !== 1 || !body.progress || !body.recentView) {
      return errorProblem(400, 'invalid-request')
    }
    return HttpResponse.json({
      items: mergeMockAxes(body.progress, body.recentView),
      skipped: [],
    })
  }),

  // ── 진행도 선언(FDH-28 소유 계약의 소비 목 — FDH-120). 실서버는 204·본문 없음. ──
  http.put('*/v1/users/me/progress/:animeId', ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    return new HttpResponse(null, { status: 204 })
  }),

  // ── 작품 목록·검색 (FDH-27 list·entry) — q 필터링 시늉 금지(SPEC §3). 경로가 정확히
  // /v1/anime라 가이드 조회(*/v1/anime/:animeId/guide)와 겹치지 않는다.
  // recentView는 인증 시에만 부착(SPEC-FDH-27-entry) — 기본 목은 1번 작품에만 이력을 준다. ──
  http.get('*/v1/anime', ({ request }) => {
    const language = readLanguage(request)
    if (!language) {
      return problemDetail(400, 'Invalid lang')
    }
    const authenticated = isAuthenticated(request)
    // 서버는 `q`로 거른다(제목·별칭 부분 일치) — 목이 전량을 돌려주면 검색을 손으로 볼 수 없다.
    const q = new URL(request.url).searchParams.get('q')?.trim().toLowerCase()
    const matched =
      q === undefined || q === ''
        ? animeCatalog
        : animeCatalog.filter((anime) =>
            Object.values(anime.title).some((title) =>
              title.toLowerCase().includes(q),
            ),
          )
    return HttpResponse.json({
      items: matched.map((anime) => ({
        animeId: anime.animeId,
        title: anime.title[language],
        coverAssetUrl: anime.coverAssetUrl,
        genreCode: anime.genreCode,
        totalEpisodes: anime.totalEpisodes,
        recentView:
          authenticated && anime.animeId === 1
            ? { seasonNumber: 1, episodeNumber: 8 }
            : null,
        // 기본 목의 작품은 전부 게시된 가이드가 있다 — 「준비 중」 카드는 테스트가 server.use()로 덮는다.
        hasViewableGuide: true,
        // 서버는 준비 중(false) 작품의 강조를 null로 가려 내보낸다 — 기본 목은 전부 가이드가 있어
        // 값 그대로다.
        listBadge: anime.listBadge,
      })),
    })
  }),

  http.get('*/v1/main', ({ request }) => {
    const language = readLanguage(request)
    if (!language) {
      return problemDetail(400, 'Invalid lang')
    }
    // optional 인증 — "비로그인 요청도 200이며 `recentlyViewedGuides`만 빈 배열이다(401이 아니다)".
    const authenticated = request.headers.has('Authorization')

    // core-api의 `/v1` 필터처럼 방문자 번호를 싣는다 — 웹이 사본으로 적는다.
    return HttpResponse.json(
      {
        guideSections: curationSections.map((section) => ({
          slug: section.slug,
          title: section.title[language],
          sectionSubtitle: section.sectionSubtitle?.[language] ?? null,
          displayOrder: section.displayOrder,
          itemCount: section.items.length,
        })),
        recentlyViewedGuides: authenticated
          ? recentlyViewedGuides.map((guide) => ({
              animeId: guide.animeId,
              title: guide.title[language],
              coverAssetUrl: guide.coverAssetUrl,
            }))
          : [],
      },
      { headers: visitorIdHeader(resolveMockVisitorId(request)) },
    )
  }),

  http.get('*/v1/curation-sections/:slug/items', ({ request, params }) => {
    const language = readLanguage(request)
    if (!language) {
      return problemDetail(400, 'Invalid lang')
    }
    const section = curationSections.find((entry) => entry.slug === params.slug)
    if (!section) {
      return problemDetail(404, 'Unknown curation section')
    }

    return HttpResponse.json(
      {
        items: section.items.map((item) => ({
          animeId: item.animeId,
          title: item.title[language],
          coverAssetUrl: item.coverAssetUrl,
          genreCode: item.genreCode,
          totalEpisodes: item.totalEpisodes,
          recommendationReason: item.recommendationReason?.[language] ?? null,
          hasViewableGuide: true,
        })),
      },
      { headers: visitorIdHeader(resolveMockVisitorId(request)) },
    )
  }),

  /**
   * 부팅·401 복구 공용. 기본은 **비로그인 착지**(401 `refresh-rejected`)다 — 만료 세션의 정상
   * 경로이고, 모달도 오류도 띄우지 않는 것이 맞다(케이스 4). 로그인 흔적이 없는 부팅은 이 요청을
   * 아예 보내지 않는다(FDH-234 SD-33).
   */
  http.post('*/auth/refresh', () => {
    if (!mockAuthState.isSignedIn) {
      return errorProblem(401, 'refresh-rejected')
    }
    return HttpResponse.json({ accessToken: issueMockAccessToken() })
  }),

  /**
   * 같이보기 비회원 토큰 — 비회원 쿠키가 있으면 본문 없이도 같은 비회원으로 준다. 없으면 「만 14세 이상이에요」
   * 확인(`ageConfirmed: true`)이 있어야 비회원을 만들고, 없으면 400 `age-confirmation-required`다. 회원 쿠키는
   * 보지 않는다(서로 섞이지 않는다).
   */
  http.post('*/auth/guest', async ({ request }) => {
    const existing = mockGuestCookieValue()
    if (existing !== null) {
      return HttpResponse.json({ accessToken: mockGuestAccessToken(existing) })
    }
    const body: unknown = await request.json().catch(() => null)
    const isConfirmed =
      typeof body === 'object' &&
      body !== null &&
      'ageConfirmed' in body &&
      body.ageConfirmed === true
    if (!isConfirmed) return errorProblem(400, 'age-confirmation-required')
    return HttpResponse.json({
      accessToken: mockGuestAccessToken(issueMockGuestCookie()),
    })
  }),

  /** 가입 확정 — 204이고 **AT는 오지 않는다**. 호출부가 이어서 부팅 refresh를 돈다(§5). */
  http.post('*/auth/signup', async ({ request }) => {
    const body = (await request.json()) as {
      consents?: unknown[]
      profile?: { birthDate?: string }
    }
    // 생년월일 누락은 400 — 계정이 생기지 않는다(SPEC-FDH-128-api 케이스 7 · SC-3).
    if (!body.profile?.birthDate) {
      return errorProblem(400, 'invalid-request')
    }
    // 화면이 먼저 막지만 서버 판정이 최종이다(ARCH-FDH-128 §6 D-2 · api SPEC 케이스 2).
    if (!isAtLeastFourteen(body.profile.birthDate)) {
      return errorProblem(422, 'underage')
    }
    if (!body.consents?.length) {
      return errorProblem(422, 'consent-incomplete', {
        pendingPolicies: [
          { slug: 'privacy-policy', latestVersion: 3 },
          { slug: 'terms', latestVersion: 2 },
        ],
      })
    }
    mockAuthState.isSignedIn = true
    return new HttpResponse(null, { status: 204 })
  }),

  /** 재동의 확정 — 요청 형식은 signup에서 `profile`만 빠진 모양이다(ARCH §5). */
  http.post('*/auth/reconsent', async ({ request }) => {
    const body = (await request.json()) as { consents?: unknown[] }
    if (!body.consents?.length) {
      return errorProblem(403, 'reconsent-required', {
        pendingPolicies: [{ slug: 'privacy-policy', latestVersion: 3 }],
      })
    }
    mockAuthState.isSignedIn = true
    return new HttpResponse(null, { status: 204 })
  }),

  /** 로그아웃 — RT 쿠키만 쓰는 멱등 경로라 서버는 항상 204다. */
  http.post('*/auth/logout', () => {
    mockAuthState.isSignedIn = false
    return new HttpResponse(null, { status: 204 })
  }),

  /** 탈퇴 — AT가 필요하다(soft-delete + 세션 종료를 서버가 한 트랜잭션으로 한다). */
  http.delete('*/auth/me', ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    mockAuthState.isSignedIn = false
    return new HttpResponse(null, { status: 204 })
  }),

  /** 표시용 3종 — 계약은 **정확히 이 3필드**다(NFR-2 · ARCH §6 D-3). */
  http.get('*/v1/users/me', ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    return HttpResponse.json({
      // 활성 계정은 닉네임·코드를 항상 갖는다 — DB 제약이 지킨다(ARCH §4 불변식).
      nickname: mockAuthState.profile.nickname,
      nicknameCode: mockAuthState.profile.nicknameCode,
      email: mockUserEmail,
    })
  }),

  /**
   * 조회 — 새 서버 모양이다: `account` 3종이 붙고 옛 3필드(`language`·`languageSource`·
   * `profileImageUrl`)는 없다(ARCH-FDH-209 §5 · SPEC-FDH-209-web §3.8). 옛 모양은 테스트가
   * `server.use`로 덮어 재현한다(케이스 33).
   */
  http.get('*/v1/users/me/profile', ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    return HttpResponse.json({
      account: {
        name: mockUserName,
        email: mockUserEmail,
        provider: 'GOOGLE',
      },
      ...mockAuthState.profile,
    })
  }),

  /**
   * 일괄 교체(PUT) — 본문은 세 항목뿐이고 닉네임은 필수다(ARCH §6 D-12 · api SPEC §3.2).
   *
   * 생년월일·표시 언어는 실려 와도 무시한다(§6 D-14 · SD-30). 코드는 서버 발급 값이라 요청에서
   * 받지 않고, **닉네임이 바뀔 때만** 다시 발급한다.
   *
   * 성공은 200 + 저장된 프로필 5종이다(ARCH-FDH-209 §6 LD-6). 옛 서버의 204는 테스트가
   * `server.use`로 덮어 재현한다(케이스 37).
   */
  http.put('*/v1/users/me/profile', async ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    const body = (await request.json()) as {
      nickname?: string
      gender?: ProfileSaved['gender']
      countryCode?: string | null
    }
    // 허용 문자 검증이 금칙어 판정보다 앞이다(api SPEC §3.2 · 케이스 35).
    if (!body.nickname || !nicknameSchema.safeParse(body.nickname).success) {
      return errorProblem(400, 'invalid-request')
    }
    // 문자 검사 → 시도 한도 → 12시간 제한 순은 서버 판정 순서와 같다(ARCH-FDH-327 §5). 거절을 이름
    // 하나씩에 묶어 두어 그 뒤 검사불가·금칙어의 순서는 결과를 바꾸지 않는다.
    if (body.nickname === attemptsExceededMockNickname) {
      return errorProblem(429, 'nickname-attempts-exceeded', {
        nextAttemptAt: isoSeconds(Date.now() + NICKNAME_ATTEMPT_RETRY_MS),
      })
    }
    if (body.nickname === cooldownMockNickname) {
      return errorProblem(429, 'nickname-change-cooldown', {
        nextChangeAt: isoSeconds(Date.now() + NICKNAME_COOLDOWN_MS),
      })
    }
    if (body.nickname === checkUnavailableMockNickname) {
      return errorProblem(503, 'nickname-check-unavailable')
    }
    if (blockedMockNicknames.has(body.nickname)) {
      return errorProblem(422, 'nickname-rejected')
    }
    const countryCode = body.countryCode?.toUpperCase() ?? null
    const isRenamed = body.nickname !== mockAuthState.profile.nickname
    mockAuthState.profile = {
      ...mockAuthState.profile,
      nickname: body.nickname,
      gender: body.gender ?? null,
      countryCode,
      nicknameCode: isRenamed
        ? issueMockCode()
        : mockAuthState.profile.nicknameCode,
    }
    return HttpResponse.json(mockAuthState.profile)
  }),

  /** 정책 문서 — 비로그인도 연다(US-7.1). 언어는 조회 키에 실려 온다(D-53). */
  http.get('*/v1/policies/:slug', ({ request, params }) => {
    const language = readLanguage(request)
    if (!language) {
      return errorProblem(400, 'invalid-request')
    }
    const document = policyDocuments[String(params.slug)]
    if (!document) {
      return errorProblem(404, 'policy-not-found')
    }

    return HttpResponse.json({
      slug: params.slug,
      version: document.version,
      publishedAt: '2026-07-01T00:00:00Z',
      lang: language,
      body: document.body[language],
    })
  }),

  // 알림 신청 — 기본은 202 무본문 균일(신규·중복 무차별 — enumeration 차단이라 목도 저장
  // 상태를 갖지 않는다). 400·429·5xx 엣지는 테스트 안 `server.use()`로 덮는다.
  http.post(
    '*/v1/notify-signups',
    ({ request }) =>
      new HttpResponse(null, {
        status: 202,
        headers: visitorIdHeader(resolveMockVisitorId(request)),
      }),
  ),

  // 회차 목록 — 잠정 경로(BE 계약 동결 · SPEC-FDH-26-episode-dialog §3). 실계약 확정 시 교체.
  http.get('*/v1/anime/:animeId/episodes', ({ request, params }) => {
    const language = readLanguage(request)
    if (!language) {
      return problemDetail(400, 'Invalid lang')
    }
    const seasons =
      episodeSeasonsByAnimeId[Number(params.animeId)] ?? defaultEpisodeSeasons

    return HttpResponse.json({
      publishedCeiling: mockPublishedCeiling,
      seasons: seasons.map((season) => ({
        seasonNumber: season.seasonNumber,
        episodes: season.episodes.map((episode) => ({
          episodeNumber: episode.episodeNumber,
          // 서버가 `?lang=`로 해소를 끝낸 단일 값 — 결손 언어는 null로 내려간다.
          title: episode.title?.[language] ?? null,
        })),
      })),
    })
  }),

  // ── 고객센터 문의 (FDH-14) — 회원·비회원이 다른 경로다. 목록 내용은 같고, 폼 정의는
  // 비회원 쪽만 닫힌 카테고리를 404로 막는다. ──
  http.get('*/v1/inquiry-categories', ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    const language = readLanguage(request)
    if (!language) {
      return errorProblem(400, 'invalid-request')
    }
    return inquiryCategoryList(language)
  }),

  http.get('*/v1/inquiry-categories/:slug/form', ({ request, params }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    if (!readLanguage(request)) {
      return errorProblem(400, 'invalid-request')
    }
    return inquiryFormDefinition(String(params.slug), false)
  }),

  http.post('*/v1/inquiries/:slug', async ({ request, params }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    return inquirySubmission(request, String(params.slug))
  }),

  http.get('*/v1/visitors/inquiry-categories', ({ request }) => {
    const language = readLanguage(request)
    if (!language) {
      return errorProblem(400, 'invalid-request')
    }
    return inquiryCategoryList(language)
  }),

  http.get(
    '*/v1/visitors/inquiry-categories/:slug/form',
    ({ request, params }) => {
      if (!readLanguage(request)) {
        return errorProblem(400, 'invalid-request')
      }
      return inquiryFormDefinition(String(params.slug), true)
    },
  ),

  http.post('*/v1/visitors/inquiries/:slug', async ({ request, params }) =>
    inquirySubmission(request, String(params.slug)),
  ),

  // ── 같이보기 로비 — cowatch 대상, 무인증. 방은 공용 목 모듈 한 벌을 읽는다. ──
  http.get('*/v1/visitors/rooms', ({ request }) => lobbyRooms(request)),

  // ── 같이보기 방 만들기·입장·단건·참여 목록 — cowatch 대상, 인증 필요. 요청자는 늘 U3다. ──
  http.post(
    '*/v1/rooms',
    ({ request }) => memberRequired(request) ?? createMockRoom(request),
  ),
  http.post('*/v1/rooms/:roomId/join', ({ request, params }) =>
    joinMockRoom(request, String(params.roomId)),
  ),
  http.get('*/v1/rooms/:roomId', ({ request, params }) => {
    const room = mockRoomById(String(params.roomId))
    if (room === undefined) return errorProblem(404, 'room-not-found')
    const requester = mockRequesterOf(request)
    return HttpResponse.json(
      toMockSnapshot(room, {
        isMember: isMockParticipating(room.roomId, requester.userId),
        requester,
      }),
    )
  }),
  // ── 같이보기 웹 채팅 화면(SPEC-FDH-344-chat-web) — 방 재생 상태·최근 메시지·신고. cowatch 대상, 인증 필요.
  // 리터럴 꼬리(`sync`·`messages`)는 세그먼트 수가 달라 `:roomId` 단건과 겹치지 않는다. ──
  http.get('*/v1/rooms/:roomId/sync', ({ request, params }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const room = mockRoomById(String(params.roomId))
    if (room === undefined) return errorProblem(404, 'room-not-found')
    return HttpResponse.json(toMockSyncState(room))
  }),
  http.get('*/v1/rooms/:roomId/messages', ({ request }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    return HttpResponse.json({ messages: [] })
  }),
  http.post('*/v1/rooms/:roomId/messages/:messageId/reports', ({ request }) => {
    if (!isAuthenticated(request)) {
      return errorProblem(401, 'unauthenticated')
    }
    return new HttpResponse(null, { status: 200 })
  }),
  http.get('*/v1/participations', ({ request }) => {
    const requester = mockRequesterOf(request)
    return HttpResponse.json({
      items: getMockCowatchRooms()
        .filter((room) => isMockParticipating(room.roomId, requester.userId))
        .map((room) =>
          toMockSnapshot(room, {
            isMember: true,
            isHost: room.host.userId === requester.userId,
            requester,
          }),
        ),
    })
  }),

  // ── 차단 목록 · 해제 · 차단 — cowatch 대상, 인증 필요(SPEC-FDH-243-block-list). 해제 · 차단이
  // 목의 목록을 실제로 바꾼다. 리터럴 경로 `profiles`는 메서드가 달라 `:userId`와 겹치지 않는다. ──
  http.get('*/v1/blocked-users', ({ request }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const guestRejection = memberRequired(request)
    if (guestRejection) return guestRejection
    return HttpResponse.json({
      userIds: getMockBlockedUsers().map((user) => user.userId),
    })
  }),
  http.get('*/v1/blocked-users/profiles', ({ request }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const guestRejection = memberRequired(request)
    if (guestRejection) return guestRejection
    return HttpResponse.json(
      { items: getMockBlockedUsers() },
      { headers: { 'Cache-Control': 'no-store' } },
    )
  }),
  http.delete('*/v1/blocked-users/:userId', ({ request, params }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const guestRejection = memberRequired(request)
    if (guestRejection) return guestRejection
    unblockMockUser(String(params.userId))
    return new HttpResponse(null, { status: 200 })
  }),
  http.put('*/v1/blocked-users/:userId', ({ request, params }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const guestRejection = memberRequired(request)
    if (guestRejection) return guestRejection
    return blockMockUser(String(params.userId))
      ? new HttpResponse(null, { status: 200 })
      : errorProblem(409, 'chat-block-list-full')
  }),

  // ── 채팅 클린챗 설정(SPEC-FDH-240) — 웹 채팅 화면의 ⋯ 방 메뉴. 저장하면 목 값이 바뀐다. ──
  http.get('*/v1/chat/settings/cleanbot', ({ request }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    return HttpResponse.json({ enabled: getMockCleanbot() })
  }),
  http.put('*/v1/chat/settings/cleanbot', async ({ request }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const body: unknown = await request.json().catch(() => null)
    if (
      typeof body !== 'object' ||
      body === null ||
      !('enabled' in body) ||
      typeof body.enabled !== 'boolean'
    ) {
      return errorProblem(400, 'invalid-request')
    }
    setMockCleanbot(body.enabled)
    return HttpResponse.json({ enabled: body.enabled })
  }),

  // ── 채팅 방 설정(SPEC-FDH-237-join-ui) — 방장의 ⋯ 방 메뉴 「입장 알림」과 방 만들기 「입장 알림」 칸. ──
  http.get('*/v1/rooms/:roomId/chat-settings', ({ request, params }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    return HttpResponse.json({
      joinNotice: getMockJoinNotice(String(params.roomId)),
    })
  }),
  http.put('*/v1/rooms/:roomId/chat-settings', async ({ request, params }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const body: unknown = await request.json().catch(() => null)
    if (
      typeof body !== 'object' ||
      body === null ||
      !('joinNotice' in body) ||
      typeof body.joinNotice !== 'boolean'
    ) {
      return errorProblem(400, 'invalid-request')
    }
    setMockJoinNotice(String(params.roomId), body.joinNotice)
    return HttpResponse.json({ joinNotice: body.joinNotice })
  }),

  // ── 같이보기 작품 목록·상세 — 방 만들기 자동완성과 회차 범위. 인증 없음. ──
  // STUB(FDH-230): FDH-230 작품·회차 조회 API의 임시 구현이다(서버 미구현). · 회수조건: FDH-230 서버 API가
  // 배포되면 `api/cowatch-titles.ts`의 STUB과 함께 응답 모양을 맞추고 이 주석을 지운다(목 핸들러는 개발용으로 남긴다).
  http.get('*/v1/cowatch/titles', ({ request }) => cowatchTitleList(request)),
  http.get('*/v1/cowatch/titles/:cowatchTitleId', ({ params }) => {
    const title = mockCowatchTitles().find(
      (candidate) => candidate.cowatchTitleId === Number(params.cowatchTitleId),
    )
    return title === undefined
      ? errorProblem(404, 'cowatch-title-not-found')
      : HttpResponse.json(title)
  }),

  // ── 같이보기 편성표 — 조회는 인증 없음, 편성하기는 인증 필요(요청자는 늘 U3다). 편성과 규칙은
  // `mocks/cowatch-schedule.ts`. ──
  http.get('*/v1/schedule', () => HttpResponse.json(getMockWeekSchedule())),
  http.post('*/v1/schedule/slots', async ({ request }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const body: unknown = await request.json().catch(() => null)
    const outcome = addMockScheduleSlot(body)
    // 계약 v2부터 성공은 200이다(v1은 201).
    return outcome.kind === 'created'
      ? HttpResponse.json(outcome.slot)
      : errorProblem(outcome.status, outcome.type)
  }),
  // 편성 취소(계약 v2) — 성공은 200 빈 몸통이다.
  http.delete('*/v1/schedule/slots/:slotId', ({ request, params }) => {
    if (!isAuthenticated(request)) return errorProblem(401, 'unauthenticated')
    const outcome = cancelMockScheduleSlot(String(params.slotId))
    return outcome.kind === 'cancelled'
      ? new HttpResponse(null, { status: 200 })
      : errorProblem(outcome.status, outcome.type)
  }),

  // ── 가이드 챗봇 (FDH-12 · ARCH-FDH-12 §5.1) — 상태와 응답 조립은 `mocks/chat.ts`. 회원 · 방문자가 같은
  // 경로다(요청자 판정은 `chatRequester`). 리터럴 경로(`conversation` · `newChat`)는 세그먼트 수가 달라
  // `:conversationId`와 겹치지 않는다. ──
  http.get('*/v1/chat/conversation/:animeId', ({ request, params }) => {
    const owner = chatRequester(request)
    if (owner === null) return errorProblem(400, 'visitor-unidentified')
    const url = new URL(request.url)
    return HttpResponse.json(
      listMockConversations(
        owner,
        Number(params.animeId),
        url.searchParams.get('cursor'),
        Number(url.searchParams.get('limit') ?? 20),
      ),
    )
  }),
  http.post('*/v1/chat/newChat/:animeId/send', async ({ request, params }) =>
    acceptChatQuestion(request, { animeId: Number(params.animeId) }),
  ),
  http.get('*/v1/chat/:conversationId', ({ request, params }) => {
    const owner = chatRequester(request)
    if (owner === null) return errorProblem(400, 'visitor-unidentified')
    const cursor = new URL(request.url).searchParams.get('cursor')
    const page = loadMockConversation(
      owner,
      String(params.conversationId),
      cursor === null ? null : Number(cursor),
      20,
    )
    return page === null
      ? errorProblem(404, 'conversation-not-found')
      : HttpResponse.json(page)
  }),
  http.post('*/v1/chat/:conversationId/send', async ({ request, params }) =>
    acceptChatQuestion(request, {
      conversationId: String(params.conversationId),
    }),
  ),
  http.get(
    '*/v1/chat/:conversationId/turns/:turnId/stream',
    ({ request, params }) => {
      const owner = chatRequester(request)
      if (owner === null) return errorProblem(400, 'visitor-unidentified')
      const lines = replayMockTurn(
        owner,
        String(params.conversationId),
        Number(params.turnId),
        Number(new URL(request.url).searchParams.get('after') ?? 0),
      )
      return lines === null
        ? errorProblem(404, 'turn-not-found')
        : ndjsonResponse(lines)
    },
  ),
]

/**
 * 챗봇 요청자 판정 목(SPEC-FDH-12-visitor) — `Authorization`이 있으면 회원(실린 번호의 대화를 먼저
 * 옮긴다), 없으면 번호 헤더의 방문자, 둘 다 없으면 null(400 `visitor-unidentified`).
 */
function chatRequester(request: Request): MockChatOwner | null {
  const visitorId = readMockVisitorId(request)
  if (isAuthenticated(request)) {
    if (visitorId !== null) adoptMockVisitorConversations(visitorId)
    return 'member'
  }
  return visitorId === null ? null : { visitorId }
}

/** 질문 접수 목 — 소진이면 429(회원은 `resetAt` 동봉), 없는 대화면 404, 아니면 그 턴의 스트림. */
async function acceptChatQuestion(
  request: Request,
  target: { conversationId: string } | { animeId: number },
) {
  const owner = chatRequester(request)
  if (owner === null) return errorProblem(400, 'visitor-unidentified')
  if (owner !== 'member' && !mockVisitorCanAsk(owner.visitorId)) {
    return errorProblem(429, 'visitor-limit-reached')
  }
  if (owner === 'member' && isMockChatExhausted()) {
    return errorProblem(429, 'quota-exhausted', {
      resetAt: mockChatUsage().resetAt,
    })
  }
  const body = (await request.json()) as {
    question: string
    basis: { season: number; episode: number }
  }
  const lines = acceptMockTurn(owner, target, body.question, {
    season: body.basis.season,
    episode: body.basis.episode,
  })
  return lines === null
    ? errorProblem(404, 'conversation-not-found')
    : ndjsonResponse(lines, { paced: true })
}
