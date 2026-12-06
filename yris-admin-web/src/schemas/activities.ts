import { z } from 'zod'

/**
 * 활동 기록 — 명령 기록 조회의 스키마 (계약 정본은 ARCH-FDH-144 §5 · SPEC-FDH-144-commands §3).
 *
 * **`commandType`·`activityState`는 `z.string()`으로 받는다** — 어휘의 소유자가 파이프라인이라 값이
 * 늘 수 있고, 닫힌 열거로 받으면 그 순간 목록 전체가 파싱에서 죽는다. 화면은 아는 값만 한국어로 바꾸고
 * 나머지는 원값을 그대로 그린다(ARCH §5).
 *
 * **JSONB 세 칸은 객체 그대로 온다** — 서버가 문자열이 아니라 JSON 값으로 싣는다. 키 구성이 유형마다
 * 달라 `z.record`로 받고, 값의 해석은 요약 규칙(`value-summary.ts`)과 펼침이 한다.
 *
 * 기본 `z.object`라 초과 필드는 무시하고 통과한다 — BE가 응답을 가산 확장해도 화면이 깨지지 않는다.
 */

/** 유형마다 형태가 다른 JSON 객체 — 대상 키·전 값·후 값. */
const jsonObjectSchema = z.record(z.string(), z.unknown())

/** 명령 한 줄 — `v_admin_activity` 컬럼 16종 그대로에 서버가 조립한 `targetLabel` 하나. */
export const commandRowSchema = z.object({
  commandId: z.string().min(1),
  animeId: z.number().int().positive(),
  commandType: z.string().min(1),
  targetKey: jsonObjectSchema,
  /** 후 값. 고칠 값이 없는 유형(재생성·내림 등)은 `null`이다. */
  correction: jsonObjectSchema.nullable(),
  /** 전 값 스냅샷 — 감사 전용. 대상 행이 없던 유형은 `null`이다. */
  prior: jsonObjectSchema.nullable(),
  /** 재생성형 수리 지침. 블록 재생성·재번역에서만 값이 선다. */
  instruction: z.string().nullable(),
  reason: z.string().nullable(),
  actorName: z.string(),
  createdAt: z.string().min(1),
  fulfilled: z.boolean(),
  fulfilledAt: z.string().nullable(),
  canceledAt: z.string().nullable(),
  canceledBy: z.string().nullable(),
  cancelReason: z.string().nullable(),
  /** 산출 상태(`open`·`fulfilled`·`canceled`) — 모르는 값도 행을 죽이지 않는다. */
  activityState: z.string().min(1),
  /** 사람이 읽는 대상 한 줄 — 서버가 조립하므로 화면은 문장 틀을 갖지 않는다. */
  targetLabel: z.string(),
})

/** 작품 전체 기준 요약 셋 — 필터를 보지 않는다. 서브 탭 이름 옆 건수의 원천이다. */
export const commandSummarySchema = z.object({
  totalCount: z.number().int().nonnegative(),
  openCount: z.number().int().nonnegative(),
  canceledCount: z.number().int().nonnegative(),
})

/** 한 페이지 — 공용 페이지 봉투 옆에 요약을 둔다. 봉투의 `totalCount`는 **필터 결과** 건수다. */
export const commandPageSchema = z.object({
  page: z.object({
    items: z.array(commandRowSchema),
    page: z.number().int().positive(),
    size: z.number().int().positive(),
    totalCount: z.number().int().nonnegative(),
  }),
  summary: commandSummarySchema,
})

/**
 * 상태 전이 한 줄 — `v_view_transition` 컬럼 12종 그대로. 서버가 더하는 필드는 없다
 * (SPEC-FDH-144-transitions §3). 열거성 4칸(`blockType`·`fromStatus`·`toStatus`·`cause`)은
 * 문자열로 받는다 — 어휘의 소유자가 파이프라인이다.
 */
export const transitionRowSchema = z.object({
  transitionId: z.number().int().positive(),
  animeId: z.number().int().positive(),
  boundaryN: z.number().int(),
  lang: z.string().min(1),
  blockType: z.string().min(1),
  version: z.number().int(),
  /** 그 판의 첫 상태 전이면 `null` — 전 상태가 없다. */
  fromStatus: z.string().nullable(),
  toStatus: z.string().min(1),
  /** 사람 이름이거나 `pipeline`이다. */
  actor: z.string().min(1),
  cause: z.string().min(1),
  reason: z.string().nullable(),
  occurredAt: z.string().min(1),
})

export const transitionPageSchema = z.object({
  page: z.object({
    items: z.array(transitionRowSchema),
    page: z.number().int().positive(),
    size: z.number().int().positive(),
    totalCount: z.number().int().nonnegative(),
  }),
  /** 작품 전체 전이 건수 — 필터를 보지 않는다. 서브 탭 건수의 원천이다. */
  summary: z.object({ totalCount: z.number().int().nonnegative() }),
})

export type CommandRow = z.infer<typeof commandRowSchema>
export type CommandSummary = z.infer<typeof commandSummarySchema>
export type CommandPage = z.infer<typeof commandPageSchema>
export type TransitionRow = z.infer<typeof transitionRowSchema>
export type TransitionPage = z.infer<typeof transitionPageSchema>
