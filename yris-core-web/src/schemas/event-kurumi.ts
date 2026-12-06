import { z } from 'zod'

/**
 * 쿠루미 이벤트 훈수 댓글 계약 (`temp/urgent-1028/s6/contract.md` — core-api ↔ core-web 공통 정본).
 *
 * 짝: `api/event-kurumi.ts`, 목: `mocks/event-kurumi.ts`. 시각은 ISO-8601 UTC 문자열이다.
 */

/** 댓글 본문 상한 — 앞뒤 공백을 걷은 뒤 1~300자(서버 검증과 같은 기준). */
export const COMMENT_CONTENT_MAX_LENGTH = 300

/** 비회원 이름 — 앞뒤 공백을 걷은 뒤 2~12자. */
export const GUEST_NAME_MIN_LENGTH = 2
export const GUEST_NAME_MAX_LENGTH = 12

/** 댓글에 결과를 남기는 두 게임 — FX 시뮬레이터 「청산이냐 개부자냐」 · 투자 성향 테스트. */
export type EventCommentGame = 'TRADE' | 'QUIZ'

/**
 * 쓴 사람의 게임 결과 — 결과 코드는 그 게임의 공유 주소 값 그대로다(`TRADE` = `?r=` 기록, `QUIZ` = `?t=` 인물 키).
 * 서버는 뜻을 읽지 않고 글자 종류(영문·숫자·점)와 길이(1~64자)만 본다. 문구로 바꾸는 것은 화면 몫이다.
 */
export interface EventCommentResultInput {
  game: EventCommentGame
  code: string
}

/**
 * 받은 게임 결과 — 게임 이름은 문자열로 받는다(서버가 게임을 늘려도 목록 전체가 깨지지 않게 화면이 아는 게임만
 * 그린다). 칸이 없거나 모양이 어긋나도 그 댓글만 결과 없이 보이도록 null로 떨어뜨린다 — 이 칸이 생기기 전
 * 서버와도 맞물린다.
 */
const eventCommentResultSchema = z
  .object({ game: z.string(), code: z.string() })
  .nullable()
  .catch(null)

export const eventCommentSchema = z.object({
  id: z.number().int(),
  authorType: z.enum(['MEMBER', 'GUEST']),
  /** 회원 = 지금 닉네임, 비회원 = 입력한 이름. */
  authorName: z.string(),
  /** 회원 = 6자리 닉네임 코드, 비회원 = null. */
  authorCode: z.string().nullable(),
  content: z.string(),
  /** UTC ISO-8601 — 서버는 소수 초 없이(`2026-10-28T12:34:56Z`) 준다. 소수 초가 있어도 받는다. */
  createdAt: z.iso.datetime(),
  /** 회원 본인 댓글이면 true — 비회원은 늘 false다. */
  mine: z.boolean(),
  /** 쓴 사람의 게임 결과 — 결과 없이 쓴 댓글(친구 결과 화면에서 쓴 것·이 칸이 생기기 전 것)은 null. */
  result: eventCommentResultSchema,
})

export type EventComment = z.infer<typeof eventCommentSchema>

export const eventCommentPageSchema = z.object({
  items: z.array(eventCommentSchema),
  /**
   * 불투명 문자열(마지막 id) — 더 없으면 null. 끝은 이 값으로만 판단한다: 탈퇴 회원 댓글이 빠져
   * 한 쪽이 `limit`보다 짧아도 다음 쪽이 있을 수 있다.
   */
  nextCursor: z.string().nullable(),
})

export type EventCommentPage = z.infer<typeof eventCommentPageSchema>

export const eventCommentDeletedSchema = z.object({
  id: z.number().int(),
})

export const eventCommentReportResultSchema = z.object({
  /** 신고 뒤 가림 여부 — 서로 다른 신고자 수가 기준에 닿으면 true(목록에서 빠진다). */
  hidden: z.boolean(),
})

export type EventCommentReportResult = z.infer<
  typeof eventCommentReportResultSchema
>

/** 앞뒤 공백을 걷은 본문이 보낼 수 있는 길이인가. */
export function isValidCommentContent(content: string): boolean {
  const trimmed = content.trim()
  return trimmed.length >= 1 && trimmed.length <= COMMENT_CONTENT_MAX_LENGTH
}

/** 앞뒤 공백을 걷은 비회원 이름이 보낼 수 있는 길이인가. */
export function isValidGuestName(name: string): boolean {
  const trimmed = name.trim()
  return (
    trimmed.length >= GUEST_NAME_MIN_LENGTH &&
    trimmed.length <= GUEST_NAME_MAX_LENGTH
  )
}

/**
 * 「오늘의 시장」 — `GET /v1/events/kurumi/market`(누구나). 계약 정본은 `temp/urgent-1028/event-v4/PLAN.md`
 * 「쿠루미 서버」. core-api가 외부 시세 주소를 1분씩 들고 있다가 주는 값이라 언제든 실패(503)할 수 있다 —
 * 화면은 실패해도 숫자 없이 그대로 진행한다.
 *
 * 지수 이름(`code`)은 문자열로 받는다 — 서버가 지수를 더 실어도 응답 전체가 깨지지 않게, 화면이 아는
 * 이름(`KOSPI`·`KOSDAQ`)만 골라 그린다.
 */
export const marketIndexSchema = z.object({
  code: z.string(),
  value: z.number(),
  /** 전일 대비 등락 — 내리면 음수. */
  change: z.number(),
  /** 등락률(퍼센트 숫자) — `-1.8`은 −1.8%다. */
  changeRate: z.number(),
})

export type MarketIndex = z.infer<typeof marketIndexSchema>

export const kurumiMarketSchema = z.object({
  indices: z.array(marketIndexSchema),
  marketStatus: z.enum(['OPEN', 'CLOSED']),
  /** 기준 시각 — UTC ISO-8601. 화면은 한국 시각으로 보인다. */
  asOf: z.iso.datetime(),
})

export type KurumiMarket = z.infer<typeof kurumiMarketSchema>
