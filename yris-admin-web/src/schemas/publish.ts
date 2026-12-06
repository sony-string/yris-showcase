import { z } from 'zod'
import { blockTypeSchema } from './block-layout'

/**
 * 작품 게시 응답 스키마 (계약 정본은 ARCH-FDH-146 §5.1 · 산식은 SPEC-FDH-146-publish-be §3.2).
 *
 * **값이 없는 필드는 생략이 아니라 `null`이다** — 전부 `.nullable()`로 받고 `.optional()`을
 * 쓰지 않는다. `optional`로 받으면 서버가 필드를 통째로 빠뜨려도 통과해, 계약이 깨진 것을
 * 화면이 못 본다(SPEC §5.1 3~4항).
 *
 * 타입은 여기서만 만든다 — 응답 모양의 `interface`를 따로 선언하지 않는다(`conventions.md` §3).
 */

/** 어휘를 두 벌로 만들지 않는다 — 블록 10종은 노출 설정 슬라이스가 세운 것을 그대로 쓴다. */
export { blockTypeSchema, BLOCK_TYPES } from './block-layout'
export type { BlockType } from './block-layout'

/** 뷰 콘텐츠의 언어 축. 화면 표시 언어가 아니다(SPEC §5.3). */
export const publishLangSchema = z.enum(['ko', 'en'])

export type PublishLang = z.infer<typeof publishLangSchema>

/**
 * 검수 상태 2종.
 *
 * 표에 서는 것은 이 둘뿐이다 — `draft`·`validated`·`hidden`은 이 화면 것이 아니다(SD-9).
 * 화면은 이 값을 **한글로 옮기지 않고 계약값 그대로** 적는다. 검수 상태 머신의 어휘라
 * 옮기는 순간 블록 뷰 탭과 어긋난다(SPEC §2 표 5항).
 */
export const reviewStatusSchema = z.enum(['approved', 'published'])

export type ReviewStatus = z.infer<typeof reviewStatusSchema>

/** 공개 상태 2종. 작품 축·회차 축이 같은 어휘를 쓴다. */
export const visibilityStatusSchema = z.enum(['opened', 'closed'])

export type VisibilityStatus = z.infer<typeof visibilityStatusSchema>

/** 게시 실행 실패 3종 (SPEC-FDH-146-publish-be §3.4). 원인 판정은 서버가 하지 않는다. */
export const publishFailureReasonSchema = z.enum([
  'upload-failed',
  'marking-rejected',
  'ceiling-upload-failed',
])

export type PublishFailureReason = z.infer<typeof publishFailureReasonSchema>

/**
 * 표 한 줄.
 *
 * `currentPublished`는 «지금 사용자에게 나가고 있는 판»이고 `v_review_queue.version`(활성 판)이
 * 아니다. 한 번도 나간 적 없는 블록은 `null`이라 화면이 `—`로 둔다(US-6.2).
 */
export const publishRowSchema = z.object({
  blockType: blockTypeSchema,
  status: reviewStatusSchema,
  /** 격리를 뺀 신호 5종 중 참인 수. 0이면 화면이 pill을 그리지 않는다. */
  signalCount: z.number().int().nonnegative(),
  currentPublished: z
    .object({
      version: z.number().int().positive(),
      publishedAt: z.iso.datetime(),
    })
    .nullable(),
})

export type PublishRow = z.infer<typeof publishRowSchema>

/** 업로드 대상 한 줄. `viewKey`는 콜론 4튜플이고 **화면이 쪼개지 않는다**(SPEC §5.1 9항). */
export const pendingItemSchema = z.object({
  viewKey: z.string(),
  version: z.number().int().positive(),
})

export type PendingItem = z.infer<typeof pendingItemSchema>

/**
 * 게시 축 1벌.
 *
 * **언어 축이 셋으로 갈린다** — `rows`·`pendingItems`는 선택 언어, 지표 3종과
 * `excludedIsolated`는 양 언어 합산이다(형제 SPEC §2 8항). 화면이 그 차이를 표기로 드러내지
 * 않으면 「대기 6인데 목록은 3건」이 결함으로 읽힌다.
 */
export const publishAxisSchema = z.object({
  meta: z.object({
    /** `null` = 한 번도 올린 적 없음. 그 자체가 블록 게시 차단의 근거다(FR-8). */
    publishedAt: z.iso.datetime().nullable(),
    loadedEpisodeCount: z.number().int().nonnegative(),
  }),
  boundary: z.object({
    selected: z.number().int().positive().nullable(),
    /** **적재된** 최대 통산 회차다 — `anime.total_episodes`가 아니다. 행 0건이면 `null`. */
    max: z.number().int().positive().nullable(),
    episodeId: z.number().int().positive().nullable(),
  }),
  episodeVisibility: visibilityStatusSchema.nullable(),
  metrics: z.object({
    generatedViews: z.number().int().nonnegative(),
    published: z.number().int().nonnegative(),
    pending: z.number().int().nonnegative(),
  }),
  rows: z.array(publishRowSchema),
  pendingItems: z.array(pendingItemSchema),
  excludedIsolated: z.object({
    count: z.number().int().nonnegative(),
    reasons: z.array(z.string()),
  }),
})

export type PublishAxis = z.infer<typeof publishAxisSchema>

/** 메타 게시 결과 — 증가분 3종이 전부 0이어도 시각은 갱신된다(형제 SPEC §2 메타 20항). */
export const metaPublishResultSchema = z.object({
  metaPublishedAt: z.iso.datetime(),
  addedSeasonCount: z.number().int().nonnegative(),
  addedEpisodeCount: z.number().int().nonnegative(),
  addedTranslationCount: z.number().int().nonnegative(),
})

export type MetaPublishResult = z.infer<typeof metaPublishResultSchema>

/**
 * 블록 게시 결과.
 *
 * ⚠ **부분 실패도 200이다**(SD-4) — 성공·실패를 가르는 것은 상태 코드가 아니라 `failed[]`의
 * 길이다. `publishedCeiling`이 `null`이면 상한 반영이 실패한 것이고, 그때 화면은 성공 문구에
 * 숫자를 지어내지 않는다.
 */
export const boundaryPublishResultSchema = z.object({
  /**
   * 올라가고 마킹까지 끝난 뷰 키 — **뷰 키 문자열의 배열이다**(`BlockPublishResponse`의
   * `List<String> published`). `failed[]`가 `{viewKey, reason}` 객체라 대칭을 기대하기 쉽지만
   * 그쪽은 사유를 함께 실어야 해서 객체이고, 이쪽은 실을 것이 키뿐이라 문자열이다.
   *
   * ⚠ 여기서 모양이 틀리면 **게시는 전부 성공한 뒤 브라우저에서 파싱이 터진다** — 래퍼가 모든
   * 응답에 `parse()`를 태우므로 `ZodError`가 나고, 그것은 `ApiError`가 아니라 슬러그 표를 못
   * 타고 폴백 문구로 떨어진다. 게다가 `onSuccess`를 안 타 재조회도 안 돌아 화면만 낡는다.
   */
  published: z.array(z.string()),
  failed: z.array(
    z.object({
      viewKey: z.string(),
      reason: publishFailureReasonSchema,
    }),
  ),
  publishedCeiling: z.number().int().positive().nullable(),
})

export type BoundaryPublishResult = z.infer<typeof boundaryPublishResultSchema>

/**
 * 판 대조 응답 (읽기 전용 · SD-8).
 *
 * 왼쪽이 현재 게시본, 오른쪽이 내보낼 활성 판이다. 한 번도 나간 적 없으면 왼쪽이 `null`이다.
 * `payload`는 **가공 없이 그대로 그린다** — 요약·자르기를 하지 않는다(`C-1` · NFR-4).
 */
const comparisonPayloadSchema = z.record(z.string(), z.unknown())

export const publishComparisonSchema = z.object({
  blockType: blockTypeSchema,
  current: z
    .object({
      version: z.number().int().positive(),
      publishedAt: z.iso.datetime(),
      payload: comparisonPayloadSchema,
    })
    .nullable(),
  active: z.object({
    version: z.number().int().positive(),
    payload: comparisonPayloadSchema,
  }),
})

export type PublishComparison = z.infer<typeof publishComparisonSchema>

/**
 * 목록 강조 2종. 값이 없으면 강조가 꺼진 것이다 — 「없음」을 세 번째 어휘로 두지 않고 `null`로 싣는다.
 * NEW와 UPDATE는 한 칸이라 동시에 켜지지 않는다.
 */
export const listBadgeSchema = z.enum(['new', 'update'])

export type ListBadge = z.infer<typeof listBadgeSchema>

/** 공개 축 1벌 — 사라질 게시본 수는 경계가 아니라 **작품 전체** `published` 수다(ARCH §4.1). */
export const animeVisibilitySchema = z.object({
  status: visibilityStatusSchema,
  publishedViewCount: z.number().int().nonnegative(),
  /**
   * ⚠ 이 파일에서 유일하게 **생략도 받는다**(`nullish`). 이 칸을 모르는 옛 어드민 서버가 키를
   * 통째로 빼도 화면이 깨지지 않고 「없음」으로 서야, 웹과 서버를 어느 순서로 배포해도 된다.
   */
  listBadge: listBadgeSchema.nullish(),
})

export type AnimeVisibility = z.infer<typeof animeVisibilitySchema>

/** 목록 강조 저장 응답 — 서버가 저장한 값을 돌려준다. 화면은 이 값 대신 재조회로 다시 읽는다. */
export const listBadgeResultSchema = z.object({
  listBadge: listBadgeSchema.nullable(),
})

/**
 * 작품 공개 거절(409 `anime-title-missing`)의 확장 필드 — 비어 있는 작품 제목 언어(SPEC-FDH-146-publish-web §5.1 10항).
 * 실패를 그리는 자리에서만 읽으므로 `safeParse`로 좁히고, 깨졌으면 언어 없는 문구로 접는다.
 */
export const missingLanguagesSchema = z.array(z.enum(['ko', 'en'])).min(1)

/**
 * 회차 목록 한 줄 — **publish 전용 7필드**다.
 *
 * FDH-145의 `adminEpisodeRowSchema`(6필드)를 고치지 않는다. 그 파일의 소유가 그 스토리이고,
 * 이 화면이 쓰는 축(공개 상태)과 그 화면이 쓰는 축(구성 예외)이 다르다(SPEC §5.1 8-1항).
 * **대가는 같은 엔드포인트의 스키마가 2벌이 되는 것**이고, 어긋나면 `parse`가 던진다(§8 12~13항).
 */
export const publishEpisodeRowSchema = z.object({
  episodeId: z.number().int().positive(),
  /** 이 화면의 회차 축은 통산이다 — 시즌 번호·시즌 내 번호는 받되 그리지 않는다. */
  absoluteNumber: z.number().int().positive(),
  seasonNumber: z.number().int().positive(),
  episodeNumber: z.number().int().positive(),
  title: z.string().nullable(),
  overridden: z.boolean(),
  publishStatus: visibilityStatusSchema,
})

export type PublishEpisodeRow = z.infer<typeof publishEpisodeRowSchema>

/** 어드민 목록 공용 봉투. **페이지는 1부터 센다.** */
export const publishEpisodePageSchema = z.object({
  items: z.array(publishEpisodeRowSchema),
  page: z.number().int().positive(),
  size: z.number().int().positive(),
  totalCount: z.number().int().nonnegative(),
})

export type PublishEpisodePage = z.infer<typeof publishEpisodePageSchema>
