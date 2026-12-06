import { z } from 'zod'
import { TURN_RESULTS } from '@/schemas/chatbot'
import { CHATBOT_RANGES, KST_MINUTE_PATTERN } from './period'

/** 회원 식별번호·방문자 번호 꼴 — 8-4-4-4-12 16진수. 이 꼴이 아니면 묻지 않고 0건이다(PRD US-1-4). */
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function isFullUuid(value: string) {
  return UUID.test(value)
}

const kstMinute = z
  .string()
  .regex(KST_MINUTE_PATTERN)
  .refine((value) => !Number.isNaN(Date.parse(value)))

/**
 * 챗봇 기록의 주소 — 탭 · 필터 · 기간(SPEC-FDH-356-admin-web §3 주소 검색 파라미터).
 * 전부 생략 가능하고, 형식이 틀린 칸은 그 칸만 버린다. 기간 보정(없거나 덜 찬 `range`)은 라우트
 * `beforeLoad`가 맡는다 — 지금 시각이 필요해서다.
 *
 * `ownerId`는 UUID 꼴이 아니어도 버리지 않는다 — 칸에 친 값이 그대로 남아야 「일부만 넣으면 0건」이
 * 읽힌다.
 */
export const chatbotSearchSchema = z.object({
  tab: z.enum(['turns', 'conversations']).optional().catch(undefined),
  animeId: z.coerce.number().int().positive().optional().catch(undefined),
  ownerId: z.coerce.string().trim().min(1).optional().catch(undefined),
  result: z.enum(TURN_RESULTS).optional().catch(undefined),
  range: z.enum(CHATBOT_RANGES).optional().catch(undefined),
  from: kstMinute.optional().catch(undefined),
  to: kstMinute.optional().catch(undefined),
})

export type ChatbotSearch = z.infer<typeof chatbotSearchSchema>
