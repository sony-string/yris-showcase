import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type {
  BlockType,
  ListBadge,
  PendingItem,
  PublishLang,
  PublishRow,
  VisibilityStatus,
} from '@/schemas/publish'

/**
 * 작품 게시 목 (계약 정본은 ARCH-FDH-146 §5.1 · 산식은 SPEC-FDH-146-publish-be §3.2).
 *
 * **목이 곧 계약 예시이자 dev 화면의 데이터다**(SPEC §6.4 6항) — 어드민 API가 서기 전까지 이
 * 화면을 세우는 대역이라, 여기서 형태가 어긋나면 화면이 실서버에서 처음 깨진다. 그래서 목도
 * 서버 규율을 지킨다: 값이 없는 필드는 생략이 아니라 `null`이고, 지표 3종은 양 언어 합산이며,
 * 부분 실패도 200이다.
 *
 * ⚠ **회차 목록(`GET …/episodes`)은 여기 없다** — 그 경로 핸들러가 `block-layout-handlers.ts`에
 * 이미 있고, 같은 경로를 새로 만들면 배열 순서상 앞선 것만 살아 **둘 중 하나가 CI 초록인 채로
 * 조용히 죽는다**(실측 6 · §6.4 3항). 그래서 그쪽이 이 파일의 `publishMockRoster`를 읽어
 * `publishStatus`를 더한다.
 */

interface MockRow {
  blockType: BlockType
  status: 'approved' | 'published'
  signalCount: number
  currentPublished: { version: number; publishedAt: string } | null
}

interface MockBoundary {
  /** 양 언어 합산이다 — 표·업로드 목록(선택 언어)과 모수가 다르다(형제 SPEC §2 8항). */
  metrics: { generatedViews: number; published: number; pending: number }
  /** 격리도 양 언어다 — 선택 언어로 좁히면 반대 언어만 격리된 뷰의 제외가 화면에서 사라진다. */
  excludedIsolated: { count: number; reasons: string[] }
  rows: Record<PublishLang, MockRow[]>
  pending: Record<PublishLang, { blockType: BlockType; version: number }[]>
}

interface MockPublishAnime {
  animeId: number
  metaPublishedAt: string | null
  episodeCount: number
  /** 통산 번호 기준. 이 화면의 회차 축은 통산 하나다(`glossary.md`). */
  closedEpisodes: number[]
  animeStatus: VisibilityStatus
  /** 작품 **전체** `published` 뷰 수 — 경계 값이 아니다(ARCH §4.1). */
  publishedViewCount: number
  boundaries: Record<number, MockBoundary>
  /** 비어 있는 작품 제목 언어 — 있으면 작품 공개(`opened`)가 409 `anime-title-missing`이다. */
  missingTitleLanguages?: ('ko' | 'en')[]
  /** 목록 강조. `null`이 꺼진 상태다 — 공개 상태와 따로 움직인다. */
  listBadge: ListBadge | null
}

function row(
  blockType: BlockType,
  status: 'approved' | 'published',
  signalCount: number,
  publishedVersion: number | null,
): MockRow {
  return {
    blockType,
    status,
    signalCount,
    currentPublished:
      publishedVersion === null
        ? null
        : { version: publishedVersion, publishedAt: '2026-07-24T09:41:00Z' },
  }
}

/** ⓐ 21의 12화 경계 — 시안 146.1A가 그린 상태 그대로다(approved 3 + published 5). */
function showcaseRows(lang: PublishLang): MockRow[] {
  return [
    // 같은 경계라도 언어가 다르면 게시본이 다르다 — 영어 요약이 한 판 뒤처져 있다.
    row('episode-summary', 'approved', 2, lang === 'ko' ? 2 : 1),
    row('character-graph', 'approved', 2, 2),
    row('season-summary', 'published', 0, 2),
    row('timeline', 'published', 0, 2),
    row('clue-board', 'approved', 1, 3),
    row('world-memo', 'published', 0, 2),
    row('battle-record', 'published', 0, 2),
    row('ability-table', 'published', 0, 2),
  ]
}

function showcasePending() {
  return [
    { blockType: 'episode-summary' as BlockType, version: 3 },
    { blockType: 'character-graph' as BlockType, version: 3 },
    { blockType: 'clue-board' as BlockType, version: 4 },
  ]
}

/**
 * 목 작품 5벌 (SPEC §4 7항).
 *
 * 매번 새로 지어 돌려준다 — 상수 하나를 공유하면 게시 실행이 그 상수를 갈아 다음 테스트로
 * 샌다. 같은 이유로 두 언어의 배열도 각각 만든다(참조를 공유하면 한쪽 갱신이 반대쪽에 번진다).
 */
function initialAnimeList(): MockPublishAnime[] {
  return [
    {
      // ⓐ — 시연용. 지표의 대기 6과 목록의 ko 3건이 갈리는 것이 요점이다(케이스 15).
      animeId: 21,
      metaPublishedAt: '2026-08-08T05:20:00Z',
      episodeCount: 12,
      closedEpisodes: [7, 9],
      animeStatus: 'opened',
      publishedViewCount: 43,
      listBadge: null,
      boundaries: {
        12: {
          metrics: { generatedViews: 20, published: 10, pending: 6 },
          excludedIsolated: { count: 1, reasons: ['oversize_400kb'] },
          rows: { ko: showcaseRows('ko'), en: showcaseRows('en') },
          pending: { ko: showcasePending(), en: showcasePending() },
        },
      },
    },
    {
      // ⓑ — 미적재. 회차 행이 없으니 경계도 표도 지표도 전부 빈다(§6.7 ①).
      animeId: 34,
      metaPublishedAt: null,
      episodeCount: 0,
      closedEpisodes: [],
      animeStatus: 'opened',
      publishedViewCount: 0,
      listBadge: null,
      boundaries: {},
    },
    {
      // ⓒ — 전부 게시됨. 대기가 0이라 실행 수단이 잠긴다(FR-9 · §6.7 ④).
      animeId: 35,
      metaPublishedAt: '2026-08-06T01:00:00Z',
      episodeCount: 12,
      closedEpisodes: [],
      animeStatus: 'opened',
      publishedViewCount: 10,
      // 강조가 켜진 채 시작하는 작품 — 「없음」으로 끄는 경로를 dev에서 손으로 확인한다.
      listBadge: 'update',
      boundaries: {
        12: {
          metrics: { generatedViews: 10, published: 10, pending: 0 },
          excludedIsolated: { count: 0, reasons: [] },
          rows: {
            ko: allPublishedRows(),
            en: allPublishedRows(),
          },
          pending: { ko: [], en: [] },
        },
      },
    },
    {
      // ⓓ — 200화. 목적이 회차 목록 페이지네이션이라 표는 최소로 둔다.
      animeId: 36,
      metaPublishedAt: '2026-08-01T04:00:00Z',
      episodeCount: 200,
      closedEpisodes: [3],
      animeStatus: 'closed',
      publishedViewCount: 2,
      listBadge: null,
      boundaries: {
        200: {
          metrics: { generatedViews: 4, published: 2, pending: 2 },
          excludedIsolated: { count: 0, reasons: [] },
          rows: { ko: longRunRows(), en: longRunRows() },
          pending: {
            ko: [{ blockType: 'episode-summary', version: 1 }],
            en: [{ blockType: 'episode-summary', version: 1 }],
          },
        },
      },
    },
    {
      // ⓕ — 가이드 준비 중 작품. 메타는 올렸고 영어 제목이 비어 공개가 거절된다(케이스 67).
      animeId: 37,
      metaPublishedAt: '2026-10-15T00:00:00Z',
      episodeCount: 0,
      closedEpisodes: [],
      animeStatus: 'closed',
      publishedViewCount: 0,
      boundaries: {},
      missingTitleLanguages: ['en'],
      listBadge: null,
    },
  ]
}

function allPublishedRows(): MockRow[] {
  return [
    row('episode-summary', 'published', 0, 3),
    row('character-graph', 'published', 0, 2),
    row('season-summary', 'published', 0, 2),
    row('timeline', 'published', 0, 1),
    row('clue-board', 'published', 0, 4),
  ]
}

function longRunRows(): MockRow[] {
  return [
    row('episode-summary', 'approved', 0, null),
    row('timeline', 'published', 0, 1),
  ]
}

/** ⓔ — 이 식별자는 어느 경로에서도 404 `anime-not-found`다(케이스 61). */
const MISSING_ANIME_ID = 999

/** 회차 명부를 이 파일이 쥐는 작품. 그 밖은 노출 설정 목의 기본 명부(1,000화)를 그대로 쓴다. */
const ROSTER_OWNED_IDS = [21, 34, 35, 36, 37]

/**
 * dev에서 대시보드의 다른 작품으로 들어와도 화면이 서야 한다 — 목이 모르는 작품은 «적재됐고
 * 승인 대기가 없는» 기본형으로 만든다. 회차 수는 노출 설정 목의 기본 명부와 같은 값이라
 * 두 화면이 같은 작품을 다르게 말하지 않는다.
 */
function fallbackAnime(animeId: number): MockPublishAnime {
  return {
    animeId,
    metaPublishedAt: '2026-08-01T00:00:00Z',
    episodeCount: 1000,
    closedEpisodes: [],
    animeStatus: 'opened',
    publishedViewCount: 0,
    boundaries: {},
    listBadge: null,
  }
}

let animeList = initialAnimeList()

/** 조작이 쌓이는 목이라 테스트가 처음 상태로 되돌릴 수 있어야 한다. */
export function resetPublishMocks() {
  animeList = initialAnimeList()
}

function findAnime(
  rawAnimeId: string | readonly string[] | undefined,
): MockPublishAnime | null {
  const animeId = Number(rawAnimeId)
  if (!Number.isSafeInteger(animeId) || animeId < 1) return null
  if (animeId === MISSING_ANIME_ID) return null

  const found = animeList.find((anime) => anime.animeId === animeId)
  if (found) return found

  const created = fallbackAnime(animeId)
  animeList.push(created)
  return created
}

/**
 * 회차 목록 핸들러(`block-layout-handlers.ts`)가 읽는 명부.
 *
 * 게시 목이 **명부까지 쥔** 작품이면 회차 수와 가려진 회차를, 그 밖이면 `null`을 준다 —
 * 그쪽은 `null`일 때 자기 기본 명부를 그대로 쓴다. 여기서 전 작품에 답하면 노출 설정 화면의
 * 회차 수가 이 파일 때문에 바뀐다.
 */
export function publishMockRoster(
  animeId: number,
): { episodeCount: number; closedEpisodes: number[] } | null {
  if (!ROSTER_OWNED_IDS.includes(animeId)) return null
  const anime = animeList.find((candidate) => candidate.animeId === animeId)
  if (!anime) return null
  return {
    episodeCount: anime.episodeCount,
    closedEpisodes: anime.closedEpisodes,
  }
}

/** 그 밖의 작품도 `publishStatus`는 실린다 — 가산은 응답 전량에 걸린다(형제 SPEC §2 공개 9항). */
export function publishMockDefaultStatus(): VisibilityStatus {
  return 'opened'
}

export function isPublishMockMissingAnime(animeId: number): boolean {
  return animeId === MISSING_ANIME_ID
}

/** RFC 9457 ProblemDetail — `detail`은 진단용 영문이라 화면이 그리지 않는다. */
function problem(status: number, type: string, detail: string) {
  return HttpResponse.json(
    { type, title: type, status, detail },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

function animeNotFound() {
  return problem(404, 'anime-not-found', 'no such anime')
}

/** 생략 시 `ko`를 쓰는 것은 **서버**다 — 화면이 대신 채워 보내지 않는다(§3.1 3항). */
function langOf(url: URL): PublishLang {
  return url.searchParams.get('lang') === 'en' ? 'en' : 'ko'
}

function emptyBoundary(): MockBoundary {
  return {
    metrics: { generatedViews: 0, published: 0, pending: 0 },
    excludedIsolated: { count: 0, reasons: [] },
    rows: { ko: [], en: [] },
    pending: { ko: [], en: [] },
  }
}

function boundaryOf(anime: MockPublishAnime, selected: number | null) {
  if (selected === null) return emptyBoundary()
  return anime.boundaries[selected] ?? emptyBoundary()
}

/**
 * 회차 식별자는 «작품 번호 × 100 + 통산 번호»다 — 통산 번호와 눈으로 갈린다.
 *
 * 그 구분이 목의 목적이다: 화면이 회차를 **`episodeId`로 지목하는지 통산 번호로 지목하는지**를
 * 테스트가 가를 수 있어야 한다(SPEC §2 회차 6항). 두 값이 같으면 잘못 지목해도 통과한다.
 *
 * ⚠ **회차 목록 핸들러(`block-layout-handlers.ts`)도 이 함수를 쓴다** — 인코딩이 두 곳에
 * 손으로 적히면 갈린다. 실제로 한쪽만 조건부로 걸었다가, 목록이 준 식별자를 토글이 못 읽어
 * 명부 밖 작품에서 회차 공개가 전부 404가 됐다.
 */
export function mockEpisodeId(animeId: number, absoluteNumber: number) {
  return animeId * 100 + absoluteNumber
}

/** 위의 역함수. 범위 밖이면 호출부가 404로 끊는다. */
export function mockAbsoluteNumber(animeId: number, episodeId: number) {
  return episodeId - animeId * 100
}

function episodeIdOf(anime: MockPublishAnime, absoluteNumber: number) {
  return mockEpisodeId(anime.animeId, absoluteNumber)
}

function toPendingItems(
  anime: MockPublishAnime,
  selected: number,
  lang: PublishLang,
  boundary: MockBoundary,
): PendingItem[] {
  return boundary.pending[lang].map((item) => ({
    viewKey: `${anime.animeId}:${selected}:${lang}:${item.blockType}`,
    version: item.version,
  }))
}

export const publishHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/publish', ({ params, request }) => {
    const anime = findAnime(params.animeId)
    if (!anime) return animeNotFound()

    const url = new URL(request.url)
    const lang = langOf(url)
    const max = anime.episodeCount > 0 ? anime.episodeCount : null
    const requested = url.searchParams.get('boundary')

    // 범위 밖 경계는 그 회차 행이 없다는 뜻이다 — 서버가 404로 끊는다(형제 SPEC §2 24항).
    if (requested !== null) {
      const value = Number(requested)
      if (
        !Number.isInteger(value) ||
        value < 1 ||
        max === null ||
        value > max
      ) {
        return problem(404, 'episode-not-found', 'boundary out of range')
      }
    }

    const selected = requested === null ? max : Number(requested)
    const boundary = boundaryOf(anime, selected)

    return HttpResponse.json({
      meta: {
        publishedAt: anime.metaPublishedAt,
        loadedEpisodeCount: anime.episodeCount,
      },
      boundary: {
        selected,
        max,
        episodeId: selected === null ? null : episodeIdOf(anime, selected),
      },
      episodeVisibility:
        selected === null
          ? null
          : anime.closedEpisodes.includes(selected)
            ? 'closed'
            : 'opened',
      metrics: boundary.metrics,
      rows: boundary.rows[lang].map(
        (mockRow) => ({ ...mockRow }) as PublishRow,
      ),
      pendingItems:
        selected === null
          ? []
          : toPendingItems(anime, selected, lang, boundary),
      excludedIsolated: boundary.excludedIsolated,
    })
  }),

  http.post('*/v1/anime/:animeId/publish/meta', ({ params }) => {
    const anime = findAnime(params.animeId)
    if (!anime) return animeNotFound()

    // 재실행은 **더하기만** 한다 — 없던 회차만 늘고 시각은 매번 갱신된다(ARCH §4.3 6항).
    const addedEpisodeCount = anime.episodeCount === 0 ? 12 : 0
    anime.episodeCount += addedEpisodeCount
    anime.metaPublishedAt = new Date().toISOString()

    return HttpResponse.json({
      metaPublishedAt: anime.metaPublishedAt,
      addedSeasonCount: addedEpisodeCount > 0 ? 1 : 0,
      addedEpisodeCount,
      addedTranslationCount: addedEpisodeCount,
    })
  }),

  http.post(
    '*/v1/anime/:animeId/publish/boundaries/:boundary',
    ({ params }) => {
      const anime = findAnime(params.animeId)
      if (!anime) return animeNotFound()

      // 차단 검사가 큐 조회보다 먼저다(형제 SPEC §2 블록 3항).
      if (anime.metaPublishedAt === null) {
        return problem(409, 'meta-not-published', 'anime meta is not published')
      }

      const selected = Number(params.boundary)
      const boundary = boundaryOf(anime, selected)
      if (
        boundary.pending.ko.length === 0 &&
        boundary.pending.en.length === 0
      ) {
        return problem(409, 'nothing-to-publish', 'no pending views')
      }

      // ko·en을 함께 올린다(SD-3) — 그래서 성공 건수가 블록 수의 두 배다.
      // 뷰 키 **문자열**의 배열이다 — `BlockPublishResponse`의 `List<String> published`.
      // `failed[]`와 달리 실을 것이 키뿐이라 객체로 감싸지 않는다.
      const published = (['ko', 'en'] as const).flatMap((lang) =>
        boundary.pending[lang].map(
          (item) => `${anime.animeId}:${selected}:${lang}:${item.blockType}`,
        ),
      )
      const publishedTypes = new Set(
        boundary.pending.ko.map((item) => item.blockType),
      )

      for (const lang of ['ko', 'en'] as const) {
        boundary.rows[lang] = boundary.rows[lang].map((mockRow) =>
          publishedTypes.has(mockRow.blockType)
            ? { ...mockRow, status: 'published' as const }
            : mockRow,
        )
        boundary.pending[lang] = []
      }
      boundary.metrics = {
        ...boundary.metrics,
        published: boundary.metrics.published + published.length,
        pending: 0,
      }
      anime.publishedViewCount += published.length

      return HttpResponse.json({
        published,
        failed: [],
        publishedCeiling: selected,
      })
    },
  ),

  http.get('*/v1/anime/:animeId/publish/comparison', ({ params, request }) => {
    const anime = findAnime(params.animeId)
    if (!anime) return animeNotFound()

    const url = new URL(request.url)
    const blockType = url.searchParams.get('blockType') ?? ''
    const lang = langOf(url)
    const selected = Number(
      url.searchParams.get('boundary') ?? anime.episodeCount,
    )
    const boundary = boundaryOf(anime, selected)
    const target = boundary.rows[lang].find(
      (mockRow) => mockRow.blockType === blockType,
    )
    if (!target) return problem(400, 'invalid-request', 'unknown blockType')

    const pending = boundary.pending[lang].find(
      (item) => item.blockType === blockType,
    )
    const activeVersion =
      pending?.version ?? target.currentPublished?.version ?? 1

    return HttpResponse.json({
      blockType,
      current:
        target.currentPublished === null
          ? null
          : {
              version: target.currentPublished.version,
              publishedAt: target.currentPublished.publishedAt,
              payload: mockPayload(
                blockType,
                selected,
                target.currentPublished.version,
              ),
            },
      active: {
        version: activeVersion,
        payload: mockPayload(blockType, selected, activeVersion),
      },
    })
  }),

  http.get('*/v1/anime/:animeId/visibility', ({ params }) => {
    const anime = findAnime(params.animeId)
    if (!anime) return animeNotFound()

    return HttpResponse.json({
      status: anime.animeStatus,
      publishedViewCount: anime.publishedViewCount,
      // 꺼져 있어도 키는 싣는다 — 생략은 이 칸을 모르는 옛 서버의 모양이다.
      listBadge: anime.listBadge,
    })
  }),

  http.put('*/v1/anime/:animeId/list-badge', async ({ params, request }) => {
    const anime = findAnime(params.animeId)
    if (!anime) return animeNotFound()

    const body = (await request.json()) as Record<string, unknown> | null
    // 키 누락과 `null`은 다르다 — `null`은 끄기이고, 키가 없으면 거절이다.
    if (body === null || !('listBadge' in body)) {
      return problem(400, 'invalid-request', 'listBadge is required')
    }
    const { listBadge } = body
    if (listBadge !== null && listBadge !== 'new' && listBadge !== 'update') {
      return problem(
        400,
        'invalid-request',
        'listBadge must be new|update|null',
      )
    }

    // 공개 상태와 무관하게 받고, 강조 칸 밖은 건드리지 않는다.
    anime.listBadge = listBadge
    return HttpResponse.json({ listBadge: anime.listBadge })
  }),

  http.put('*/v1/anime/:animeId/visibility', async ({ params, request }) => {
    const anime = findAnime(params.animeId)
    if (!anime) return animeNotFound()

    const body = (await request.json()) as { status?: unknown }
    if (body.status !== 'opened' && body.status !== 'closed') {
      return problem(400, 'invalid-request', 'status must be opened|closed')
    }

    // 공개만 제목을 본다 — 닫기와 회차 토글은 막지 않는다(FR-19 · US-4.5).
    if (body.status === 'opened' && anime.missingTitleLanguages?.length) {
      return HttpResponse.json(
        {
          type: 'anime-title-missing',
          title: 'anime-title-missing',
          status: 409,
          detail: `anime ${String(anime.animeId)} cannot be opened: title missing`,
          missingLanguages: anime.missingTitleLanguages,
        },
        {
          status: 409,
          headers: { 'Content-Type': 'application/problem+json' },
        },
      )
    }

    // 한 축의 UPDATE가 다른 축을 바꾸지 않는다 — 회차 상태도 게시본도 그대로다(FR-17 · SD-6).
    anime.animeStatus = body.status
    return new HttpResponse(null, { status: 200 })
  }),

  http.put(
    '*/v1/anime/:animeId/episodes/:episodeId/visibility',
    async ({ params, request }) => {
      const anime = findAnime(params.animeId)
      if (!anime) return animeNotFound()

      const body = (await request.json()) as { status?: unknown }
      if (body.status !== 'opened' && body.status !== 'closed') {
        return problem(400, 'invalid-request', 'status must be opened|closed')
      }

      const absoluteNumber = mockAbsoluteNumber(
        anime.animeId,
        Number(params.episodeId),
      )
      if (absoluteNumber < 1 || absoluteNumber > anime.episodeCount) {
        return problem(404, 'episode-not-found', 'no such episode')
      }

      const closed = new Set(anime.closedEpisodes)
      if (body.status === 'closed') closed.add(absoluteNumber)
      else closed.delete(absoluteNumber)
      anime.closedEpisodes = [...closed]

      return new HttpResponse(null, { status: 200 })
    },
  ),
]

/**
 * 대조 본문 — 실제 payload는 파이프라인이 만든 가이드 뷰 JSON이다.
 *
 * **모양은 사용자 웹의 블록 view 스키마(`schemas/guide-blocks.ts`)를 따른다** — 그래야 대조
 * 모달이 사용자 웹 렌더러로 실제로 그려진다. 여기서 모양이 어긋나면 미리보기가 「계약과
 * 어긋남」 폴백으로 떨어지고, 그것이 곧 목이 계약을 어긴 신호다.
 *
 * **판이 다르면 문면도 다르다** — 대조가 볼 것이 그 차이라 목도 판마다 문장을 갈아 둔다.
 */
function mockPayload(blockType: string, boundary: number, version: number) {
  /*
   * ⚠ **게시본 payload는 봉투다** — `{ view, fillerOverlay? }`.
   *
   * `v_view_versions.payload`는 DynamoDB에 **그대로** 올라가는 바이트이고(BE SPEC §2 블록 6항
   * 무변환 PutItem), 그 아이템을 서빙에서 읽는 core-api가 `payload.get("view")`로 벗긴다
   * (`GuideViewRepository.toBlock` — `view`가 없으면 예외). 구조 정본은
   * `yris-guide-generator/contracts/fe-view/`다.
   *
   * 그래서 목도 봉투로 낸다 — 알맹이만 내면 대조가 실서버에 붙는 순간 전 블록이 폴백으로
   * 떨어지고, 그 어긋남을 **목이 가려 버린다**.
   */
  return { view: mockView(blockType, boundary, version), fillerOverlay: null }
}

/** 봉투 안의 알맹이 — 블록 view 스키마(`schemas/guide-blocks.ts`)를 따른다. */
function mockView(blockType: string, boundary: number, version: number) {
  const isNewer = version >= 3
  switch (blockType) {
    case 'character-graph':
      return characterGraphPayload(isNewer)
    case 'season-summary':
      return seasonSummaryPayload(boundary)
    case 'clue-board':
      return clueBoardPayload(isNewer)
    case 'timeline':
      return timelinePayload(boundary)
    case 'music-releases':
      return musicReleasesPayload()
    case 'world-memo':
      return worldMemoPayload()
    case 'battle-record':
      return battleRecordPayload(boundary)
    case 'deduction-board':
      return deductionBoardPayload()
    case 'ability-table':
      return abilityTablePayload()
    default:
      return episodeSummaryPayload(isNewer)
  }
}

function episodeSummaryPayload(isNewer: boolean) {
  return {
    synopsis: isNewer
      ? '봉인돼 있던 하늘 기록소가 열리자, 관측대는 지워진 항로의 좌표를 되찾으려 마지막 신호를 좇기 시작한다.'
      : '하늘 기록소의 문이 열리고, 관측대는 사라진 항로의 좌표를 되찾기 위해 마지막 신호를 추적한다.',
    beats: [
      {
        title: '기록소 개방',
        description:
          '봉인된 성도 기록소가 열리며 오래된 항로가 모습을 드러낸다.',
      },
      {
        title: '누락된 좌표',
        description: isNewer
          ? '지워진 좌표가 북쪽 등대의 역방향 잔광과 이어져 있음이 드러난다.'
          : '지도에서 지워진 좌표가 등대의 잔광과 연결되어 있음이 밝혀진다.',
      },
      {
        title: isNewer ? '새벽 전 마지막 관측' : '다음 관측',
        description:
          '관측대는 새벽이 오기 전 마지막 신호를 따라가기로 결정한다.',
      },
    ],
  }
}

function characterGraphPayload(isNewer: boolean) {
  return {
    nodes: [
      {
        id: 'sirin',
        name: '시린',
        imageUrl: null,
        subtitle: '관측대장',
        groups: ['관측대'],
        description: '사라진 항로의 좌표를 좇는 관측대의 대장.',
        facts: [{ label: '목표', value: '항로 좌표 복원' }],
      },
      {
        id: 'noel',
        name: '노엘',
        imageUrl: null,
        subtitle: '기록관',
        groups: ['기록소'],
        description: '성도 기록소를 지키는 마지막 기록관.',
      },
      {
        id: 'hade',
        name: '하데',
        imageUrl: null,
        subtitle: '등대지기',
        groups: isNewer ? ['등대', '관측대'] : ['등대'],
      },
    ],
    edges: [
      {
        source: 'sirin',
        target: 'noel',
        label: '기록 열람 허가',
        type: '협력',
        description: '시린은 노엘의 허가를 얻어 봉인된 기록에 접근한다.',
      },
      {
        source: 'noel',
        target: 'hade',
        label: isNewer ? '좌표를 넘겨받음' : '연락 두절',
        type: isNewer ? '협력' : '대립',
      },
    ],
  }
}

function seasonSummaryPayload(boundary: number) {
  return {
    seasons: [
      {
        seasonNumber: 1,
        title: '항로의 시작',
        episodeRange: `1–${boundary}화`,
        description:
          '관측대가 결성되고 사라진 항로의 첫 단서를 찾기까지의 이야기.',
      },
    ],
  }
}

function clueBoardPayload(isNewer: boolean) {
  return {
    clues: [
      {
        title: '등대의 잔광',
        episodeLabel: '9화',
        description: '북쪽 등대에서 규칙적으로 반복되는 빛의 간격.',
      },
      {
        title: '지워진 해도',
        episodeLabel: '11화',
        description: isNewer
          ? '해도의 빈칸이 실은 좌표를 역순으로 적어 둔 것이었다.'
          : '해도 한 귀퉁이가 의도적으로 지워져 있다.',
      },
    ],
  }
}

function timelinePayload(boundary: number) {
  return {
    entries: [
      {
        episodeLabel: `${boundary - 2}화`,
        title: '첫 신호 포착',
        description: '관측대가 항로 쪽에서 오는 신호를 처음 잡아낸다.',
      },
      {
        episodeLabel: `${boundary}화`,
        title: '기록소 개방',
        description: '봉인이 풀리고 오래된 항로가 드러난다.',
        isCurrent: true,
      },
    ],
  }
}

function musicReleasesPayload() {
  return {
    tracks: [
      {
        role: 'OP',
        title: '별자리의 항로',
        note: '1–12화',
        description: '관측대의 출항을 그린 오프닝.',
        links: [{ label: 'YouTube', url: 'https://www.youtube.com/watch?v=x' }],
      },
      {
        role: 'ED',
        title: '남은 빛',
        note: null,
        description: null,
      },
    ],
  }
}

function worldMemoPayload() {
  return {
    memos: [
      {
        title: '성도 기록소',
        description: '항로 기록을 보관하는 봉인 시설. 기록관만 열 수 있다.',
      },
      {
        title: '관측 경계',
        description: '관측대가 신호를 잡아낼 수 있는 최대 거리.',
      },
    ],
  }
}

function battleRecordPayload(boundary: number) {
  return {
    battles: [
      {
        title: '등대 앞 조우',
        subtitle: '관측대 · 등대지기',
        episodeRange: `${boundary - 1}–${boundary}화`,
        status: '무승부',
        facts: [
          { label: '장소', value: '북쪽 등대' },
          { label: '계기', value: '좌표 소유권' },
        ],
        aftermath: ['좌표 절반 유실'],
      },
    ],
  }
}

function deductionBoardPayload() {
  return {
    columns: [
      {
        title: '사실',
        cards: [
          {
            title: '기록소가 열렸다',
            description: '봉인이 안쪽에서 풀렸다.',
          },
        ],
      },
      {
        title: '증거',
        cards: [
          { title: '역순 좌표', description: '해도의 빈칸이 좌표를 이룬다.' },
        ],
      },
      {
        title: '추론',
        cards: [
          {
            title: '내부 조력자',
            description: '기록소 안에 좌표를 남긴 사람이 있다.',
          },
        ],
      },
      {
        title: '의심',
        cards: [{ title: '노엘', description: '유일한 열쇠.' }],
      },
    ],
  }
}

function abilityTablePayload() {
  return {
    columns: ['인물', '능력', '제약'],
    rows: [
      ['시린', '항로 감지', '새벽에만 작동'],
      ['노엘', '기록 봉인', '한 번 열면 되돌릴 수 없음'],
    ],
  }
}
