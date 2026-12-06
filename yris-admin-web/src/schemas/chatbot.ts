import { z } from 'zod'

/**
 * 챗봇 기록 조회 계약 (짝: `api/chatbot.ts` · 칸 정본은 SPEC-FDH-356-admin-api §3).
 *
 * 응답은 `z.object`다 — 칸이 늘어도 화면은 서고, 아는 칸만 그린다. 근거(`evidence`)는 저장된 JSON
 * 배열을 그대로 받으므로 항목 모양을 여기서 정하지 않는다 — 한 줄로 읽는 일은 `-chatbot/format.ts`가
 * 느슨하게 한다(모양이 다른 항목 하나 때문에 상세 전체를 잃지 않게).
 */

/** 처리 결과 다섯. 아직 답을 만드는 턴은 `null`이다(「진행 중」). */
export const TURN_RESULTS = [
  'answered',
  'absent',
  'refused_scope',
  'refused_budget',
  'aborted',
] as const

export type TurnResult = (typeof TURN_RESULTS)[number]

/** 사용자 — 회원이면 회원 식별번호, 비로그인이면 방문자 번호다. */
export const chatbotOwnerSchema = z.object({
  kind: z.enum(['member', 'visitor']),
  id: z.string(),
})

/** 다음 묶음 커서. 턴은 숫자 문자열이라 숫자로 와도 받는다. */
const cursorSchema = z
  .union([z.string(), z.number().transform(String)])
  .nullable()

export const chatbotTurnRowSchema = z.object({
  turnId: z.number().int(),
  createdAt: z.string(),
  animeId: z.number().int(),
  /** 지워진 작품이면 이름이 없다 — 화면은 `#{animeId}`로 대신한다. */
  animeTitle: z.string().nullable(),
  episodeCut: z.number().int(),
  question: z.string(),
  result: z.enum(TURN_RESULTS).nullable(),
  owner: chatbotOwnerSchema,
  conversationId: z.string(),
  totalTokens: z.number().int(),
})

export const chatbotTurnPageSchema = z.object({
  items: z.array(chatbotTurnRowSchema),
  nextCursor: cursorSchema,
})

export const chatbotTurnDetailSchema = chatbotTurnRowSchema.extend({
  answer: z.string().nullable(),
  evidence: z.array(z.unknown()),
  episodeCutBasis: z.enum(['view', 'progress', 'manual']),
  tokens: z.object({
    prompt: z.number().int(),
    cached: z.number().int(),
    completion: z.number().int(),
    reasoning: z.number().int(),
    embedding: z.number().int(),
  }),
  costUsdMicro: z.number().int(),
  /** 이 기능 전에 저장된 턴은 응답 시간·추적 ID가 없다(PRD US-2-3). */
  firstSentenceMs: z.number().int().nullable(),
  durationMs: z.number().int().nullable(),
  traceId: z.string().nullable(),
  model: z.string().nullable(),
  promptVersion: z.string().nullable(),
})

export const chatbotConversationRowSchema = z.object({
  conversationId: z.string(),
  title: z.string(),
  animeId: z.number().int(),
  animeTitle: z.string().nullable(),
  createdAt: z.string(),
  lastTurnAt: z.string(),
  lastQuestion: z.string(),
  turnCount: z.number().int(),
  owner: chatbotOwnerSchema,
})

export const chatbotConversationPageSchema = z.object({
  items: z.array(chatbotConversationRowSchema),
  nextCursor: cursorSchema,
})

export const chatbotConversationDetailSchema =
  chatbotConversationRowSchema.extend({
    totalTokens: z.number().int(),
    costUsdMicro: z.number().int(),
    /** 시간순(턴 id 오름차순). */
    turns: z.array(
      chatbotTurnRowSchema.extend({ answer: z.string().nullable() }),
    ),
  })

export type ChatbotOwner = z.infer<typeof chatbotOwnerSchema>
export type ChatbotTurnRow = z.infer<typeof chatbotTurnRowSchema>
export type ChatbotTurnPage = z.infer<typeof chatbotTurnPageSchema>
export type ChatbotTurnDetail = z.infer<typeof chatbotTurnDetailSchema>
export type ChatbotConversationRow = z.infer<
  typeof chatbotConversationRowSchema
>
export type ChatbotConversationPage = z.infer<
  typeof chatbotConversationPageSchema
>
export type ChatbotConversationDetail = z.infer<
  typeof chatbotConversationDetailSchema
>
