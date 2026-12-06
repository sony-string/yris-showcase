import { z } from 'zod'

/**
 * 약관·처리방침 버전 관리 계약 (짝: `api/policies.ts` · 정본은 ARCH-FDH-289 §5).
 *
 * 성공 응답은 전부 `strictObject`다 — 서버가 키를 얹거나 빼면 화면 깊은 곳이 아니라 이 parse 에서
 * 바로 터지고, 화면은 그 실패를 「일시 장애」로 보인다(SPEC-FDH-289-admin-fe 케이스 45).
 */

/** 정책 두 종류. 사용자 웹과 같은 값이다(`yris-core-web/src/schemas/policies.ts`). */
export const POLICY_SLUGS = ['privacy-policy', 'terms'] as const

export type PolicySlug = (typeof POLICY_SLUGS)[number]

export function isPolicySlug(value: string): value is PolicySlug {
  return (POLICY_SLUGS as readonly string[]).includes(value)
}

/** 버전 상태 3종 — 서버가 저장하지 않고 그때그때 정해 준다(ARCH §4 상태 표). */
export const POLICY_STATUSES = ['DRAFT', 'ACTIVE', 'SUPERSEDED'] as const

export type PolicyStatus = (typeof POLICY_STATUSES)[number]

/** 버전별 기록의 동작 3종. 삭제는 기록을 남기지 않는다(SD-9). */
export const POLICY_HISTORY_ACTIONS = ['CREATE', 'SAVE', 'PUBLISH'] as const

export type PolicyHistoryAction = (typeof POLICY_HISTORY_ACTIONS)[number]

/**
 * 목록의 버전 한 줄.
 *
 * - `publishedAt`은 작성 중이면 null이다.
 * - `publishedBy`·`lastSavedBy`·`lastSavedAt`은 기록이 없으면 null이다 — SQL로 넣은 버전이
 *   그렇다(PRD US-1.2). 화면은 그 칸에 「—」를 그린다.
 */
export const policyListVersionSchema = z.strictObject({
  version: z.number().int().positive(),
  status: z.enum(POLICY_STATUSES),
  publishedAt: z.string().nullable(),
  publishedBy: z.string().nullable(),
  lastSavedBy: z.string().nullable(),
  lastSavedAt: z.string().nullable(),
})

/**
 * 정책 하나의 버전 목록 — 번호 내림차순, 작성 중 포함.
 *
 * 같은 번호가 두 행(작성 중·시행 중)으로 올 수 있다(admin-be §3.1 잔해). 화면은 둘 다 그린다.
 */
export const policyListItemSchema = z.strictObject({
  slug: z.enum(POLICY_SLUGS),
  versions: z.array(policyListVersionSchema),
})

export const policyListSchema = z.strictObject({
  policies: z.array(policyListItemSchema),
})

export const policyHistoryEntrySchema = z.strictObject({
  action: z.enum(POLICY_HISTORY_ACTIONS),
  actorName: z.string(),
  at: z.string(),
})

/**
 * 버전 하나 — GET·POST·PUT·publish 응답이 모두 이 모양이다.
 *
 * 본문이 비어 있으면 null이다. 서버는 빈 문자열을 null로 바꿔 저장하므로 `""`는 오지 않는다.
 * `history`는 이 버전이 된 작성본의 기록이고 시간순(오름차순)이다.
 */
export const policyVersionSchema = z.strictObject({
  slug: z.enum(POLICY_SLUGS),
  version: z.number().int().positive(),
  status: z.enum(POLICY_STATUSES),
  publishedAt: z.string().nullable(),
  bodyKo: z.string().nullable(),
  bodyEn: z.string().nullable(),
  history: z.array(policyHistoryEntrySchema),
})

/** `PUT` 요청 본문 — 두 언어를 함께 통째로 바꾼다(SD-6). 빈 문자열은 서버가 null로 바꾼다. */
export interface PolicyBodiesInput {
  bodyKo: string
  bodyEn: string
}

export type PolicyListVersion = z.infer<typeof policyListVersionSchema>
export type PolicyListItem = z.infer<typeof policyListItemSchema>
export type PolicyList = z.infer<typeof policyListSchema>
export type PolicyHistoryEntry = z.infer<typeof policyHistoryEntrySchema>
export type PolicyVersion = z.infer<typeof policyVersionSchema>
