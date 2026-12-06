import { z } from 'zod'

/**
 * 닉네임 AI 판정 기준값 계약 (짝: `api/nickname-ai-thresholds.ts` · 서버 admin-api와 맞춘 경로·필드 그대로).
 *
 * core-api가 닉네임을 저장할 때 AI가 세 질문(부적절·정치·사칭)에 0~1 점수를 매기고, 점수가 그 질문의
 * 기준값 이상이면 저장을 막는다. 이 화면은 그 기준값 셋을 읽고 바꾼다.
 *
 * 응답은 전부 `strictObject`다 — 키 집합이 바뀌면 parse 에서 바로 터지고 화면은 영역 오류로 보인다(닉네임
 * 검토와 같은 규칙). 값·시각·이름 칸은 범위·형식을 따로 조이지 않는다 — 값 하나의 모양 때문에 설정 전체를
 * 잃지 않는다. 0~1 · 소수 둘째 자리 검사는 입력 칸이 하고, 최종 판단은 서버(400)가 한다.
 */

/** 질문 셋 — 이 순서가 곧 화면 행 순서이고, 변경 본문의 키다. */
export const NICKNAME_AI_QUESTIONS = [
  'inappropriate',
  'political',
  'impersonation',
] as const

export type NicknameAiQuestion = (typeof NICKNAME_AI_QUESTIONS)[number]

/** 질문 하나의 기준값. `configured`가 거짓이면 따로 정한 값이 없어 `value`가 기본값이다. */
export const nicknameAiThresholdSchema = z.strictObject({
  value: z.number(),
  configured: z.boolean(),
})

/** 조회 200 · 변경 200이 같은 모양이다. */
export const nicknameAiThresholdsSchema = z.strictObject({
  inappropriate: nicknameAiThresholdSchema,
  political: nicknameAiThresholdSchema,
  impersonation: nicknameAiThresholdSchema,
  /** 따로 정하지 않은 질문이 쓰는 값. */
  defaultValue: z.number(),
  /** 마지막으로 바꾼 시각(ISO-8601 UTC). 바꾼 적 없으면 `null`. */
  updatedAt: z.string().nullable(),
  /** 마지막으로 바꾼 어드민의 로그인 id. */
  updatedBy: z.string().nullable(),
})

export type NicknameAiThresholds = z.infer<typeof nicknameAiThresholdsSchema>

/** 변경 본문 — 세 질문 값을 늘 함께 싣는다(바꾸지 않은 질문도). */
export type NicknameAiThresholdsUpdate = Record<NicknameAiQuestion, number>
