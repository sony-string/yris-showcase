import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type {
  AnimeManagePage,
  AnimePresentation,
  AnimeRegistrationRequest,
  AnimeTitlesInput,
  ExternalAnimeCandidates,
  ExternalAnimeTitles,
  PlotBasis,
  PlotBasisEpisode,
  SubtitleBasis,
} from '@/schemas/anime'

/**
 * 작품 등록·설정 목 (SPEC-FDH-135-form §6 · SPEC-FDH-135-candidate-ui §6).
 *
 * **목이 곧 계약 예시다** — BE 없이 이 화면들을 세우는 대역이고, 응답 모양의 정본은
 * ARCH-FDH-135 §5다. 열 조합(정상·한쪽 실패·0건·양쪽 실패·겹침)을 전부 두는 것은 그 조합마다
 * 화면이 달라야 하기 때문이다.
 */

function problemResponse(status: number, type: string, detail: string) {
  // `detail`은 진단용 영문이다 — FE는 이것을 그리지 않는다.
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

/** dev에서 손으로 확인하는 상태를 검색어로 고른다 — 목 서버에 별도 조작 UI를 만들지 않는다. */
const CANDIDATE_SCENARIOS: Record<string, ExternalAnimeCandidates> = {
  'tmdb-down': {
    anilist: {
      status: 'ok',
      candidates: [
        {
          providerId: 21,
          title: 'ONE PIECE',
          year: 1999,
          format: 'TV',
          episodeCount: null,
          isLiveAction: false,
          conflict: null,
        },
      ],
    },
    tmdb: { status: 'failed', candidates: [] },
  },
  'all-down': {
    anilist: { status: 'failed', candidates: [] },
    tmdb: { status: 'failed', candidates: [] },
  },
  원피스: {
    // 한국어 검색은 AniList에서 0건이다(실측) — 호출은 성공하고 후보만 빈다.
    anilist: { status: 'ok', candidates: [] },
    tmdb: {
      status: 'ok',
      candidates: [
        {
          providerId: 37854,
          title: '원피스',
          year: 1999,
          format: 'TV',
          episodeCount: null,
          isLiveAction: false,
          conflict: null,
        },
      ],
    },
  },
}

/** 기본 시나리오 — 값이 비는 필드·실사 후보·겹침이 한 응답에 다 들어 있다. */
const DEFAULT_CANDIDATES: ExternalAnimeCandidates = {
  anilist: {
    status: 'ok',
    candidates: [
      {
        providerId: 21,
        title: 'ONE PIECE',
        year: 1999,
        format: 'TV',
        episodeCount: null,
        isLiveAction: false,
        conflict: null,
      },
      {
        // 프리필(시즌 1 — 21·171630, 시즌 2 — 999)에 없는 항목 — 편집 화면의 «추가만» 저장 경로를 손으로 본다(SD-15).
        providerId: 151234,
        title: 'ONE PIECE: Egghead',
        year: 2025,
        format: 'TV',
        episodeCount: null,
        isLiveAction: false,
        conflict: null,
      },
      {
        providerId: 171630,
        title: 'THE ONE PIECE',
        year: 2027,
        format: null,
        episodeCount: 7,
        isLiveAction: false,
        conflict: { animeId: 3 },
      },
    ],
  },
  tmdb: {
    status: 'ok',
    candidates: [
      {
        providerId: 37854,
        title: '원피스',
        year: 1999,
        format: 'TV',
        episodeCount: null,
        isLiveAction: false,
        conflict: null,
      },
      {
        providerId: 111110,
        title: '원피스 실사판',
        year: 2023,
        format: 'TV',
        episodeCount: null,
        isLiveAction: true,
        conflict: null,
      },
    ],
  },
}

/** dev에서 부분 실패 화면을 손으로 확인하려고 위키 진입점으로 시나리오를 고른다. */
const CONTRACT_UNAVAILABLE_HOST = 'contract-down.fandom.com'
const CONTRACT_REJECTED_HOST = 'contract-reject.fandom.com'

let nextAnimeId = 7

/**
 * 올린 커버 — 작품 번호 → 미리보기 주소(`blob:`). 표시 정보 목이 이 값을 `coverAssetUrl`로 싣는다.
 * dev 서버에서 기본 커버·커버 저장 뒤 칸이 실제 그림을 그리게 하려는 것이다.
 */
const uploadedCovers = new Map<string, string>()

/** 저장한 작품 제목 — 작품 번호 → 두 언어. 표시 정보가 이 값을 먼저 싣는다. */
const savedTitles = new Map<
  string,
  { titleKo: string | null; titleEn: string | null }
>()

/** 테스트가 파일 안에서 작품 번호를 다시 쓸 때 앞 테스트가 남긴 커버·저장 상태를 지운다. */
export function resetAnimeMocks() {
  uploadedCovers.clear()
  savedRegistrations.clear()
  savedTitles.clear()
  savedSubtitleSettings.clear()
}

/**
 * 제목 불러오기 목(SPEC-FDH-135-lookup §3.6) — AniList 999는 장애, TMDB 0번대가 아닌 미번역 작품
 * (`404040`)은 값 없음이다. 나머지는 식별자로 지은 제목이다.
 */
const ANILIST_TITLES: Record<number, string> = {
  21: 'One Piece',
  171630: 'One Piece Fan Letter',
  16498: 'Attack on Titan',
}
const TMDB_TITLES: Record<number, string> = {
  37854: '원피스',
  1429: '진격의 거인',
}
const ANILIST_FAILING_ID = 999
const TMDB_UNTRANSLATED_ID = 404040

function mockTitleBlocks(
  anilistMediaId: number | null,
  tmdbSeriesId: number | null,
): ExternalAnimeTitles {
  return {
    anilist:
      anilistMediaId === null
        ? null
        : anilistMediaId === ANILIST_FAILING_ID
          ? { status: 'failed', titleEn: null }
          : {
              status: 'ok',
              titleEn:
                ANILIST_TITLES[anilistMediaId] ??
                `Mock Anime ${String(anilistMediaId)}`,
            },
    tmdb:
      tmdbSeriesId === null
        ? null
        : {
            status: 'ok',
            titleKo:
              tmdbSeriesId === TMDB_UNTRANSLATED_ID
                ? null
                : (TMDB_TITLES[tmdbSeriesId] ??
                  `목 작품 ${String(tmdbSeriesId)}`),
          },
  }
}

/**
 * 편집 화면 표시 정보 목 — 12번(장송의 프리렌)은 영어가 파이프라인 수집값과 갈려 「갈림」 배지를
 * dev에서 볼 수 있다. 미완성 등록 작품은 제목이 비었다.
 */
function mockPresentation(animeId: number): AnimePresentation {
  const key = String(animeId)
  const coverAssetUrl = uploadedCovers.get(key) ?? null
  const saved = savedTitles.get(key)
  if (animeId === 12) {
    const titleEn = saved?.titleEn ?? 'Frieren'
    const collectedTitleEn = "Frieren: Beyond Journey's End"
    return {
      animeId,
      titleKo: saved?.titleKo ?? '장송의 프리렌',
      titleEn,
      collectedTitleEn,
      titleEnDiverged: titleEn !== collectedTitleEn,
      coverAssetUrl,
    }
  }
  const seeded = animeId !== MOCK_UNREGISTERED_ANIME_ID && animeId < nextAnimeId
  return {
    animeId,
    titleKo: saved?.titleKo ?? (seeded ? `목 작품 ${key}` : null),
    titleEn: saved?.titleEn ?? (seeded ? `Mock Anime ${key}` : null),
    collectedTitleEn: null,
    titleEnDiverged: false,
    coverAssetUrl,
  }
}

/**
 * 회차별 줄거리 원천 목(SPEC-FDH-135-plot-basis-ui §5).
 *
 * 12번은 120화 · 94화까지 원천이 정해진 작품이다(시안 「많은 회차」) — 1~10화는 판정 없이 수집된
 * 위키, 23~25·51~56·60~72·88~94화는 위키가 얇아 자막, 50화는 지정으로 자막이다. 9번은 12화
 * 작품(시안 「적은 회차」)이고, 나머지는 자막 보충이 꺼진 회차 없는 작품이다.
 */
const THIN_WIKI_RANGES = [
  [23, 25],
  [51, 56],
  [60, 72],
  [88, 94],
] as const

function decidedEpisode(ordinal: number): PlotBasisEpisode {
  if (ordinal <= 10) {
    return {
      episodeOrdinal: ordinal,
      state: 'wiki',
      reason: null,
      wikiEnglishChars: null,
    }
  }
  if (THIN_WIKI_RANGES.some(([from, to]) => ordinal >= from && ordinal <= to)) {
    // 53화 = 112자 — 패널의 «기준 미만» 표기를 dev에서 바로 본다.
    return {
      episodeOrdinal: ordinal,
      state: 'subtitle',
      reason: 'thin_wiki_plot',
      wikiEnglishChars: 59 + ordinal,
    }
  }
  const wikiEnglishChars = 1700 + ((ordinal * 137) % 2600)
  if (ordinal === 50) {
    return {
      episodeOrdinal: ordinal,
      state: 'subtitle',
      reason: 'forced_subtitle',
      wikiEnglishChars,
    }
  }
  return {
    episodeOrdinal: ordinal,
    state: 'wiki',
    reason: 'wiki_plot_sufficient',
    wikiEnglishChars,
  }
}

function pendingEpisode(ordinal: number): PlotBasisEpisode {
  return {
    episodeOrdinal: ordinal,
    state: 'pending',
    reason: null,
    wikiEnglishChars: null,
  }
}

function range(from: number, to: number): number[] {
  return Array.from({ length: to - from + 1 }, (_, index) => from + index)
}

const PLOT_BASIS_FIXTURES: Record<number, PlotBasis> = {
  12: {
    useSubtitle: true,
    subtitleBasis: { ordinals: range(101, 106), fromOrdinal: 121 },
    episodes: range(1, 120).map((ordinal) =>
      ordinal <= 94 ? decidedEpisode(ordinal) : pendingEpisode(ordinal),
    ),
  },
  9: {
    useSubtitle: true,
    subtitleBasis: { ordinals: [10, 11, 12], fromOrdinal: 13 },
    episodes: range(1, 12).map((ordinal) => {
      if (ordinal > 8) return pendingEpisode(ordinal)
      return ordinal <= 5
        ? {
            episodeOrdinal: ordinal,
            state: 'wiki',
            reason: 'wiki_plot_sufficient',
            wikiEnglishChars: 2000 + ordinal * 40,
          }
        : {
            episodeOrdinal: ordinal,
            state: 'subtitle',
            reason: 'thin_wiki_plot',
            wikiEnglishChars: 300 + ordinal * 10,
          }
    }),
  },
}

const NO_PLOT_BASIS: PlotBasis = {
  useSubtitle: false,
  subtitleBasis: { ordinals: [], fromOrdinal: null },
  episodes: [],
}

/** 저장(POST·PUT)이 실은 자막 보충·회차 지정 — 등록 조회·회차 원천 조회가 이 값을 먼저 싣는다. */
const savedSubtitleSettings = new Map<
  string,
  { useSubtitle: boolean; subtitleBasis: SubtitleBasis }
>()

/** 등록 조회 두 목(개요·편집 폴백)과 회차 원천 목이 같은 값을 말하게 한 곳에서 꺼낸다. */
export function mockSubtitleSettings(animeId: number): {
  useSubtitle: boolean
  subtitleBasis: SubtitleBasis
} {
  const fixture = PLOT_BASIS_FIXTURES[animeId] ?? NO_PLOT_BASIS
  return (
    savedSubtitleSettings.get(String(animeId)) ?? {
      useSubtitle: fixture.useSubtitle,
      subtitleBasis: fixture.subtitleBasis,
    }
  )
}

function rememberSubtitleSettings(
  animeId: number,
  body: AnimeRegistrationRequest,
) {
  savedSubtitleSettings.set(String(animeId), {
    useSubtitle: body.useSubtitle,
    subtitleBasis: body.subtitleBasis,
  })
}

/** 등록 설정이 실리지 않은 작품(미완성 등록) — 프리필이 404다(SPEC-FDH-135-list-ui 케이스 8). */
export const MOCK_UNREGISTERED_ANIME_ID = 8

/** 미완성 등록에 저장(PUT)으로 등록 설정을 실은 작품 — 그 뒤 프리필은 폴백 값으로 선다. */
const savedRegistrations = new Set<string>()

/**
 * 작품 관리 목록 모수 — 25개라 첫 묶음(20) 뒤에 이어 불러오기가 한 번 남는다. 결손·철회·미완성
 * 등록 행을 한 벌씩 둔다.
 */
const MANAGE_ROWS: AnimeManagePage['items'] = Array.from(
  { length: 25 },
  (_, index) => {
    const animeId = 25 - index
    if (animeId === MOCK_UNREGISTERED_ANIME_ID) {
      return {
        animeId,
        displayTitle: String(animeId),
        incompleteReasons: ['registration_missing'],
        withdrawn: false,
      }
    }
    return {
      animeId,
      displayTitle: animeId === 12 ? '장송의 프리렌' : `목 작품 ${animeId}`,
      incompleteReasons:
        animeId === 3
          ? ['wiki_entrypoint_missing', 'block_selection_empty']
          : [],
      withdrawn: animeId === 5,
    }
  },
)

export const animeHandlers: RequestHandler[] = [
  // ⚠ 작품 번호 경로(`/v1/anime/:animeId` — 헤더 조회)보다 앞에 와야 한다. 리터럴이 그쪽에 먹힌다.
  http.get('*/v1/anime/registrations', ({ request }) => {
    const params = new URL(request.url).searchParams
    const cursor = Number(params.get('cursor') ?? Number.MAX_SAFE_INTEGER)
    const size = Number(params.get('size') ?? 20)
    const query = params.get('query')?.toLowerCase() ?? null
    const matched = MANAGE_ROWS.filter(
      (row) =>
        row.animeId < cursor &&
        (query === null ||
          row.displayTitle.toLowerCase().includes(query) ||
          String(row.animeId) === query),
    )
    const items = matched.slice(0, size)
    return HttpResponse.json({
      items,
      nextCursor:
        matched.length > size ? (items.at(-1)?.animeId ?? null) : null,
    })
  }),

  http.get('*/v1/external-anime-candidates', ({ request }) => {
    const query = new URL(request.url).searchParams.get('query') ?? ''
    if (query.trim() === '') {
      return problemResponse(400, 'missing-required-field', 'query')
    }
    return HttpResponse.json(CANDIDATE_SCENARIOS[query] ?? DEFAULT_CANDIDATES)
  }),

  http.get('*/v1/external-anime-titles', ({ request }) => {
    const params = new URL(request.url).searchParams
    const anilist = params.get('anilistMediaId')
    const tmdb = params.get('tmdbSeriesId')
    if (anilist === null && tmdb === null) {
      return problemResponse(
        400,
        'missing-required-field',
        'anilistMediaId,tmdbSeriesId',
      )
    }
    return HttpResponse.json(
      mockTitleBlocks(
        anilist === null ? null : Number(anilist),
        tmdb === null ? null : Number(tmdb),
      ),
    )
  }),

  http.get('*/v1/anime/:animeId/presentation', ({ params }) =>
    HttpResponse.json(mockPresentation(Number(params.animeId))),
  ),

  // 빈 언어는 손대지 않는다 — 지우는 경로가 없다(SPEC-FDH-135-anime-write §3.4).
  http.put(
    '*/v1/anime/:animeId/presentation/titles',
    async ({ params, request }) => {
      const body = (await request.json()) as AnimeTitlesInput
      const titleKo = body.titleKo?.trim() || null
      const titleEn = body.titleEn?.trim() || null
      if (titleKo === null && titleEn === null) {
        return problemResponse(400, 'missing-required-field', 'titleKo,titleEn')
      }
      const animeId = Number(params.animeId)
      const current = mockPresentation(animeId)
      savedTitles.set(String(animeId), {
        titleKo: titleKo ?? current.titleKo,
        titleEn: titleEn ?? current.titleEn,
      })
      return HttpResponse.json(mockPresentation(animeId))
    },
  ),

  http.post('*/v1/anime', async ({ request }) => {
    const body = (await request.json()) as AnimeRegistrationRequest
    const animeId = nextAnimeId++

    if (body.wikiEntrypoint === CONTRACT_REJECTED_HOST) {
      // 최소 레코드는 이미 커밋됐다 — 그래서 회수용 식별자가 확장 필드로 실린다(ARCH §5).
      return HttpResponse.json(
        {
          type: 'registration-contract-rejected',
          title: 'registration-contract-rejected',
          status: 500,
          detail: 'contract rejected the payload',
          animeId,
        },
        { status: 500 },
      )
    }

    rememberSubtitleSettings(animeId, body)
    // 계약 호출이 장애로 실패해도 작품은 남는다 — 실패가 아니라 200 안의 플래그다(ARCH §6 D-2).
    return HttpResponse.json({
      animeId,
      registrationPersisted: body.wikiEntrypoint !== CONTRACT_UNAVAILABLE_HOST,
    })
  }),

  http.put('*/v1/anime/:animeId/registration', async ({ params, request }) => {
    const body = (await request.json()) as AnimeRegistrationRequest
    savedRegistrations.add(String(params.animeId))
    if (body.wikiEntrypoint === CONTRACT_UNAVAILABLE_HOST) {
      return problemResponse(
        502,
        'registration-contract-unavailable',
        'contract call timed out',
      )
    }
    rememberSubtitleSettings(Number(params.animeId), body)
    return HttpResponse.json({
      animeId: Number(params.animeId),
      registrationPersisted: true,
    })
  }),

  // 회차별 줄거리 원천(ARCH §5) — 등록 설정이 없는 작품도 200 + 꺼짐 · 빈 목록이다.
  http.get('*/v1/anime/:animeId/plot-basis', ({ params }) => {
    const animeId = Number(params.animeId)
    return HttpResponse.json({
      ...(PLOT_BASIS_FIXTURES[animeId] ?? NO_PLOT_BASIS),
      ...mockSubtitleSettings(animeId),
    })
  }),

  // 등록 조회 폴백 — 작품별 응답은 개요 목(handlers.ts)이 먼저 섬기고, 거기 없는 작품
  // (등록 직후 등)만 여기로 온다. 형태는 BE 실응답과 같게 유지한다 — 두 화면이 같은 GET을 쓴다.
  http.get('*/v1/anime/:animeId/registration', ({ params }) => {
    const animeId = String(params.animeId)
    if (
      animeId === String(MOCK_UNREGISTERED_ANIME_ID) &&
      !savedRegistrations.has(animeId)
    ) {
      return problemResponse(
        404,
        'not-found',
        `anime ${animeId} is not registered`,
      )
    }
    return HttpResponse.json({
      wikiEntrypoint: 'onepiece.fandom.com',
      sourceToggles: { subs: true, anilistImage: false },
      // 한 시즌에 항목 여럿(파트 분할 시즌, SD-14)을 화면에서 볼 수 있게 시즌 1에 둘을 둔다.
      anilistMediaIds: [
        { season: 1, mediaId: 21 },
        { season: 1, mediaId: 171630 },
        { season: 2, mediaId: 999 },
      ],
      tmdbSeriesId: 37854,
      blockSelection: ['episode-summary', 'timeline'],
      musicSource: 'wiki_catalog',
      ...mockSubtitleSettings(Number(animeId)),
      withdrawnAt: null,
      withdrawnBy: null,
    })
  }),

  // TMDB 포스터 목록(SPEC-FDH-135-cover) — 작품 999는 고를 포스터가 없다. 원본·썸네일 주소는
  // 같이보기 목이 가로채는 TMDB 이미지 CDN 경로라 dev 서버에서 실제로 그려진다.
  http.get('*/v1/anime/:animeId/tmdb-posters', ({ params }) => {
    const animeId = String(params.animeId)
    if (animeId === '999') return HttpResponse.json({ posters: [] })
    return HttpResponse.json({
      posters: [1, 2, 3].map((index) => {
        const filePath = `/mock-anime-${animeId}-poster-${String(index)}.jpg`
        return {
          filePath,
          width: index === 1 ? 2000 : 1000,
          height: index === 1 ? 3000 : 1500,
          imageUrl: `https://image.tmdb.org/t/p/original${filePath}`,
          thumbnailUrl: `https://image.tmdb.org/t/p/w342${filePath}`,
        }
      }),
    })
  }),

  http.post('*/v1/anime/:animeId/cover', async ({ params, request }) => {
    const form = await request.formData()
    const file = form.get('file')
    if (!(file instanceof File)) {
      // 파트를 못 찾는 실패가 바로 fetch 래퍼의 멀티파트 함정이 남기는 증상이다.
      return problemResponse(400, 'missing-required-field', 'file')
    }
    if (file.name.includes('fail')) {
      return problemResponse(502, 'cover-upload-failed', 'image store is down')
    }
    const coverAssetUrl = URL.createObjectURL(file)
    uploadedCovers.set(String(params.animeId), coverAssetUrl)
    return HttpResponse.json({ animeId: Number(params.animeId), coverAssetUrl })
  }),

  http.delete(
    '*/v1/anime/:animeId',
    () => new HttpResponse(null, { status: 200 }),
  ),
]
