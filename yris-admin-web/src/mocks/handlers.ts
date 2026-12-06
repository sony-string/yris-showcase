import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { z } from 'zod'
import { ANIME_PAGE_SIZE } from '@/api/anime'
import type { AnimeWorkspaceRow } from '@/schemas/anime'
import type {
  AnimeJobProgress,
  AnimeRegistration,
  BlockingSignals,
  JobRow,
  PendingCommandList,
  StageState,
} from '@/schemas/anime-overview'
import type { RegisteredAnime } from '@/schemas/registered-anime'
import { activityHandlers } from './activities-handlers'
import { animeHandlers, mockSubtitleSettings } from './anime-handlers'
import { animeMetadataHandlers } from './anime-metadata-handlers'
import { animeSeasonHandlers } from './anime-season-handlers'
import { blockLayoutHandlers } from './block-layout-handlers'
import { CHATBOT_ONLY_ANIME, chatbotHandlers } from './chatbot-handlers'
import { characterHandlers } from './characters-handlers'
import { slackNotifySettingsHandlers } from './slack-notify-settings-handlers'
import { cowatchBotHandlers } from './cowatch-bot-handlers'
import { cowatchScheduleHandlers } from './cowatch-schedule-handlers'
import { cowatchTitleHandlers } from './cowatch-title-handlers'
import { discordSettingsHandlers } from './discord-settings-handlers'
import { enrichmentHandlers } from './enrichment-handlers'
import { eventListHandlers } from './event-list-handlers'
import { countOpenSourceFactCommands, factHandlers } from './fact-handlers'
import { revealHandlers } from './reveal-handlers'
import { glossaryHandlers } from './glossary-handlers'
import { guideRequestHandlers } from './guide-request-handlers'
import { inquiryHandlers } from './inquiry-handlers'
import { mainBannerHandlers } from './main-banner-handlers'
import { memberHandlers } from './member-handlers'
import { nicknameAiAttemptLimitHandlers } from './nickname-ai-attempt-limit-handlers'
import { nicknameAiThresholdHandlers } from './nickname-ai-threshold-handlers'
import { nicknameReviewHandlers } from './nickname-review-handlers'
import { noticeSnackbarHandlers } from './notice-snackbar-handlers'
import { policyHandlers } from './policy-handlers'
import {
  createMockSession,
  getMockSession,
  setMockSession,
} from './session-state'
import { publishHandlers } from './publish-handlers'
import { reviewHandlers } from './review-handlers'
import { songLinkHandlers } from './song-link-handlers'
import { subtitleMappingHandlers } from './subtitle-mapping-handlers'
import { tierListHandlers } from './tier-list-handlers'

/**
 * MSW 요청 핸들러. 브라우저(dev)와 Node(test)에서 함께 쓴다.
 *
 * 어드민 서버 계약(경로·필드·오류 형태)을 그대로 흉내 낸다 — 목이 계약의 예시 데이터라
 * 여기서 형태가 어긋나면 화면이 실서버에서 처음 깨진다.
 *
 * `/auth/*` 3종은 BE(FDH-152) 없이 이 슬라이스를 세우는 계약 대역이다 — 응답 모양의 정본은
 * ARCH-FDH-133 §5, 오류 슬러그는 SPEC-FDH-133-auth-be §3.2다.
 */

interface MockAnime extends Omit<
  AnimeWorkspaceRow,
  'episodeSeasons' | 'lastReview'
> {
  /** 없으면 회차 축이 없는 작품(빈 배열)으로 내린다. */
  episodeSeasons?: AnimeWorkspaceRow['episodeSeasons']
  /** 없으면 검수 이력이 없는 작품(null)으로 내린다. */
  lastReview?: AnimeWorkspaceRow['lastReview']
  /** 대시보드는 그리지 않지만 검색 응답에는 실리는 값(큐레이션 화면과 공유). */
  isOpened: boolean
  /** 서버가 훑는 제목 4축·식별자를 대신하는 목 전용 매칭 재료 — 응답에는 싣지 않는다. */
  searchAxes: string[]
}

/**
 * 실행 이력이 있는 작품이 최근 발주 순으로 먼저 오고, 이력이 없는 작품이 표시명 이름순으로
 * 뒤에 붙는 순서다 — 정렬은 서버가 끝내므로 목도 정렬된 결과만 잘라서 내려준다.
 */
const animeList: MockAnime[] = [
  {
    animeId: 23,
    displayTitle: '스파이 패밀리',
    latestJobStatus: 'running',
    jobCount: 6,
    requestedRange: { start: 1, end: 12 },
    pendingReviewViewCount: 18,
    isWithdrawn: false,
    isOpened: true,
    episodeSeasons: [
      {
        season: 1,
        registeredCount: 25,
        generatedCount: 25,
        publishedCount: 25,
        hiddenCount: 0,
      },
      {
        season: 2,
        registeredCount: 12,
        generatedCount: 6,
        publishedCount: 0,
        hiddenCount: 0,
      },
    ],
    lastReview: { actorName: '김민우', occurredAt: '2026-10-22T12:40:00Z' },
    searchAxes: ['SPY x FAMILY', 'spy family', 'スパイファミリー'],
  },
  {
    animeId: 41,
    displayTitle: '체인소 맨',
    latestJobStatus: 'failed',
    jobCount: 4,
    requestedRange: { start: 1, end: 12 },
    pendingReviewViewCount: 14,
    isWithdrawn: false,
    isOpened: true,
    episodeSeasons: [
      {
        season: 1,
        registeredCount: 12,
        generatedCount: 12,
        publishedCount: 11,
        hiddenCount: 1,
      },
    ],
    lastReview: { actorName: '정소연', occurredAt: '2026-10-23T01:12:00Z' },
    searchAxes: ['Chainsaw Man', 'チェンソーマン'],
  },
  {
    animeId: 12,
    displayTitle: '주술회전',
    latestJobStatus: 'succeeded',
    jobCount: 9,
    requestedRange: { start: 1, end: 24 },
    pendingReviewViewCount: 9,
    isWithdrawn: false,
    isOpened: true,
    episodeSeasons: [
      {
        season: 1,
        registeredCount: 24,
        generatedCount: 24,
        publishedCount: 24,
        hiddenCount: 0,
      },
      {
        season: 2,
        registeredCount: 23,
        generatedCount: 23,
        publishedCount: 20,
        hiddenCount: 2,
      },
      {
        season: 3,
        registeredCount: 12,
        generatedCount: 0,
        publishedCount: 0,
        hiddenCount: 0,
      },
    ],
    lastReview: { actorName: '김민우', occurredAt: '2026-10-21T09:05:00Z' },
    searchAxes: ['Jujutsu Kaisen', '呪術廻戦'],
  },
  {
    animeId: 55,
    displayTitle: '봇치 더 록!',
    latestJobStatus: 'queued',
    jobCount: 2,
    requestedRange: { start: 1, end: 12 },
    pendingReviewViewCount: 7,
    isWithdrawn: false,
    isOpened: false,
    episodeSeasons: [
      {
        season: 1,
        registeredCount: 12,
        generatedCount: 3,
        publishedCount: 0,
        hiddenCount: 0,
      },
    ],
    searchAxes: ['BOCCHI THE ROCK!', 'ぼっち・ざ・ろっく!'],
  },
  {
    animeId: 61,
    displayTitle: '진격의 거인',
    latestJobStatus: 'canceled',
    jobCount: 5,
    requestedRange: { start: 1, end: 25 },
    pendingReviewViewCount: 5,
    isWithdrawn: false,
    isOpened: true,
    episodeSeasons: [
      {
        season: 1,
        registeredCount: 25,
        generatedCount: 25,
        publishedCount: 25,
        hiddenCount: 0,
      },
      {
        season: 2,
        registeredCount: 12,
        generatedCount: 12,
        publishedCount: 12,
        hiddenCount: 0,
      },
      {
        season: 3,
        registeredCount: 22,
        generatedCount: 22,
        publishedCount: 22,
        hiddenCount: 0,
      },
      {
        season: 4,
        registeredCount: 35,
        generatedCount: 35,
        publishedCount: 30,
        hiddenCount: 0,
      },
    ],
    lastReview: { actorName: '정소연', occurredAt: '2026-10-20T14:30:00Z' },
    searchAxes: ['Attack on Titan', '進撃の巨人'],
  },
  {
    animeId: 77,
    displayTitle: '리코리스 리코일',
    latestJobStatus: 'succeeded',
    jobCount: 3,
    requestedRange: { start: 1, end: 13 },
    pendingReviewViewCount: 4,
    isWithdrawn: true,
    isOpened: true,
    episodeSeasons: [
      {
        season: 1,
        registeredCount: 13,
        generatedCount: 13,
        publishedCount: 13,
        hiddenCount: 0,
      },
    ],
    lastReview: { actorName: '김민우', occurredAt: '2026-09-30T07:05:00Z' },
    searchAxes: ['Lycoris Recoil', 'リコリス・リコイル'],
  },
  {
    animeId: 88,
    displayTitle: '카구야 님은 고백받고 싶어',
    latestJobStatus: 'succeeded',
    jobCount: 2,
    requestedRange: { start: 1, end: 12 },
    pendingReviewViewCount: 3,
    isWithdrawn: false,
    isOpened: true,
    searchAxes: ['Kaguya-sama: Love is War', 'かぐや様は告らせたい'],
  },
  {
    animeId: 90,
    displayTitle: '명탐정 코난',
    latestJobStatus: 'succeeded',
    jobCount: 1,
    requestedRange: { start: 1, end: 10 },
    pendingReviewViewCount: 2,
    isWithdrawn: false,
    isOpened: true,
    searchAxes: ['Detective Conan', '名探偵コナン'],
  },
  {
    animeId: 31,
    displayTitle: '강철의 연금술사',
    latestJobStatus: null,
    jobCount: 0,
    requestedRange: null,
    pendingReviewViewCount: 0,
    isWithdrawn: false,
    isOpened: true,
    searchAxes: ['Fullmetal Alchemist', '鋼の錬金術師'],
  },
  {
    animeId: 44,
    displayTitle: '도쿄 리벤저스',
    latestJobStatus: null,
    jobCount: 0,
    requestedRange: null,
    pendingReviewViewCount: 1,
    isWithdrawn: false,
    isOpened: true,
    searchAxes: ['Tokyo Revengers', '東京卍リベンジャーズ'],
  },
  {
    animeId: 66,
    displayTitle: '바이올렛 에버가든',
    latestJobStatus: null,
    jobCount: 0,
    requestedRange: null,
    pendingReviewViewCount: 0,
    isWithdrawn: false,
    isOpened: true,
    searchAxes: ['Violet Evergarden', 'ヴァイオレット・エヴァーガーデン'],
  },
  {
    animeId: 99,
    displayTitle: '하이큐!!',
    latestJobStatus: null,
    jobCount: 0,
    requestedRange: null,
    pendingReviewViewCount: 0,
    isWithdrawn: false,
    isOpened: true,
    searchAxes: ['HAIKYU!!', 'ハイキュー!!'],
  },
]

function toWorkspaceRow(anime: MockAnime): AnimeWorkspaceRow {
  return {
    animeId: anime.animeId,
    displayTitle: anime.displayTitle,
    latestJobStatus: anime.latestJobStatus,
    jobCount: anime.jobCount,
    requestedRange: anime.requestedRange,
    pendingReviewViewCount: anime.pendingReviewViewCount,
    isWithdrawn: anime.isWithdrawn,
    episodeSeasons: anime.episodeSeasons ?? [],
    lastReview: anime.lastReview ?? null,
  }
}

/** RFC 9457 ProblemDetail — 카탈로그 슬러그를 `type`에 그대로 싣는다. 상세가 없는 자리는 직렬화에서 빠진다. */
function problem(status: number, slug: string, title: string, detail?: string) {
  return HttpResponse.json(
    { type: slug, title, status, detail },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

function invalidQuery(detail: string) {
  return problem(400, 'invalid-query', 'Invalid query parameter', detail)
}

function invalidRequest(detail: string) {
  return problem(400, 'invalid-request', 'Invalid request', detail)
}

/**
 * 큐레이션 목 상태 — 저작·반영이 화면에서 이어지도록 조작을 실제로 반영한다.
 * 정렬·순서 재부여·`coverUrl` 조립처럼 서버가 끝내는 일도 여기서 끝낸다.
 */
interface MockCurationItem {
  animeId: number
  recommendationReason: { ko: string | null; en: string | null }
}

interface MockCurationSection {
  sectionId: number
  slug: string
  title: { ko: string; en: string | null }
  subtitle: { ko: string | null; en: string | null }
  publishedOrder: number | null
  updatedAt: string
  items: MockCurationItem[]
}

interface MockReleaseEvent {
  eventId: number
  appliedAt: string
  actorName: string
  composition: { sectionId: number; titleKo: string; displayOrder: number }[]
}

/**
 * 작품 축 재료 — 실서버는 core `anime` 표 조인으로 싣는다. 목은 값만 흉내 낸다.
 * 표지는 봇치 더 록!(55·닫힘)과 하이큐!!(99·공개) 둘만 있다 — 검색으로 추가하는 순간 포스터가
 * 보이는지와 표지 없는 자리표시를 한 화면에서 함께 본다.
 * 장르는 코드값을 그대로 카드에 싣는 계약이라 목도 화면에 나올 문자열을 그대로 담는다.
 */
/** 목 포스터 — 3:4 판에 이름 한 줄. 실주소 대신 인라인 SVG라 로컬에서도 깨진 이미지가 안 뜬다. */
function mockPoster(label: string, fill: string) {
  return `data:image/svg+xml;utf8,${encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" width="120" height="160"><rect width="120" height="160" fill="${fill}"/><text x="60" y="84" font-size="13" text-anchor="middle" fill="#1b1a19">${label}</text></svg>`,
  )}`
}

const MOCK_POSTER_BOCCHI = mockPoster('BOCCHI', '#f4a7b9')
export const MOCK_POSTER_HAIKYU = mockPoster('HAIKYU', '#f6b26b')

const CURATION_MATERIAL: Record<
  number,
  { coverUrl: string | null; genreCode: string | null; totalEpisodes: number }
> = {
  12: { coverUrl: null, genreCode: '액션', totalEpisodes: 24 },
  23: { coverUrl: null, genreCode: '코미디', totalEpisodes: 37 },
  31: { coverUrl: null, genreCode: '판타지', totalEpisodes: 64 },
  41: { coverUrl: null, genreCode: '액션', totalEpisodes: 12 },
  55: { coverUrl: MOCK_POSTER_BOCCHI, genreCode: '음악', totalEpisodes: 12 },
  61: { coverUrl: null, genreCode: '판타지', totalEpisodes: 25 },
  66: { coverUrl: null, genreCode: '드라마', totalEpisodes: 13 },
  77: { coverUrl: null, genreCode: '액션', totalEpisodes: 13 },
  88: { coverUrl: null, genreCode: '로맨스', totalEpisodes: 12 },
  99: { coverUrl: MOCK_POSTER_HAIKYU, genreCode: '스포츠', totalEpisodes: 25 },
}

const INITIAL_CURATION_SECTIONS: MockCurationSection[] = [
  {
    sectionId: 41,
    slug: 'weekly-picks',
    title: { ko: '이번 주 신작 픽', en: 'Weekly Picks' },
    subtitle: {
      ko: '이번 주에 새로 올라온 작품 중에서',
      en: 'Fresh arrivals of the week',
    },
    publishedOrder: 1,
    updatedAt: '2026-08-12T19:58:00+09:00',
    items: [
      {
        animeId: 31,
        recommendationReason: {
          ko: '이번 분기 화제작 — 가이드 완성도 최상',
          en: 'A standout this season with a complete guide',
        },
      },
      {
        animeId: 23,
        recommendationReason: {
          ko: '입문 추천 — 인물관계도가 특히 촘촘함',
          en: 'Great entry point with a tight character map',
        },
      },
      {
        animeId: 77,
        recommendationReason: {
          ko: '분위기가 독특해 취향이 갈리지 않음',
          en: 'A distinctive mood that lands widely',
        },
      },
    ],
  },
  {
    sectionId: 7,
    slug: 'fall-preview',
    title: { ko: '가을 신작 미리보기', en: 'Fall Preview' },
    subtitle: { ko: '다음 분기를 먼저 훑어보기', en: null },
    publishedOrder: 2,
    updatedAt: '2026-08-11T15:20:00+09:00',
    items: [
      {
        animeId: 99,
        recommendationReason: {
          ko: '명장면 전후 맥락을 스포일러 없이 짚어주기 좋음',
          en: null,
        },
      },
      {
        animeId: 61,
        recommendationReason: { ko: '시즌 요약만 읽어도 따라잡힘', en: null },
      },
      {
        animeId: 12,
        recommendationReason: {
          ko: '완결까지 흐름이 한 줄로 이어짐',
          en: null,
        },
      },
    ],
  },
  {
    sectionId: 12,
    slug: 'summer-classics',
    title: { ko: '여름 명작선', en: 'Summer Classics' },
    subtitle: { ko: '해마다 다시 보게 되는 작품', en: null },
    publishedOrder: null,
    updatedAt: '2026-08-10T11:02:00+09:00',
    items: [
      {
        animeId: 66,
        recommendationReason: { ko: '감정선이 회차마다 또렷함', en: null },
      },
      {
        animeId: 88,
        recommendationReason: { ko: '가볍게 시작하기 좋음', en: null },
      },
      {
        animeId: 41,
        recommendationReason: { ko: '전개가 빨라 지루할 틈이 없음', en: null },
      },
      {
        animeId: 55,
        recommendationReason: { ko: '음악이 이야기의 축', en: null },
      },
    ],
  },
  {
    sectionId: 19,
    slug: 'director-special',
    title: { ko: '감독 특집', en: null },
    subtitle: { ko: null, en: null },
    publishedOrder: null,
    updatedAt: '2026-08-08T09:30:00+09:00',
    items: [
      {
        animeId: 66,
        recommendationReason: { ko: '연출의 결이 뚜렷함', en: null },
      },
      {
        animeId: 12,
        recommendationReason: { ko: '같은 주제를 다르게 푼 작품', en: null },
      },
    ],
  },
]

const INITIAL_RELEASE_EVENTS: MockReleaseEvent[] = [
  {
    eventId: 55,
    appliedAt: '2026-08-12T20:15:00+09:00',
    actorName: '김민우',
    composition: [
      { sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 1 },
      { sectionId: 7, titleKo: '가을 신작 미리보기', displayOrder: 2 },
    ],
  },
  {
    eventId: 54,
    appliedAt: '2026-08-10T14:02:00+09:00',
    actorName: '송의현',
    composition: [
      { sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 1 },
      { sectionId: 12, titleKo: '여름 명작선', displayOrder: 2 },
      { sectionId: 19, titleKo: '감독 특집', displayOrder: 3 },
    ],
  },
  {
    eventId: 53,
    appliedAt: '2026-08-08T11:30:00+09:00',
    actorName: '김민우',
    composition: [{ sectionId: 12, titleKo: '여름 명작선', displayOrder: 1 }],
  },
]

const MAX_SECTIONS = 20
const MAX_ITEMS = 20
const SLUG_PATTERN = /^[a-z0-9]+(-[a-z0-9]+)*$/

let curationSections = structuredClone(INITIAL_CURATION_SECTIONS)
let releaseEvents = structuredClone(INITIAL_RELEASE_EVENTS)
let nextSectionId = 100
let nextEventId = 100

/** 조작이 쌓이는 목이라 테스트가 처음 상태로 되돌릴 수 있어야 한다. */
export function resetCurationMocks() {
  curationSections = structuredClone(INITIAL_CURATION_SECTIONS)
  releaseEvents = structuredClone(INITIAL_RELEASE_EVENTS)
  nextSectionId = 100
  nextEventId = 100
}

function toCurationResponse(section: MockCurationSection) {
  return {
    sectionId: section.sectionId,
    slug: section.slug,
    title: section.title,
    subtitle: section.subtitle,
    publishedOrder: section.publishedOrder,
    updatedAt: section.updatedAt,
    items: section.items.map((item, index) => {
      const anime = animeList.find((row) => row.animeId === item.animeId)
      const material = CURATION_MATERIAL[item.animeId]
      return {
        animeId: item.animeId,
        displayTitle: anime?.displayTitle ?? `작품 ${item.animeId}`,
        coverUrl: material?.coverUrl ?? null,
        genreCode: material?.genreCode ?? null,
        totalEpisodes: material?.totalEpisodes ?? null,
        isOpened: anime?.isOpened ?? true,
        displayOrder: index + 1,
        recommendationReason: item.recommendationReason,
      }
    }),
  }
}

/** 게시 중이 순서대로 먼저, 보관이 최근 저장순으로 뒤에 — 정렬은 서버가 끝낸다. */
function sortedCurationSections() {
  const published = curationSections
    .filter((section) => section.publishedOrder !== null)
    .sort((a, b) => (a.publishedOrder ?? 0) - (b.publishedOrder ?? 0))
  const archived = curationSections
    .filter((section) => section.publishedOrder === null)
    .sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
  return [...published, ...archived]
}

interface CurationRequestBody {
  slug?: unknown
  title?: { ko?: unknown; en?: unknown }
  subtitle?: { ko?: unknown; en?: unknown }
  items?: { animeId?: unknown; recommendationReason?: unknown }[]
}

function textOf(value: unknown) {
  return typeof value === 'string' ? value : null
}

/** 화면 검증과 한 벌인 서버 규칙 — 길이 상한·슬러그 형식·중복 작품·개수 상한. */
function validateCurationBody(body: CurationRequestBody) {
  const slug = textOf(body.slug)?.trim() ?? ''
  if (!SLUG_PATTERN.test(slug) || slug.length > 60) {
    return 'slug must be lower-case words joined by hyphens'
  }
  const titleKo = textOf(body.title?.ko)?.trim() ?? ''
  if (titleKo.length < 1 || titleKo.length > 30) return 'title.ko must be 1..30'
  if ((textOf(body.title?.en) ?? '').length > 60) return 'title.en must be ≤60'
  if ((textOf(body.subtitle?.ko) ?? '').length > 60) {
    return 'subtitle.ko must be ≤60'
  }
  if ((textOf(body.subtitle?.en) ?? '').length > 120) {
    return 'subtitle.en must be ≤120'
  }
  const items = body.items ?? []
  if (items.length > MAX_ITEMS) return `items must be ≤${MAX_ITEMS}`
  const animeIds = items.map((item) => Number(item.animeId))
  if (new Set(animeIds).size !== animeIds.length) {
    return 'items must not repeat the same anime'
  }
  return null
}

function toMockItems(body: CurationRequestBody): MockCurationItem[] {
  return (body.items ?? []).map((item) => {
    const reason = item.recommendationReason as
      { ko?: unknown; en?: unknown } | undefined
    return {
      animeId: Number(item.animeId),
      recommendationReason: {
        ko: textOf(reason?.ko),
        en: textOf(reason?.en),
      },
    }
  })
}

const curationHandlers = [
  http.get('*/v1/curations', () =>
    HttpResponse.json({
      sections: sortedCurationSections().map(toCurationResponse),
    }),
  ),

  http.get('*/v1/curation-releases', () =>
    HttpResponse.json({
      // 최근 20건을 시간 역순으로 — 상한도 서버가 끝낸다.
      items: [...releaseEvents]
        .sort((a, b) => b.appliedAt.localeCompare(a.appliedAt))
        .slice(0, 20),
    }),
  ),

  http.post('*/v1/curations', async ({ request }) => {
    const body = (await request.json()) as CurationRequestBody
    const invalid = validateCurationBody(body)
    if (invalid) return invalidRequest(invalid)
    if (curationSections.length >= MAX_SECTIONS) {
      return invalidRequest(`sections must be ≤${MAX_SECTIONS}`)
    }
    const slug = String(body.slug).trim()
    if (curationSections.some((section) => section.slug === slug)) {
      return problem(409, 'slug-conflict', 'Slug already in use', slug)
    }

    const created: MockCurationSection = {
      sectionId: nextSectionId++,
      slug,
      title: {
        ko: String(body.title?.ko).trim(),
        en: textOf(body.title?.en),
      },
      subtitle: {
        ko: textOf(body.subtitle?.ko),
        en: textOf(body.subtitle?.en),
      },
      publishedOrder: null,
      updatedAt: new Date().toISOString(),
      items: toMockItems(body),
    }
    curationSections.push(created)
    return HttpResponse.json(toCurationResponse(created))
  }),

  http.put('*/v1/curations/published-set', async ({ request }) => {
    const body = (await request.json()) as { sectionIds?: unknown }
    const sectionIds = Array.isArray(body.sectionIds)
      ? body.sectionIds.map(Number)
      : null
    if (!sectionIds) return invalidRequest('sectionIds must be an array')
    if (sectionIds.length > MAX_SECTIONS) {
      return invalidRequest(`sectionIds must be ≤${MAX_SECTIONS}`)
    }
    if (new Set(sectionIds).size !== sectionIds.length) {
      return invalidRequest('sectionIds must not repeat')
    }
    const alive = sectionIds.every((sectionId) =>
      curationSections.some((section) => section.sectionId === sectionId),
    )
    if (!alive) return invalidRequest('sectionIds must all exist')

    // 전량 교체 — 부분 적용이 없어야 조립 중 구성이 메인에 새지 않는다.
    for (const section of curationSections) {
      const index = sectionIds.indexOf(section.sectionId)
      section.publishedOrder = index < 0 ? null : index + 1
    }
    releaseEvents.push({
      eventId: nextEventId++,
      appliedAt: new Date().toISOString(),
      actorName: '김민우',
      composition: sectionIds.map((sectionId, index) => ({
        sectionId,
        titleKo:
          curationSections.find((section) => section.sectionId === sectionId)
            ?.title.ko ?? '',
        displayOrder: index + 1,
      })),
    })
    return new HttpResponse(null, { status: 200 })
  }),

  http.put('*/v1/curations/:sectionId', async ({ params, request }) => {
    const sectionId = Number(params.sectionId)
    const target = curationSections.find(
      (section) => section.sectionId === sectionId,
    )
    if (!target)
      return problem(404, 'not-found', 'Section not found', 'section')

    const body = (await request.json()) as CurationRequestBody
    const invalid = validateCurationBody(body)
    if (invalid) return invalidRequest(invalid)

    const slug = String(body.slug).trim()
    if (slug !== target.slug) {
      if (target.publishedOrder !== null) {
        return problem(
          409,
          'section-published',
          'Section is published',
          'slug cannot change while published',
        )
      }
      if (
        curationSections.some(
          (section) =>
            section.slug === slug && section.sectionId !== target.sectionId,
        )
      ) {
        return problem(409, 'slug-conflict', 'Slug already in use', slug)
      }
    }

    target.slug = slug
    target.title = {
      ko: String(body.title?.ko).trim(),
      en: textOf(body.title?.en),
    }
    target.subtitle = {
      ko: textOf(body.subtitle?.ko),
      en: textOf(body.subtitle?.en),
    }
    target.items = toMockItems(body)
    target.updatedAt = new Date().toISOString()
    return new HttpResponse(null, { status: 200 })
  }),

  http.delete('*/v1/curations/:sectionId', ({ params }) => {
    const sectionId = Number(params.sectionId)
    const target = curationSections.find(
      (section) => section.sectionId === sectionId,
    )
    if (!target)
      return problem(404, 'not-found', 'Section not found', 'section')
    if (target.publishedOrder !== null) {
      return problem(
        409,
        'section-published',
        'Section is published',
        'archive before deleting',
      )
    }
    curationSections = curationSections.filter(
      (section) => section.sectionId !== sectionId,
    )
    return new HttpResponse(null, { status: 200 })
  }),
]

/**
 * 작품 개요 탭 목 — 조회 5종·조작 3종.
 *
 * 계약이 고정한 단계 9키를 파이프라인 순서대로 둔다 — 목이 만드는 완료/대기 경계가 실제
 * 실행과 같은 자리에 서야 화면이 거짓 순서를 그리지 않는다.
 */
const STAGE_KEYS = [
  'collect',
  'mapping_validate',
  'subtitle_derive',
  'extract',
  'reconcile',
  'score',
  'enrich',
  'process',
  'materialize',
]

/** 끝나지 않은 목 잡이 서 있는 자리 — 실패 사유 문구가 가리키는 보강 단계와 같은 곳이다. */
const ENRICH_INDEX = STAGE_KEYS.indexOf('enrich')

/** `reachedIndex` 앞은 완료, 그 자리는 `reachedStatus`, 뒤는 대기인 9단계를 만든다. */
function mockStages(
  reachedIndex: number,
  reachedStatus: string,
  unitCount: number,
): Record<string, StageState> {
  return Object.fromEntries(
    STAGE_KEYS.map((key, index) => {
      if (index < reachedIndex) {
        return [
          key,
          {
            status: 'done',
            unitCount,
            isolatedCount: 0,
            succeededCount: unitCount,
          },
        ]
      }
      if (index === reachedIndex) {
        return [
          key,
          {
            status: reachedStatus,
            unitCount,
            isolatedCount: reachedStatus === 'failed' ? 3 : 0,
            succeededCount: reachedStatus === 'done' ? unitCount : 0,
          },
        ]
      }
      return [
        key,
        {
          status: 'pending',
          unitCount: 0,
          isolatedCount: 0,
          succeededCount: 0,
        },
      ]
    }),
  )
}

/** 「사실만 반영」이 도는 단계 — 나머지 여섯은 건너뛴다(완료·유닛 0). */
const FACT_APPLY_STAGE_KEYS = ['score', 'process', 'materialize']

function factApplyStages(
  reachedStatus: string,
  reachedKey = 'score',
): Record<string, StageState> {
  const reachedIndex = FACT_APPLY_STAGE_KEYS.indexOf(reachedKey)
  return Object.fromEntries(
    STAGE_KEYS.map((key) => {
      const index = FACT_APPLY_STAGE_KEYS.indexOf(key)
      if (index === -1 || index < reachedIndex) {
        const unitCount = index === -1 ? 0 : 1
        return [
          key,
          {
            status: 'done',
            unitCount,
            isolatedCount: 0,
            succeededCount: unitCount,
          },
        ]
      }
      if (index === reachedIndex) {
        return [
          key,
          {
            status: reachedStatus,
            unitCount: 1,
            isolatedCount: reachedStatus === 'failed' ? 1 : 0,
            succeededCount: 0,
          },
        ]
      }
      return [
        key,
        {
          status: 'pending',
          unitCount: 0,
          isolatedCount: 0,
          succeededCount: 0,
        },
      ]
    }),
  )
}

interface MockOverview {
  progress: AnimeJobProgress
  registration: AnimeRegistration
  blockingSignals: BlockingSignals
  pendingCommands: PendingCommandList
  jobs: JobRow[]
}

function traceUrl(jobId: string) {
  return `https://langfuse.example.com/project/yris/traces/${jobId}`
}

/**
 * 대시보드 행에서 만든 작품 상태를 개요 응답 다섯 벌로 펼친다. 잡 이력은 이력 건수만큼
 * 만들고 최근 실행 상태를 첫 행에 둔다 — 두 화면이 같은 작품을 다르게 말하지 않게 한다.
 */
function buildOverview(anime: MockAnime): MockOverview {
  const isActive =
    anime.latestJobStatus === 'running' || anime.latestJobStatus === 'queued'
  const progressedThrough = anime.requestedRange?.end ?? null
  const jobs: JobRow[] = Array.from(
    { length: anime.jobCount },
    (_, index): JobRow => {
      const isLatest = index === 0
      const status = isLatest
        ? (anime.latestJobStatus ?? 'succeeded')
        : 'succeeded'
      const jobId = `job-${anime.animeId}-${anime.jobCount - index}`
      const range = anime.requestedRange ?? { start: 1, end: 12 }
      return {
        jobId,
        jobType: index === anime.jobCount - 1 ? 'onboarding' : 'incremental',
        status,
        stageStates: mockStages(
          status === 'succeeded' ? STAGE_KEYS.length - 1 : ENRICH_INDEX,
          status === 'succeeded' ? 'done' : status,
          range.end - range.start + 1,
        ),
        failureReason:
          status === 'failed'
            ? '보강 단계 격리 한도 초과 — 유닛 3건 연속 실패'
            : null,
        requestedRange: range,
        requestedIsEmpty: false,
        effectiveRange: status === 'succeeded' ? range : null,
        effectiveIsEmpty: status === 'succeeded' ? false : null,
        traceUrl: traceUrl(jobId),
        queuedAt: `2026-08-${String(14 - index).padStart(2, '0')}T02:10:00Z`,
        cancelRequestedAt: null,
        cancelRequestedBy: null,
      }
    },
  )

  return {
    progress: {
      displayTitle: anime.displayTitle,
      jobCount: anime.jobCount,
      progressedThrough,
      latestJob: anime.latestJobStatus
        ? {
            jobType: jobs[0].jobType,
            status: anime.latestJobStatus,
            traceUrl: jobs[0].traceUrl,
          }
        : null,
    },
    registration: {
      // 서버는 등록 때 받은 주소를 그대로 내려준다 — 화면이 다시 인코딩하지 않는다.
      wikiEntrypoint: `https://namu.wiki/w/${anime.displayTitle}`,
      sourceToggles: { subs: true, anilistImage: true },
      anilistMediaIds: [{ season: 1, mediaId: 100000 + anime.animeId }],
      tmdbSeriesId: 200000 + anime.animeId,
      blockSelection: ['summary', 'relationship'],
      musicSource: 'youtube',
      withdrawnAt: anime.isWithdrawn ? '2026-08-02T09:15:00Z' : null,
      withdrawnBy: anime.isWithdrawn ? 'admin@yris.live' : null,
    },
    blockingSignals: {
      subtitleMappingUnresolvedCount: 0,
      subtitleAbsenceUnconfirmedCount: 0,
    },
    pendingCommands: { items: [], hasActiveJob: isActive },
    jobs,
  }
}

/**
 * 화면 상태를 두루 보여 주는 시연용 작품. 구간 3상태(정상·미정·공집합)와 차단 신호·미소화
 * 명령이 한 화면에 다 나오도록 손으로 짠다.
 */
function buildShowcaseOverview(anime: MockAnime): MockOverview {
  const base = buildOverview(anime)
  return {
    ...base,
    progress: {
      displayTitle: anime.displayTitle,
      jobCount: 4,
      progressedThrough: 7,
      latestJob: {
        jobType: 'incremental',
        status: 'running',
        traceUrl: traceUrl('job-23-42'),
      },
    },
    registration: {
      ...base.registration,
      anilistMediaIds: [
        { season: 1, mediaId: 153800 },
        { season: 2, mediaId: 167223 },
      ],
      tmdbSeriesId: 209867,
      blockSelection: ['summary', 'relationship'],
      musicSource: 'youtube',
    },
    blockingSignals: {
      subtitleMappingUnresolvedCount: 21,
      subtitleAbsenceUnconfirmedCount: 3,
    },
    pendingCommands: {
      hasActiveJob: true,
      items: [
        {
          commandId: 'cmd-901',
          commandType: 'block_regen',
          targetLabel: '12화 · KO · 인물 관계도',
          createdAt: '2026-08-13T18:20:00Z',
          actorName: 'admin-example',
          sourceFact: null,
          digestFailure: null,
        },
        {
          commandId: 'cmd-902',
          commandType: 'delta_correct',
          targetLabel:
            '5화 · EN · episode-summary · episode-summary-summaryBase-0 · 원천 사실 고치기',
          createdAt: '2026-08-13T11:05:00Z',
          actorName: 'admin-example2',
          sourceFact: {
            blockType: 'episode-summary',
            foldKey: 'episode-summary-summaryBase-0',
            episodeOrdinal: 5,
            factPath: 'summaryBase.0',
            itemDigest: null,
            action: 'correct',
            scope: 'item',
          },
          digestFailure: {
            kind: 'CorrectionItemStale',
            failedAt: '2026-08-13T20:40:00Z',
          },
        },
        {
          commandId: 'cmd-903',
          commandType: 'glossary_correct',
          targetLabel: '항로 표식',
          createdAt: '2026-08-13T09:41:00Z',
          actorName: 'admin-example2',
          sourceFact: null,
          digestFailure: null,
        },
      ],
    },
    jobs: [
      {
        jobId: 'job-23-42',
        jobType: 'incremental',
        status: 'running',
        stageStates: mockStages(ENRICH_INDEX, 'running', 10),
        failureReason: null,
        requestedRange: { start: 8, end: 17 },
        requestedIsEmpty: false,
        effectiveRange: null,
        effectiveIsEmpty: null,
        traceUrl: traceUrl('job-23-42'),
        queuedAt: '2026-08-14T02:10:00Z',
        cancelRequestedAt: null,
        cancelRequestedBy: null,
      },
      {
        // 실행 중인 잡보다 먼저 발주된 「사실만 반영」 실패 — 최신 자리는 실행 중인 잡이 지킨다.
        jobId: 'job-23-fact-apply',
        jobType: 'fact_apply',
        status: 'failed',
        stageStates: factApplyStages('failed'),
        failureReason: '원천 사실 명령 소화 실패 1건',
        requestedRange: null,
        requestedIsEmpty: true,
        effectiveRange: null,
        effectiveIsEmpty: null,
        traceUrl: traceUrl('job-23-fact-apply'),
        queuedAt: '2026-08-13T22:00:00Z',
        cancelRequestedAt: null,
        cancelRequestedBy: null,
      },
      {
        jobId: 'job-23-41',
        jobType: 'incremental',
        status: 'succeeded',
        stageStates: mockStages(8, 'done', 2),
        failureReason: null,
        requestedRange: null,
        requestedIsEmpty: true,
        effectiveRange: null,
        effectiveIsEmpty: true,
        traceUrl: traceUrl('job-23-41'),
        queuedAt: '2026-08-12T20:00:00Z',
        cancelRequestedAt: null,
        cancelRequestedBy: null,
      },
      {
        jobId: 'job-23-40',
        jobType: 'incremental',
        status: 'failed',
        stageStates: mockStages(ENRICH_INDEX, 'failed', 2),
        failureReason: '보강 단계 격리 한도 초과 — 유닛 3건 연속 실패',
        requestedRange: { start: 6, end: 7 },
        requestedIsEmpty: false,
        effectiveRange: null,
        effectiveIsEmpty: null,
        traceUrl: traceUrl('job-23-40'),
        queuedAt: '2026-08-09T18:03:00Z',
        cancelRequestedAt: null,
        cancelRequestedBy: null,
      },
      {
        jobId: 'job-23-1',
        jobType: 'onboarding',
        status: 'succeeded',
        stageStates: mockStages(8, 'done', 5),
        failureReason: null,
        requestedRange: { start: 1, end: 5 },
        requestedIsEmpty: false,
        effectiveRange: { start: 1, end: 5 },
        effectiveIsEmpty: false,
        traceUrl: traceUrl('job-23-1'),
        queuedAt: '2026-08-01T10:22:00Z',
        cancelRequestedAt: null,
        cancelRequestedBy: null,
      },
    ],
  }
}

function buildOverviews() {
  return animeList.map((anime): [number, MockOverview] => [
    anime.animeId,
    anime.animeId === 23 ? buildShowcaseOverview(anime) : buildOverview(anime),
  ])
}

const overviews = new Map<number, MockOverview>(buildOverviews())

/** 「사실만 반영」 접수가 개요 상태(이력 행·활성 잡)를 바꾼다 — 테스트가 초기 상태로 되돌린다. */
export function resetOverviewMocks() {
  overviews.clear()
  for (const [animeId, overview] of buildOverviews()) {
    overviews.set(animeId, overview)
  }
}

function overviewOf(rawAnimeId: string | readonly string[] | undefined) {
  return overviews.get(Number(rawAnimeId))
}

function notFound(detail: string) {
  return problem(404, 'not-found', 'Not found', detail)
}

/**
 * 등록 축 재료 — 같은 작품에 잡 진행 총합과 등록 결손만 얹는다. 여기 없는 작품은 성공한
 * 실행이 없고 결손도 없는 등록으로 본다.
 */
const registrations: Record<
  number,
  { progressedThrough: number | null; incompleteReasons: string[] }
> = {
  23: { progressedThrough: 7, incompleteReasons: [] },
  41: { progressedThrough: 5, incompleteReasons: [] },
  12: { progressedThrough: 24, incompleteReasons: [] },
  61: { progressedThrough: 25, incompleteReasons: [] },
  77: { progressedThrough: 13, incompleteReasons: [] },
  88: { progressedThrough: 12, incompleteReasons: [] },
  90: { progressedThrough: 10, incompleteReasons: [] },
  31: {
    progressedThrough: null,
    incompleteReasons: ['wiki_entrypoint_missing'],
  },
  44: {
    progressedThrough: null,
    incompleteReasons: ['block_selection_empty'],
  },
}

function toRegisteredAnime(anime: MockAnime): RegisteredAnime {
  const registration = registrations[anime.animeId] ?? {
    progressedThrough: null,
    incompleteReasons: [],
  }

  return {
    animeId: anime.animeId,
    displayTitle: anime.displayTitle,
    isWithdrawn: anime.isWithdrawn,
    incompleteReasons: registration.incompleteReasons,
    // 대기·실행 중인 잡이 곧 활성 잡이다 — 종단 상태만 남은 작품은 잠기지 않는다.
    hasActiveJob:
      anime.latestJobStatus === 'queued' || anime.latestJobStatus === 'running',
    progressedThrough: registration.progressedThrough,
    requestedRange: anime.requestedRange,
  }
}

/** 실행 가능 판정은 정적 부적격만 본다 — 활성 잡은 무리를 가르지 않고 행 값으로만 전달된다. */
function isLaunchable(anime: RegisteredAnime) {
  return !anime.isWithdrawn && anime.incompleteReasons.length === 0
}

/** 정렬은 서버가 끝낸다 — 실행 가능 우선 → 표시명 이름순 → 식별자. */
function sortedRegisteredAnimeList(): RegisteredAnime[] {
  return animeList
    .map(toRegisteredAnime)
    .sort(
      (a, b) =>
        Number(isLaunchable(b)) - Number(isLaunchable(a)) ||
        a.displayTitle.localeCompare(b.displayTitle, 'ko') ||
        a.animeId - b.animeId,
    )
}

/**
 * 목 전용 본문 스키마. 구간을 정수로 좁히지 않는 이유는 서버 거절 사유가 갈리기 때문이다 —
 * 비정수·역순·상한 초과는 본문 형식이 아니라 회차 범위 사유로 거절된다.
 */
const launchRequestBodySchema = z.object({
  jobType: z.enum(['incremental', 'fact_apply']).optional(),
  episodeRange: z.object({ start: z.number(), end: z.number() }).optional(),
  commandScope: z.array(z.uuid()).optional(),
})

/** dev 서버에서 손으로 확인할 목 계정. 실제 계정 행은 운영자가 DB에 넣는다(ARCH §4). */
const MOCK_ACCOUNTS: Record<string, string> = {
  'admin-example': 'yris-admin',
  'admin-example2': 'yris-admin',
}

/** 세션 수명 1일 — 서버의 `issuedAt + 1일`과 같은 값이다(ARCH §4 불변식). */
/**
 * 목 세션은 **자기 파일에 산다**(`mocks/session-state.ts`) — 로그인 → 조회 → 로그아웃이 한
 * 흐름으로 이어져야 하고(각 핸들러가 고정 응답만 내면 dev 에서 시나리오를 손으로 확인할 수
 * 없다), 도메인 핸들러도 그 계정을 읽기 때문이다. 여기 두면 목 묶음과 도메인 핸들러가 서로를
 * import 하는 고리가 생긴다.
 */
export {
  createMockSession,
  currentMockAccountId,
  setMockSession,
} from './session-state'

function problemResponse(status: number, type: string, detail: string) {
  // `detail`은 진단용 영문이다 — FE는 이것을 그리지 않는다(SPEC-FDH-133-auth-be §3.2).
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

export const handlers: RequestHandler[] = [
  http.post('*/auth/login', async ({ request }) => {
    const body = (await request.json()) as {
      id?: unknown
      password?: unknown
    }
    const id = typeof body.id === 'string' ? body.id.trim() : ''
    const password = typeof body.password === 'string' ? body.password : ''

    if (id === '' || password === '') {
      return problemResponse(
        400,
        'invalid-request',
        'id and password are required',
      )
    }

    // ID 부재와 비밀번호 불일치를 구분하지 않는다(ARCH §6 D-6 · NFR-1).
    if (MOCK_ACCOUNTS[id] !== password) {
      return problemResponse(
        401,
        'invalid-credentials',
        'invalid id or password',
      )
    }

    const session = createMockSession(id)
    setMockSession(session)
    return HttpResponse.json(session)
  }),

  http.get('*/auth/session', () => {
    const session = getMockSession()
    if (!session) {
      return problemResponse(401, 'unauthenticated', 'no valid session')
    }
    return HttpResponse.json(session)
  }),

  // 세션이 없어도 200이다 — 멱등이라 재시도가 안전하다(ARCH §5).
  http.post('*/auth/logout', () => {
    setMockSession(null)
    return new HttpResponse(null, { status: 200 })
  }),

  // 작품 등록·설정(FDH-135)은 표면이 넓어 파일을 따로 둔다 — 인증 대역과 섞으면 이 목록에서
  // «어느 스토리의 계약인가»가 안 보인다.
  // 등록 조회는 개요 데이터가 먼저 섬긴다 — 작품별 응답이 있어야 개요 카드·편집 프리필이
  // 같은 GET에서 같은 값을 본다. 개요 데이터에 없는 작품은 응답하지 않고 다음(편집 목 폴백)으로
  // 흘린다 — 등록 직후처럼 개요 목이 모르는 작품도 편집 화면이 서야 한다.
  http.get('*/v1/anime/:animeId/registration', ({ params }) => {
    const overview = overviewOf(params.animeId)
    if (!overview) return undefined
    // 자막 보충·회차 지정은 편집 목과 한 곳에서 꺼낸다 — 회차 원천 조회와 같은 값을 말해야 한다.
    return HttpResponse.json({
      ...overview.registration,
      ...mockSubtitleSettings(Number(params.animeId)),
    })
  }),

  ...animeHandlers,
  ...animeMetadataHandlers,
  // 시즌 표시 번호(FDH-371) — 시즌 조회·시작 번호 저장 2개 경로.
  ...animeSeasonHandlers,
  // ⚠ 작품 게시 목이 **회차 목록 핸들러를 갖고 있지 않다** — 그 경로는 노출 설정 목이 쥐고
  // `publishStatus`만 가산한다(SPEC-FDH-146-publish-web §6.4). 여기 순서를 바꿔도 그 사실은
  // 그대로이고, 같은 경로를 새로 얹으면 그때 둘 중 하나가 조용히 죽는다.
  ...publishHandlers,
  ...blockLayoutHandlers,
  ...glossaryHandlers,
  ...songLinkHandlers,
  ...subtitleMappingHandlers,
  ...activityHandlers,
  ...enrichmentHandlers,

  // 원천 사실 목록 — 조회 5종·쓰기 2종·대기 명령 취소. ⚠ 검수 작업대 목보다 **앞**이어야 한다:
  // 그 목의 명령 취소는 모르는 번호에 409를 주므로, 뒤에 서면 사실 목록 명령 취소가 막힌다.
  ...factHandlers,

  // 공개 회차 — 목록·상세·미리보기·저장·되돌리기·변경 기록.
  ...revealHandlers,

  // 등장인물 정체 검수(FDH-355) — 목록·결정 적재·결정 취소 3개 경로.
  ...characterHandlers,

  // 블록 검수 작업대 — 조회 5종·조작 5종은 자기 파일에 모아 둔다.
  ...reviewHandlers,

  // 문의 처리 — 목록·상세·전환·카테고리 넷.
  ...inquiryHandlers,

  // 가이드 요청 집계 — 조회 하나.
  ...guideRequestHandlers,

  // 약관·처리방침 버전 관리(FDH-289) — 목록·버전 조회와 쓰기 넷, 6개 경로.
  ...policyHandlers,

  // 어드민 회원 관리(FDH-294) — 목록·검색, 상세, 닉네임 변경 3개 경로.
  ...memberHandlers,

  // 닉네임 검토 — 목록·「문제없음 확인」 2개 경로. 닉네임은 회원 목의 지금 값을 읽는다.
  ...nicknameReviewHandlers,

  // 닉네임 판정 설정 — 기준값 조회·변경 1개 경로.
  ...nicknameAiThresholdHandlers,

  // 닉네임 판정 설정 — 거절 시도 한도 조회·변경 1개 경로. 기준값과 따로 저장한다.
  ...nicknameAiAttemptLimitHandlers,

  // 같이보기 작품·회차 수집 — 22개 경로. 리터럴 경로가 작품 번호 경로보다 앞에 오게 그 파일이 정렬한다.
  ...cowatchTitleHandlers,

  // Slack 알림 스위치(FDH-300) — 채팅 알림·회원가입 알림 조회·변경.
  ...slackNotifySettingsHandlers,

  // 디스코드 초대 링크(FDH-404) — 조회·변경 1개 경로. 이벤트 스위치는 위 Slack 스위치 목에 있다.
  ...discordSettingsHandlers,

  // 같이보기 시계 봇 관리(FDH-307) — 목록·상세·기록 조회와 쓰기 여섯, 9개 경로.
  ...cowatchBotHandlers,

  // 챗봇 기록 조회(FDH-356) — 턴·대화 목록과 상세, 4개 경로.
  ...chatbotHandlers,

  // 온라인 애니 티어표 어드민(FDH-392) — 작품 풀 7·댓글 2·신고 2, 11개 경로.
  ...tierListHandlers,

  // 메인 공지 배너(FDH-391) — 배너·사진·칸·스위치 10개 경로와 순서 설정 미리보기의 cowatch 로비(1위 방).
  ...mainBannerHandlers,

  // 이벤트 목록(#179) — 사진 배너를 골라 둔 카드 순서·NEW 조회·통째 바꾸기 1개 경로(GET·PUT). 배너는 위 목의 것이다.
  ...eventListHandlers,

  // 설문 공지 스낵바(#237) — 설정 조회·문구 저장·켜기/끄기, 2개 경로(GET·PUT · PUT enabled).
  ...noticeSnackbarHandlers,

  http.get('*/v1/dashboard/summary', () => {
    const runningAnimeCount = animeList.filter(
      (anime) =>
        anime.latestJobStatus === 'running' ||
        anime.latestJobStatus === 'queued',
    ).length

    return HttpResponse.json({
      animeCount: animeList.length,
      runningAnimeCount,
      failedAnimeCount: animeList.filter(
        (anime) => anime.latestJobStatus === 'failed',
      ).length,
      // 타일 값과 행 값의 합이 어긋나지 않도록 같은 모수에서 더한다.
      pendingReviewViewCount: animeList.reduce(
        (sum, anime) => sum + anime.pendingReviewViewCount,
        0,
      ),
    })
  }),

  http.get('*/v1/anime/search', ({ request }) => {
    const query = (new URL(request.url).searchParams.get('query') ?? '').trim()
    if (query.length < 1 || query.length > 100) {
      return invalidQuery('query must be 1..100 characters after trimming')
    }

    const needle = query.toLowerCase()
    // 챗봇 기록에만 나오는 작품도 훑는다 — 챗봇 기록 화면의 작품 필터가 같은 검색을 쓴다(ARCH-FDH-356 D-4).
    const matched = [...animeList, ...CHATBOT_ONLY_ANIME].filter(
      (anime) =>
        String(anime.animeId) === query ||
        [anime.displayTitle, ...anime.searchAxes].some((axis) =>
          axis.toLowerCase().includes(needle),
        ),
    )

    return HttpResponse.json({
      items: matched
        .sort(
          (a, b) =>
            a.displayTitle.localeCompare(b.displayTitle) ||
            a.animeId - b.animeId,
        )
        .slice(0, 10)
        .map((anime) => ({
          animeId: anime.animeId,
          displayTitle: anime.displayTitle,
          isOpened: anime.isOpened,
          coverUrl: CURATION_MATERIAL[anime.animeId]?.coverUrl ?? null,
        })),
    })
  }),

  http.get('*/v1/anime/registered', () =>
    HttpResponse.json({ items: sortedRegisteredAnimeList() }),
  ),

  /**
   * 작품 워크스페이스 헤더 조회 (ARCH-FDH-134 §5 · SPEC-FDH-134-workspace-nav §3).
   *
   * ⚠ **자리가 계약이다** — 위 `search`·`registered` 두 리터럴 **뒤**에 서야 한다. 경로 변수가
   * 먼저 서면 MSW가 첫 일치를 쓰므로 그 둘을 통째로 삼킨다. 같은 이유로 등록·설정 목
   * (`anime-handlers.ts`)에 넣지 않는다 — 그 스프레드가 두 리터럴보다 앞이다.
   *
   * 제목은 시안(960:1862)의 `별빛 수집가`이고 5필드를 모두 채운다 — 목이 곧 계약 예시라
   * 여기서 필드가 비면 실서버에 붙이는 시점에 처음 깨진다. 404·5xx·`titleKo: null`은
   * 테스트가 `server.use()`로 덮어쓴다.
   */
  http.get('*/v1/anime/:animeId', ({ params }) => {
    const animeId = Number(params.animeId)
    if (!Number.isSafeInteger(animeId) || animeId < 1) {
      return problem(400, 'invalid-request', 'Invalid anime id')
    }

    return HttpResponse.json({
      animeId,
      titleKo: '별빛 수집가',
      titleNative: '星の蒐集家',
      titleRomaji: 'Hoshi no Shuushuuka',
      titleEnglish: 'The Stargazers',
    })
  }),

  // 발주는 검증을 형식 → 부재 → 적격 → 활성 잡 → 시작 상한 순으로 보고 첫 위반에서 끊는다.
  http.post('*/v1/anime/:animeId/jobs', async ({ params, request }) => {
    const animeId = Number(params.animeId)
    const body = launchRequestBodySchema.safeParse(
      await request.json().catch(() => null),
    )
    if (!Number.isInteger(animeId) || animeId < 1 || !body.success) {
      return problem(400, 'invalid-request', 'Invalid request body')
    }

    const anime = sortedRegisteredAnimeList().find(
      (row) => row.animeId === animeId,
    )
    if (!anime) {
      return problem(404, 'not-found', 'Anime not found')
    }
    if (!isLaunchable(anime)) {
      return problem(409, 'anime-ineligible', 'Anime is not launchable')
    }
    const overview = overviews.get(animeId)
    if (anime.hasActiveJob || overview?.pendingCommands.hasActiveJob) {
      return problem(409, 'active-job-exists', 'Active job exists')
    }

    // 「사실만 반영」은 범위·명령 범위를 받지 않고, 소화할 원천 사실 명령이 있어야 한다.
    if (body.data.jobType === 'fact_apply') {
      const hasScope =
        body.data.episodeRange != null ||
        (body.data.commandScope ?? []).length > 0
      if (hasScope) {
        return problem(400, 'invalid-request', 'fact_apply takes no range')
      }
      if (
        anime.progressedThrough == null ||
        countOpenSourceFactCommands(animeId) === 0
      ) {
        return problem(
          409,
          'no-pending-fact-commands',
          'No pending source fact commands',
        )
      }
      if (overview) {
        overview.jobs.unshift({
          jobId: `job-${animeId}-fact-apply-${overview.jobs.length + 1}`,
          jobType: 'fact_apply',
          status: 'queued',
          stageStates: factApplyStages('pending'),
          failureReason: null,
          requestedRange: null,
          requestedIsEmpty: true,
          effectiveRange: null,
          effectiveIsEmpty: null,
          traceUrl: null,
          queuedAt: new Date().toISOString(),
          cancelRequestedAt: null,
          cancelRequestedBy: null,
        })
        overview.pendingCommands.hasActiveJob = true
      }
      return new HttpResponse(null, { status: 200 })
    }

    // 증분 명시는 다시 접을 회차가 있어야 한다 — 서버는 구간을 1~진행 총합으로 고정한다.
    if (
      body.data.jobType === 'incremental' &&
      anime.progressedThrough == null
    ) {
      return problem(400, 'invalid-episode-range', 'No succeeded job to refold')
    }

    const range = body.data.episodeRange
    const startCap = (anime.progressedThrough ?? 0) + 1
    const isRangeRejected =
      range != null &&
      (!Number.isInteger(range.start) ||
        !Number.isInteger(range.end) ||
        range.start < 1 ||
        range.start > range.end ||
        range.start > startCap)
    if (isRangeRejected) {
      return problem(400, 'invalid-episode-range', 'Invalid episode range')
    }

    // 접수 성공은 빈 바디 200이다 — 잡 식별자는 아직 없다.
    return new HttpResponse(null, { status: 200 })
  }),

  http.get('*/v1/anime', ({ request }) => {
    const params = new URL(request.url).searchParams
    const rawPage = params.get('page') ?? '1'
    const rawSize = params.get('size') ?? String(ANIME_PAGE_SIZE)
    const page = Number(rawPage)

    if (!Number.isInteger(page) || page < 1) {
      return invalidQuery('page must be a positive integer')
    }
    if (Number(rawSize) !== ANIME_PAGE_SIZE) {
      return invalidQuery(`size must be ${ANIME_PAGE_SIZE}`)
    }

    const offset = (page - 1) * ANIME_PAGE_SIZE
    return HttpResponse.json({
      // 범위 밖 페이지는 오류가 아니라 빈 목록이다.
      items: animeList
        .slice(offset, offset + ANIME_PAGE_SIZE)
        .map(toWorkspaceRow),
      page,
      size: ANIME_PAGE_SIZE,
      totalCount: animeList.length,
    })
  }),

  http.get('*/v1/anime/:animeId/progress', ({ params }) => {
    const overview = overviewOf(params.animeId)
    if (!overview) return notFound('no such anime')
    return HttpResponse.json(overview.progress)
  }),

  http.get('*/v1/anime/:animeId/blocking-signals', ({ params }) => {
    const overview = overviewOf(params.animeId)
    if (!overview) return notFound('no such anime')
    return HttpResponse.json(overview.blockingSignals)
  }),

  http.get('*/v1/anime/:animeId/pending-commands', ({ params }) => {
    const overview = overviewOf(params.animeId)
    if (!overview) return notFound('no such anime')
    return HttpResponse.json(overview.pendingCommands)
  }),

  http.get('*/v1/anime/:animeId/jobs', ({ params }) => {
    const overview = overviewOf(params.animeId)
    if (!overview) return notFound('no such anime')
    // 계약이 시간 역순을 약속하므로 목도 정렬된 결과만 내려준다.
    return HttpResponse.json({ items: overview.jobs })
  }),

  http.post('*/v1/jobs/:jobId/cancel', ({ params }) => {
    const job = [...overviews.values()]
      .flatMap((overview) => overview.jobs)
      .find((candidate) => candidate.jobId === params.jobId)
    if (!job) return notFound('no such job')
    if (job.status !== 'queued' && job.status !== 'running') {
      return problem(
        409,
        'job-terminal',
        'Job already terminal',
        'the job has already finished',
      )
    }
    // 멱등 — 재요청에도 최초 스탬프를 그대로 돌려준다.
    job.cancelRequestedAt ??= new Date().toISOString()
    job.cancelRequestedBy ??= 'admin@yris.live'
    return HttpResponse.json({
      cancelRequestedAt: job.cancelRequestedAt,
      cancelRequestedBy: job.cancelRequestedBy,
    })
  }),

  http.post('*/v1/commands/:commandId/cancel', async ({ params, request }) => {
    const body: unknown = await request.json().catch(() => null)
    const reason =
      typeof body === 'object' && body !== null && 'reason' in body
        ? String(body.reason)
        : ''
    if (reason.trim().length === 0) {
      return problem(
        400,
        'invalid-request',
        'Invalid request body',
        'reason is required',
      )
    }

    const owner = [...overviews.values()].find((overview) =>
      overview.pendingCommands.items.some(
        (command) => command.commandId === params.commandId,
      ),
    )
    if (!owner) {
      // 목록에 없는 명령은 이미 소화됐거나 취소된 것이다.
      return problem(
        409,
        'command-consumed',
        'Command already consumed',
        'the command was consumed by a job',
      )
    }

    owner.pendingCommands.items = owner.pendingCommands.items.filter(
      (command) => command.commandId !== params.commandId,
    )
    return new HttpResponse(null, { status: 200 })
  }),

  ...curationHandlers,

  // 같이보기 편성표 — 이번 주 조회·운영 편성 넣기·지우기, 3개 경로.
  ...cowatchScheduleHandlers,
]
