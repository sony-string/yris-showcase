import { z } from 'zod'

/**
 * 작품 등록·설정 스키마 (SPEC-FDH-135-form §3 · SPEC-FDH-135-candidate-ui §3 ·
 * 계약 정본은 ARCH-FDH-135 §5).
 *
 * 응답은 전부 여기를 지난다 — 서버가 계약과 다르게 주면 조용히 깨지는 대신 즉시 throw 한다
 * (`decisions.md` D-36).
 */

/**
 * 생성 블록 어휘 10종.
 *
 * **폼이 이 어휘를 갖는 유일한 층이다.** 정본은 파이프라인 계약이고 서버는 일부러 복제하지
 * 않는다(SPEC-FDH-135-anime-write §3.2 — 세 벌이 되면 한 벌만 늘어날 때 정상 값이 서버에서
 * 막힌다). 그래서 값이 늘면 여기와 계약 두 곳만 맞추면 된다.
 */
export const BLOCK_KINDS = [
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
] as const

/** 화면 문면. 어휘 값과 1:1이라 값이 늘면 컴파일이 깨진다. */
export const BLOCK_LABELS: Record<(typeof BLOCK_KINDS)[number], string> = {
  'episode-summary': '회차 줄거리',
  'character-graph': '인물 관계도',
  'season-summary': '시즌 요약',
  'clue-board': '단서 보드',
  timeline: '연표',
  'music-releases': '삽입곡',
  'world-memo': '세계관 메모',
  'battle-record': '전투 기록',
  'deduction-board': '추리 보드',
  'ability-table': '능력 표',
}

/** 삽입곡 원천 4종. 토글과 **다른 축**이다(SD-5). `episode_infobox`는 작품 음악 목록 문서 없이 회차 문서 인포박스에서 곡을 긁는 원천이다(guide-generator 0132). */
export const MUSIC_SOURCES = [
  'none',
  'wiki_catalog',
  'manual',
  'episode_infobox',
] as const

export const MUSIC_SOURCE_LABELS: Record<
  (typeof MUSIC_SOURCES)[number],
  string
> = {
  none: '없음',
  wiki_catalog: '위키 목록 있음',
  manual: '수기 입력',
  episode_infobox: '회차 인포박스',
}

/** 삽입곡 블록 — 원천이 «없음»일 때 함께 고를 수 없는 유일한 블록이다. */
export const MUSIC_RELEASES_BLOCK = 'music-releases'

export const blockKindSchema = z.enum(BLOCK_KINDS)
export const musicSourceSchema = z.enum(MUSIC_SOURCES)

/** 시즌별 AniList 미디어 식별자. 한 작품이 시즌마다 다른 미디어를 갖는다(SD-9). */
export const anilistMediaIdSchema = z.object({
  season: z.number().int().positive(),
  mediaId: z.number().int().positive(),
})

export type AnilistMediaId = z.infer<typeof anilistMediaIdSchema>

/**
 * 시즌별로 묶은 AniList 식별자 — 화면 표기용. 한 시즌에 항목이 여럿일 수 있다(파트 분할 시즌, SD-14).
 * 목록은 집합이라 순서에 의미가 없으므로 (시즌, 식별자) 오름차순으로 고정해 그린다.
 */
export function groupAnilistBySeason(
  entries: readonly AnilistMediaId[],
): { season: number; mediaIds: number[] }[] {
  const bySeason = new Map<number, number[]>()
  for (const entry of entries) {
    bySeason.set(entry.season, [
      ...(bySeason.get(entry.season) ?? []),
      entry.mediaId,
    ])
  }
  return [...bySeason]
    .toSorted(([a], [b]) => a - b)
    .map(([season, mediaIds]) => ({
      season,
      mediaIds: mediaIds.toSorted((a, b) => a - b),
    }))
}

/**
 * 켜고 끌 수 있는 소스는 <strong>둘뿐</strong>이다(SD-5). 나머지 소스는 켜진 채 표시만 한다 —
 * 끌 수 있게 두면 «껐을 때 무엇이 빠지는가»를 설명할 수 없는 조합이 늘어난다.
 */
export const sourceTogglesSchema = z.object({
  subs: z.boolean(),
  anilistImage: z.boolean(),
})

export type SourceToggles = z.infer<typeof sourceTogglesSchema>

/**
 * 자막으로 줄거리를 만들 회차 지정(FR-12). `ordinals`는 통산 회차 번호이고, `fromOrdinal`은
 * 「N화 이후」다 — 그 회차부터 아직 목록에 없는 회차까지 전부 자막으로 만든다(`null`이면 없음).
 */
export const subtitleBasisSchema = z.object({
  ordinals: z.array(z.number().int()),
  fromOrdinal: z.number().int().nullable(),
})

export type SubtitleBasis = z.infer<typeof subtitleBasisSchema>

/**
 * 등록·갱신 요청 본문. 두 경로가 같은 모양이다 — 계약이 전체 덮어쓰기라 등록과 재등록이 같은
 * 표면이다(ARCH §5).
 *
 * **작품 제목 필드가 없다**(PRD NFR-4). 등록자 이름도 없다 — 서버가 세션에서 꺼낸다.
 *
 * 자막 보충·회차 지정은 **늘 싣는다** — 생략은 «저장값 유지»라 화면 값과 저장값이 갈릴 수 있다(D-11).
 */
export const animeRegistrationRequestSchema = z.object({
  wikiEntrypoint: z.string(),
  anilistMediaIds: z.array(anilistMediaIdSchema),
  tmdbSeriesId: z.number().int().positive(),
  blockSelection: z.array(blockKindSchema),
  musicSource: musicSourceSchema,
  sourceToggles: sourceTogglesSchema,
  useSubtitle: z.boolean(),
  subtitleBasis: subtitleBasisSchema,
})

export type AnimeRegistrationRequest = z.infer<
  typeof animeRegistrationRequestSchema
>

/**
 * 등록·갱신 응답.
 *
 * `registrationPersisted: false`는 오류가 아니라 **정상 상태**다 — 작품은 만들어졌고 등록
 * 설정만 안 실린 것이라, 화면은 그것을 미완성 등록으로 그리고 재시도 경로를 준다(ARCH §6 D-2).
 */
export const animeRegistrationResponseSchema = z.object({
  animeId: z.number().int().positive(),
  registrationPersisted: z.boolean(),
})

export type AnimeRegistrationResponse = z.infer<
  typeof animeRegistrationResponseSchema
>

/** 커버 업로드 응답 — 저장은 키, 응답은 완성 URL이다(ARCH §6 D-5). */
export const coverUploadResponseSchema = z.object({
  animeId: z.number().int().positive(),
  coverAssetUrl: z.string(),
})

export type CoverUploadResponse = z.infer<typeof coverUploadResponseSchema>

/**
 * TMDB 포스터 한 장(SPEC-FDH-135-cover §3) — 언어 표기 없는 시리즈 포스터다. 주소 둘은
 * `image.tmdb.org`의 원본·w342다.
 */
export const tmdbPosterSchema = z.object({
  filePath: z.string(),
  width: z.number().int().nonnegative(),
  height: z.number().int().nonnegative(),
  imageUrl: z.string(),
  thumbnailUrl: z.string(),
})

/** 순서가 곧 계약이다 — 대표 포스터가 첫 자리이고, 첫 장이 기본 커버의 원본이다(SD-4). */
export const tmdbPostersSchema = z.object({
  posters: z.array(tmdbPosterSchema),
})

export type TmdbPoster = z.infer<typeof tmdbPosterSchema>
export type TmdbPosters = z.infer<typeof tmdbPostersSchema>

/**
 * 편집 프리필 — 이 스토리가 만들지 않는 엔드포인트의 응답이다(소유는 ARCH-FDH-137 §5,
 * 구현은 FDH-159).
 *
 * 그쪽 응답이 이 폼이 쓰는 것보다 넓어서 **필요한 항목만 읽고 나머지는 통과시킨다** —
 * 그래야 소유자가 필드를 더해도 이 화면이 깨지지 않는다.
 */
export const registrationPrefillSchema = z.looseObject({
  wikiEntrypoint: z.string().nullable(),
  anilistMediaIds: z.array(anilistMediaIdSchema),
  tmdbSeriesId: z.number().int().positive().nullable(),
  blockSelection: z.array(z.string()),
  musicSource: z.string(),
  sourceToggles: z.looseObject({
    subs: z.boolean().optional(),
    anilistImage: z.boolean().optional(),
  }),
  useSubtitle: z.boolean().optional(),
  subtitleBasis: subtitleBasisSchema.optional(),
})

export type RegistrationPrefill = z.infer<typeof registrationPrefillSchema>

/**
 * 회차 하나의 줄거리 원천(ARCH §5 `GET …/plot-basis`). `wiki`·`subtitle`은 수집 때 정해진 원천이라
 * 바꿀 수 없고, `pending`은 아직 수집 전이라 지정(`subtitleBasis`)이 처음 수집할 때 적용된다.
 */
export const plotBasisEpisodeSchema = z.object({
  episodeOrdinal: z.number().int().positive(),
  state: z.enum(['wiki', 'subtitle', 'pending']),
  /** 판정 사유 그대로 — `thin_wiki_plot`이면 위키 줄거리가 기준 미만이었다. 판정이 없으면 `null`. */
  reason: z.string().nullable(),
  wikiEnglishChars: z.number().int().nonnegative().nullable(),
})

/** 회차 목록·개요 카드·잡 실행 카드가 함께 쓰는 응답(D-13). 회차는 통산 번호 오름차순 전량이다. */
export const plotBasisSchema = z.object({
  useSubtitle: z.boolean(),
  subtitleBasis: subtitleBasisSchema,
  episodes: z.array(plotBasisEpisodeSchema),
})

export type PlotBasisEpisode = z.infer<typeof plotBasisEpisodeSchema>
export type PlotBasis = z.infer<typeof plotBasisSchema>

/**
 * 작품 관리 목록 한 묶음(ARCH-FDH-135 §5 · SPEC-FDH-135-list-api §3).
 *
 * `nextCursor`가 `null`이면 마지막 묶음이다. 사유는 계약이 셋으로 닫았지만 문자열로 받는다 —
 * 모르는 사유가 와도 화면은 원문 슬러그로 산다(`describeIncompleteReason`).
 */
export const animeManagePageSchema = z.object({
  items: z.array(
    z.object({
      animeId: z.number().int().positive(),
      displayTitle: z.string().min(1),
      incompleteReasons: z.array(z.string()),
      withdrawn: z.boolean(),
    }),
  ),
  nextCursor: z.number().int().positive().nullable(),
})

export type AnimeManagePage = z.infer<typeof animeManagePageSchema>

/**
 * 후보 하나.
 *
 * **비는 값을 그대로 받는다**(FDH-172 §3.2) — 방영 중 작품은 회차 수가, 미방영작은 매체 종류가
 * 실제로 비어 온다. `0`이나 빈 문자열로 접으면 «0화»와 «회차 수를 모른다»가 같은 값이 된다.
 */
export const externalCandidateSchema = z.object({
  providerId: z.number().int().positive(),
  title: z.string().nullable(),
  year: z.number().int().nullable(),
  format: z.string().nullable(),
  episodeCount: z.number().int().nullable(),
  isLiveAction: z.boolean(),
  /** 이 식별자를 이미 쓰는 작품. 겹치지 않으면 `null`이다(ARCH §6 D-3). */
  conflict: z.object({ animeId: z.number().int().positive() }).nullable(),
})

export type ExternalCandidate = z.infer<typeof externalCandidateSchema>

/**
 * 공급자 하나의 결과 블록.
 *
 * `status`가 두 값뿐인 것이 이 계약의 요점이다 — **«후보 0건»은 `ok` + 빈 목록**이고 조회
 * 실패와 다른 상태다(PRD US-2.3).
 */
export const candidateBlockSchema = z.object({
  status: z.enum(['ok', 'failed']),
  candidates: z.array(externalCandidateSchema),
})

export type CandidateBlock = z.infer<typeof candidateBlockSchema>

/** 두 공급자 블록은 서로 독립이다 — 한쪽 실패가 다른 쪽을 비우지 않는다(PRD NFR-1). */
export const externalAnimeCandidatesSchema = z.object({
  anilist: candidateBlockSchema,
  tmdb: candidateBlockSchema,
})

export type ExternalAnimeCandidates = z.infer<
  typeof externalAnimeCandidatesSchema
>

/**
 * 고른 식별자로 불러온 작품 제목(SPEC-FDH-135-lookup §3.6). 안 보낸 식별자의 블록은 `null`이다.
 *
 * **«값 없음»과 «조회 실패»는 다른 상태다** — 공급자가 답했는데 그 언어 제목이 없으면 `ok` +
 * `null`이고 화면은 빈 칸으로 둔다. 실패면 «다시 불러오기»를 보인다.
 */
export const externalAnimeTitlesSchema = z.object({
  anilist: z
    .object({
      status: z.enum(['ok', 'failed']),
      titleEn: z.string().nullable(),
    })
    .nullable(),
  tmdb: z
    .object({
      status: z.enum(['ok', 'failed']),
      titleKo: z.string().nullable(),
    })
    .nullable(),
})

export type ExternalAnimeTitles = z.infer<typeof externalAnimeTitlesSchema>

/**
 * 편집 화면 표시 정보(SPEC-FDH-135-anime-write §3.4) — 운영 DB 제목·커버와 파이프라인이 수집한 영어
 * 제목. **갈림은 서버가 판정한다** — 화면이 두 값을 비교하면 규칙이 두 벌이 된다.
 */
export const animePresentationSchema = z.object({
  animeId: z.number().int().positive(),
  titleKo: z.string().nullable(),
  titleEn: z.string().nullable(),
  collectedTitleEn: z.string().nullable(),
  titleEnDiverged: z.boolean(),
  coverAssetUrl: z.string().nullable(),
})

export type AnimePresentation = z.infer<typeof animePresentationSchema>

/** 작품 제목 저장 요청 — `null`이나 빈 값인 언어는 서버가 손대지 않는다. */
export interface AnimeTitlesInput {
  titleKo: string | null
  titleEn: string | null
}

/**
 * 아래부터는 작품 대시보드 조회(목록·검색) 응답 스키마다 — 등록 계약과는 다른 엔드포인트의
 * 응답이라 같은 도메인 모듈에 두면서도 구획을 나눠 둔다.
 */

/** 파이프라인이 정의하는 잡 상태 5종. 화면은 이 값을 배지로 그리기만 한다. */
export const jobStatusSchema = z.enum([
  'queued',
  'running',
  'succeeded',
  'failed',
  'canceled',
])

export type JobStatus = z.infer<typeof jobStatusSchema>

/** 발주 이력 전체를 합친 회차 범위. 이력이 없는 작품은 null이다. */
export const episodeRangeSchema = z.object({
  start: z.number().int().positive(),
  end: z.number().int().positive(),
})

/**
 * 한 시즌의 회차 수 (SPEC-FDH-338 §1).
 * 등록 = 회차 축의 회차(수집 전 포함) · 생성 = 활성 판이 있는 회차 · 게시 = 지금 게시 중인 판이 있는
 * 회차 · 숨김 = 숨긴 뒤 다시 게시하지 않은 뷰가 있는 회차.
 */
export const episodeSeasonCountSchema = z.object({
  season: z.number().int().positive().nullable(),
  registeredCount: z.number().int().positive(),
  generatedCount: z.number().int().nonnegative(),
  publishedCount: z.number().int().nonnegative(),
  hiddenCount: z.number().int().nonnegative(),
})

export type EpisodeSeasonCount = z.infer<typeof episodeSeasonCountSchema>

/** 마지막 검수 — 파이프라인이 아닌 사람이 일으킨 가장 최근 상태 전이. */
export const lastReviewSchema = z.object({
  actorName: z.string().min(1),
  occurredAt: z.string(),
})

/** 작품 워크스페이스 목록의 행. 표시명은 서버가 조립해 내린 값을 그대로 쓴다. */
export const animeWorkspaceRowSchema = z.object({
  animeId: z.number().int().positive(),
  displayTitle: z.string().min(1),
  latestJobStatus: jobStatusSchema.nullable(),
  jobCount: z.number().int().nonnegative(),
  requestedRange: episodeRangeSchema.nullable(),
  pendingReviewViewCount: z.number().int().nonnegative(),
  isWithdrawn: z.boolean(),
  /** 시즌별 회차 수(시즌 오름차순). 빈 배열이면 회차 축이 없다 — 잡을 한 번도 돌리지 않은 작품. */
  episodeSeasons: z.array(episodeSeasonCountSchema),
  /** 사람이 마지막으로 뷰 상태를 바꾼 기록. 없으면 null이다. */
  lastReview: lastReviewSchema.nullable(),
})

/** 평면 페이징 응답 — `page`는 1부터 센다. */
export const animeWorkspacePageSchema = z.object({
  items: z.array(animeWorkspaceRowSchema),
  page: z.number().int().positive(),
  size: z.number().int().positive(),
  totalCount: z.number().int().nonnegative(),
})

/** 검색 제안 한 건. `isOpened`는 큐레이션 화면과 공유하는 필드라 대시보드는 그리지 않는다. */
export const animeSearchItemSchema = z.object({
  animeId: z.number().int().positive(),
  displayTitle: z.string().min(1),
  isOpened: z.boolean(),
  /**
   * 커버 완성 URL — 큐레이션 작품 추가가 고르는 순간 포스터를 그린다. 이 칸을 싣기 전 서버도 받도록
   * 없으면 null로 읽는다(배포 순서에 묶이지 않게).
   */
  coverUrl: z
    .string()
    .nullish()
    .transform((value) => value ?? null),
})

/** 검색 응답은 제안 배열을 봉투에 담아 내려온다. */
export const animeSearchResultSchema = z.object({
  items: z.array(animeSearchItemSchema),
})

export type AnimeWorkspaceRow = z.infer<typeof animeWorkspaceRowSchema>
export type AnimeWorkspacePage = z.infer<typeof animeWorkspacePageSchema>
export type AnimeSearchItem = z.infer<typeof animeSearchItemSchema>
export type AnimeSearchResult = z.infer<typeof animeSearchResultSchema>

/**
 * 아래는 작품 워크스페이스 헤더 조회(`GET /v1/anime/{animeId}`)의 응답 스키마다 —
 * 대시보드·등록과 또 다른 엔드포인트라 구획을 나눠 둔다.
 */

/**
 * 헤더 조회 응답 — 계약 뷰 대표 행의 식별자와 제목 4축 전량이다(ARCH-FDH-134 §5 · LD-9).
 *
 * **표시 대상은 `titleKo` 하나뿐**이고(SD-6 · FR-9) 나머지 3축은 계약을 코드에 남기려고 적는다 —
 * 받는 것과 쓰는 것은 다르다. 로마자·영문·원제가 실려 와도 제목 폴백에 쓰지 않는다(SD-10).
 *
 * 기본 `z.object`라 **초과 필드는 무시하고 통과**한다. BE가 응답을 가산 확장해도 화면이 깨지지
 * 않는다(가산은 비파괴적 — ARCH-FDH-134 §5 5항). 확장 주체는 BE이고, 뷰가 넓어지는 것만으로는
 * 응답이 넓어지지 않는다.
 *
 * `animeId` 상한 `Number.MAX_SAFE_INTEGER`는 Zod 4의 `.int()`가 이미 진다 —
 * 안전 정수 판정이라 그보다 큰 수는 통과하지 못한다.
 */
export const animeHeaderSchema = z.object({
  animeId: z.number().int().positive(),
  titleKo: z.string().nullable(),
  titleNative: z.string().nullable(),
  titleRomaji: z.string().nullable(),
  titleEnglish: z.string().nullable(),
})

export type AnimeHeader = z.infer<typeof animeHeaderSchema>
