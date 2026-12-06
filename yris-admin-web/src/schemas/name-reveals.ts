import { z } from 'zod'

/**
 * 공개 회차(이름 공개 시점) 조회·쓰기의 스키마.
 *
 * 종류·역할·출처·근거·방향·변경 종류처럼 **계약이 값을 늘릴 수 있는 자리는 `z.string()`으로 받는다** —
 * 모르는 값이 와도 화면이 죽지 않고 받은 글자를 그대로 그린다. 요청 쪽은 화면이 보내는 값이라 타입으로
 * 좁힌다.
 */

const positiveInt = z.number().int().positive()
const nonNegativeInt = z.number().int().nonnegative()
/** 공개 회차 — null은 끝까지 가림(미정)이다. */
const revealStartSchema = positiveInt.nullable()

/** 목록 한 줄 = 이름 묶음 하나. 서버가 묶고 정렬해 내린 순서 그대로 그린다. */
export const revealGroupSummarySchema = z.object({
  /** 경로에 싣는 묶음 참조(base64url) — 묶음 키에 `/`·공백이 들 수 있어 키를 그대로 싣지 않는다. */
  groupRef: z.string().min(1),
  groupKey: z.string(),
  kind: z.string(),
  nameKo: z.string().nullable(),
  nameEn: z.string().nullable(),
  surfaceCount: nonNegativeInt,
  maskedCount: nonNegativeInt,
  firstAppearance: positiveInt.nullable(),
  revealStart: revealStartSchema,
  revealUniform: z.boolean(),
  laterThanFirst: z.boolean(),
  pinned: z.boolean(),
  lastHumanActor: z.string().nullable(),
  lastHumanAt: z.string().nullable(),
  recheck: z.boolean(),
  /** 새 표기가 붙어 직접 고친 값이 풀린 묶음의 안내 재료. `releasedRevealStart` null은 끝까지 가림이다. */
  recheckNote: z
    .object({
      surfaces: z.array(z.string()),
      releasedRevealStart: revealStartSchema,
    })
    .nullable(),
  maskPending: z.boolean(),
})

export const revealPageSchema = z.object({
  page: z.object({
    items: z.array(revealGroupSummarySchema),
    page: positiveInt,
    size: positiveInt,
    totalCount: nonNegativeInt,
  }),
  /** 종류 칩의 두 수 — 검색어를 따른다. */
  kindCounts: z.object({
    person: nonNegativeInt,
    abilityBattle: nonNegativeInt,
  }),
})

/** 상세의 정책 줄 하나. 409 `reveal-conflict`의 `rows`도 같은 모양이다. */
export const revealRowSchema = z.object({
  nameKey: z.string().min(1),
  /** 줄의 종류 — 한 묶음에 인물·능력 줄이 섞일 수 있다. 없으면(옛 응답) 묶음 종류로 읽는다. */
  kind: z.string().nullable().default(null),
  role: z.string(),
  source: z.string(),
  surfaces: z.array(z.string()),
  displayKo: z.string().nullable(),
  revealStart: revealStartSchema,
  /** 지금 값의 근거 — 저장 요청의 `seenBasis`로 그대로 돌려보낸다. */
  basis: z.string().nullable(),
  pinned: z.boolean(),
  lastHumanActor: z.string().nullable(),
  lastHumanAt: z.string().nullable(),
  recheck: z.boolean(),
  recheckSurfaces: z.array(z.string()),
  recheckReleasedRevealStart: revealStartSchema,
  maskedCount: nonNegativeInt,
  maskPending: z.boolean(),
})

export const revealGroupSchema = z.object({
  groupRef: z.string().min(1),
  groupKey: z.string(),
  kind: z.string(),
  nameKo: z.string().nullable(),
  nameEn: z.string().nullable(),
  firstAppearance: positiveInt.nullable(),
  /** 회차 고르기의 상한. 물질화된 뷰가 아직 없으면 null이다. */
  lastBoundary: positiveInt.nullable(),
  rows: z.array(revealRowSchema),
})

/** 409 `reveal-conflict`의 확장 속성 — 모양이 어긋나면 화면은 상세를 다시 읽는다. */
export const revealConflictRowsSchema = z.array(revealRowSchema)

/** 미리보기·저장·되돌리기가 같은 모양으로 돌려준다. */
export const revealResultSchema = z.object({
  rows: z.array(
    z.object({
      nameKey: z.string(),
      before: revealStartSchema,
      after: revealStartSchema,
      /** `unmask` 앞당김 · `mask` 늦춤 · `none` 그대로. */
      direction: z.string(),
      rangeFrom: positiveInt.nullable(),
      rangeTo: positiveInt.nullable(),
    }),
  ),
  views: z.object({
    total: nonNegativeInt,
    approved: nonNegativeInt,
    published: nonNegativeInt,
    hidden: nonNegativeInt,
    other: nonNegativeInt,
    /** 사람이 고친 뷰 — 저장 안내의 「다시 볼 뷰」 수다. */
    adminEdited: nonNegativeInt,
    mask: nonNegativeInt,
    unmask: nonNegativeInt,
  }),
  changeIds: z.array(z.number().int()),
})

/** 활동 기록의 공개 회차 변경 한 줄. `actor`는 계정 id이거나 `pipeline`이다. */
export const revealActivityRowSchema = z.object({
  changeId: z.number().int(),
  nameKey: z.string(),
  groupKey: z.string(),
  kind: z.string(),
  surface: z.string().nullable(),
  /** `save` · `revert` · `pin_released`. */
  changeKind: z.string(),
  before: revealStartSchema,
  after: revealStartSchema,
  beforeBasis: z.string().nullable(),
  afterBasis: z.string().nullable(),
  addedSurfaces: z.array(z.string()),
  actor: z.string(),
  reason: z.string().nullable(),
  jobId: z.string().nullable(),
  createdAt: z.string(),
})

export const revealActivityPageSchema = z.object({
  page: z.object({
    items: z.array(revealActivityRowSchema),
    page: positiveInt,
    size: positiveInt,
    totalCount: nonNegativeInt,
  }),
})

/** 저장·미리보기 요청의 줄 — 묶음 줄 전부를 싣고, 바꿀 줄만 `change`가 참이다. */
export interface RevealSaveRow {
  nameKey: string
  seenRevealStart: number | null
  seenBasis: string | null
  change: boolean
  revealStart: number | null
}

/** 되돌리기 요청의 줄 — 고정 줄만 `revert`가 참이다. */
export interface RevealRevertRow {
  nameKey: string
  seenRevealStart: number | null
  seenBasis: string | null
  revert: boolean
}

export type RevealKind = 'person' | 'ability-battle'
export type RevealGroupSummary = z.infer<typeof revealGroupSummarySchema>
export type RevealPage = z.infer<typeof revealPageSchema>
export type RevealRow = z.infer<typeof revealRowSchema>
export type RevealGroup = z.infer<typeof revealGroupSchema>
export type RevealResult = z.infer<typeof revealResultSchema>
export type RevealActivityRow = z.infer<typeof revealActivityRowSchema>
export type RevealActivityPage = z.infer<typeof revealActivityPageSchema>
