import { z } from 'zod'

/**
 * 회차 추론 계약 (ARCH-FDH-112 §5 · SPEC-FDH-112-web §3.2 · 짝: `api/episode-recall.ts`).
 *
 * POST 202와 GET 200은 **같은 스냅샷 하나**다 — 화면은 이 모양 하나만 처리한다. 키 집합은 계약
 * 그대로이고 모르는 키가 오면 파싱을 실패시킨다(`z.strictObject`, C-1): 근거 본문·판정·검색문이
 * 응답에 새어 들어오는 순간 화면이 그것을 반영하지 않고 「연결 확인 중」으로 떨어지는 것이 안전한
 * 쪽이다(케이스 60).
 */

const seq = z.number().int().min(1)

/** 후보 회차 — (시즌, 시즌 내 회차) 번호만. 제목은 계약에 자리가 없다(SD-9). */
export const recallPointSchema = z.strictObject({
  seasonNumber: z.number().int().positive(),
  episodeNumber: z.number().int().positive(),
})

export const recallResultSchema = z.strictObject({
  status: z.enum(['candidates', 'need_more', 'exhausted', 'off_topic']),
  candidates: z.array(recallPointSchema).max(3),
  canSubmit: z.boolean(),
  // 5는 계약 상수다(SD-5) — 대화당 입력 상한.
  turn: z.number().int().min(1).max(5),
})

const jobError = z.strictObject({ code: z.string() })

const lastSchema = z.discriminatedUnion('status', [
  z.strictObject({ seq, status: z.literal('queued') }),
  z.strictObject({ seq, status: z.literal('running') }),
  z.strictObject({
    seq,
    status: z.literal('succeeded'),
    result: recallResultSchema,
  }),
  z.strictObject({ seq, status: z.literal('failed'), error: jobError }),
  z.strictObject({ seq, status: z.literal('timed_out'), error: jobError }),
])

const quotaSchema = z.strictObject({
  remaining: z.number().int().min(0),
  resetsAt: z.iso.datetime().nullable(),
})

export const recallSnapshotSchema = z.strictObject({
  chatId: z.uuid(),
  nextSeq: z.number().int().min(2),
  deadlineAt: z.iso.datetime().nullable(),
  pollAfterMs: z.number().int().min(0),
  last: lastSchema,
  quota: quotaSchema,
})

export const recallQuotaSchema = quotaSchema.extend({
  limit: z.number().int().positive(),
})

/** POST 본문 — `lang`·`animeId`는 대화의 첫 순번이 정하고 이후 같은 값이어야 한다(ARCH §5). */
export const recallMessageRequestSchema = z.strictObject({
  seq,
  animeId: z.number().int().positive(),
  lang: z.enum(['ko', 'en']),
  text: z.string().min(1).max(500),
})

const bubbleSchema = z.union([
  z.strictObject({ role: z.literal('user'), seq, text: z.string() }),
  z.strictObject({ role: z.literal('bot'), seq, result: recallResultSchema }),
  z.strictObject({
    role: z.literal('bot'),
    seq,
    unsupported: z.literal(true),
  }),
])

/**
 * 대화 메모 — 작품별 탭 `sessionStorage` 값(§3.5). 복구 정보 7필드 중 `animeId`는 메모 키이고
 * 나머지는 `chatId`·`uid`·`lang`·`pending`에 있다.
 */
export const recallMemoSchema = z.strictObject({
  chatId: z.uuid(),
  uid: z.string(),
  lang: z.enum(['ko', 'en']),
  nextSeq: seq,
  // 첫 succeeded를 받아 차감된 대화 — 한도 0이어도 이어진다(§2.3 3).
  answered: z.boolean(),
  bubbles: z.array(bubbleSchema),
  pending: z
    .strictObject({ seq, text: z.string(), sentAt: z.iso.datetime() })
    .nullable(),
})

export type RecallPoint = z.infer<typeof recallPointSchema>
export type RecallResult = z.infer<typeof recallResultSchema>
export type RecallSnapshot = z.infer<typeof recallSnapshotSchema>
export type RecallLast = RecallSnapshot['last']
export type RecallQuota = z.infer<typeof recallQuotaSchema>
export type RecallMessageRequest = z.infer<typeof recallMessageRequestSchema>
export type RecallBubble = z.infer<typeof bubbleSchema>
export type RecallMemo = z.infer<typeof recallMemoSchema>
export type RecallPending = NonNullable<RecallMemo['pending']>

/**
 * 오류 슬러그 — HTTP 오류(`type`)와 작업 오류(`last.error.code`) 둘 다(ARCH §5).
 * 문자열 리터럴을 화면 코드에 흩지 않기 위한 단일 정의다.
 */
export const RECALL_ERROR_TYPES = {
  invalidRequest: 'invalid-request',
  stateInvalid: 'recall-state-invalid',
  unauthenticated: 'unauthenticated',
  chatNotFound: 'recall-chat-not-found',
  stateStale: 'recall-state-stale',
  requestConflict: 'recall-request-conflict',
  inProgress: 'recall-in-progress',
  turnLimit: 'recall-turn-limit',
  quotaExhausted: 'recall-quota-exhausted',
  busy: 'recall-busy',
  unavailable: 'recall-unavailable',
  // 작업 오류(스냅샷 `last.error.code`)
  upstreamFailed: 'recall-upstream-failed',
  unsupported: 'recall-unsupported',
  timeout: 'recall-timeout',
} as const
