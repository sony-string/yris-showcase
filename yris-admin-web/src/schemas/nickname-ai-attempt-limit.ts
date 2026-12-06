import { z } from 'zod'

/**
 * 닉네임 거절 시도 한도 계약 (짝: `api/nickname-ai-attempt-limit.ts` · 서버 admin-api와 맞춘 경로·필드 그대로).
 *
 * 회원의 닉네임 저장이 문자 검사·판정으로 시간 창 안에 이 횟수만큼 거절되면 core-api가 그 회원의 새
 * 닉네임 저장을 잠시 막는다(429). 이 화면은 횟수와 시간 창을 읽고 바꾼다. 기준값과 따로 저장한다.
 *
 * 응답은 전부 `strictObject`다 — 키 집합이 바뀌면 parse 에서 바로 터지고 그 카드만 영역 오류로 보인다.
 * 값은 정수·범위를 따로 조이지 않는다 — 값 하나의 모양 때문에 카드 전체를 잃지 않는다. 정수가 아닌
 * 값은 입력 칸에 그대로 보이고 칸 검사가 「저장」을 끈다. 최종 판단은 서버(400)가 한다.
 */

/** 칸 둘 — 이 순서가 곧 화면 행 순서이고, 서버 검사 순서다. */
export const NICKNAME_AI_ATTEMPT_LIMIT_FIELDS = [
  'maxRejections',
  'windowMinutes',
] as const

export type NicknameAiAttemptLimitField =
  (typeof NICKNAME_AI_ATTEMPT_LIMIT_FIELDS)[number]

/** 칸 하나. `configured`가 거짓이면 따로 정한 값이 없어 `value`가 기본값이다. */
const attemptLimitValueSchema = z.strictObject({
  value: z.number(),
  configured: z.boolean(),
})

/** 조회 200 · 변경 200이 같은 모양이다. */
export const nicknameAiAttemptLimitSchema = z.strictObject({
  /** 시간 창 안에서 이만큼 거절되면 저장을 막는다(1~100). */
  maxRejections: attemptLimitValueSchema,
  /** 거절을 세는 시간 창, 분(1~1440). */
  windowMinutes: attemptLimitValueSchema,
  /** 따로 정하지 않은 칸이 쓰는 값. */
  defaultValue: z.strictObject({
    maxRejections: z.number(),
    windowMinutes: z.number(),
  }),
  /** 마지막으로 바꾼 시각(ISO-8601 UTC). 바꾼 적 없으면 `null`. */
  updatedAt: z.string().nullable(),
  /** 마지막으로 바꾼 어드민 계정 ID. */
  updatedBy: z.string().nullable(),
})

export type NicknameAiAttemptLimit = z.infer<
  typeof nicknameAiAttemptLimitSchema
>

/** 변경 본문 — 두 칸을 늘 함께 싣는다(바꾸지 않은 칸도). JSON 정수다. */
export type NicknameAiAttemptLimitUpdate = Record<
  NicknameAiAttemptLimitField,
  number
>
