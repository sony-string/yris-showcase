import { z } from 'zod'
import type {
  ChatbotOwner,
  ChatbotTurnDetail,
  TurnResult,
} from '@/schemas/chatbot'
import { toKstLocal } from './period'

/**
 * 챗봇 기록의 표시 규칙 (SPEC-FDH-356-admin-web §3 표시 규칙).
 *
 * 시각은 기간 칸과 같은 KST 고정이다 — 기간을 KST로 고르는데 행 시각이 브라우저 시간대로 보이면
 * 경계의 턴이 기간 밖처럼 읽힌다.
 */

export const NO_RECORD = '기록 없음'
export const NO_ANSWER = '(답 없음)'

/** `MM-DD HH:mm`(KST). */
export function formatKstShort(iso: string) {
  const at = Date.parse(iso)
  return Number.isNaN(at) ? iso : toKstLocal(at).slice(5).replace('T', ' ')
}

/** `YYYY-MM-DD HH:mm`(KST) — 대화 정보의 시작·마지막. */
export function formatKstFull(iso: string) {
  const at = Date.parse(iso)
  return Number.isNaN(at) ? iso : toKstLocal(at).replace('T', ' ')
}

export const RESULT_LABELS: Record<TurnResult, string> = {
  answered: '답함',
  absent: '근거 없음',
  refused_scope: '범위 밖 거절',
  refused_budget: '예산 초과',
  aborted: '중단',
}

export function resultLabel(result: TurnResult | null) {
  return result === null ? '진행 중' : RESULT_LABELS[result]
}

export function episodeCutText(episodeCut: number) {
  return `${episodeCut}화까지`
}

const BASIS_LABELS: Record<ChatbotTurnDetail['episodeCutBasis'], string> = {
  view: '보던 회차',
  progress: '시청 기록',
  manual: '직접 고름',
}

/** 실행 정보의 회차 기준 — `3화까지 · 시청 기록`. */
export function episodeBasisText(
  episodeCut: number,
  basis: ChatbotTurnDetail['episodeCutBasis'],
) {
  return `${episodeCutText(episodeCut)} · ${BASIS_LABELS[basis]}`
}

export function ownerKindLabel(owner: ChatbotOwner) {
  return owner.kind === 'member' ? '회원' : '비로그인'
}

/** 목록의 사용자 칸 — 식별번호 앞 8자리. 전체 값은 `title`로 준다. */
export function ownerShort(owner: ChatbotOwner) {
  return `${owner.id.slice(0, 8)}…`
}

export function animeName(animeId: number, animeTitle: string | null) {
  return animeTitle ?? `#${animeId}`
}

const NUMBER = new Intl.NumberFormat('en-US')

export function formatCount(value: number) {
  return NUMBER.format(value)
}

/** 비용 — 마이크로달러를 달러 소수 넷째 자리까지. */
export function formatCost(costUsdMicro: number) {
  return `$${(costUsdMicro / 1_000_000).toFixed(4)}`
}

/** 응답 시간 — 밀리초를 초 소수 첫째 자리로. 없으면 「기록 없음」. */
export function formatSeconds(ms: number | null) {
  return ms === null ? NO_RECORD : `${(ms / 1000).toFixed(1)}초`
}

export interface TokenPart {
  key: 'input' | 'cached' | 'output' | 'reasoning' | 'embedding'
  label: string
  value: number
}

/** 토큰 다섯 몫 — 입력은 캐시된 몫을 뺀 값이다. 막대와 범례가 같은 순서로 쓴다. */
export function tokenParts(tokens: ChatbotTurnDetail['tokens']): TokenPart[] {
  return [
    { key: 'input', label: '입력', value: tokens.prompt - tokens.cached },
    { key: 'cached', label: '캐시된 입력', value: tokens.cached },
    { key: 'output', label: '출력', value: tokens.completion },
    { key: 'reasoning', label: '추론', value: tokens.reasoning },
    { key: 'embedding', label: '임베딩', value: tokens.embedding },
  ]
}

/**
 * 근거 항목 — ARCH-FDH-12 §4 `evidence` 모양을 느슨하게 읽는다. 아는 칸만 보고 나머지는 통과시킨다.
 */
const evidenceItemSchema = z.looseObject({
  layer: z.union([z.literal(1), z.literal(2)]),
  episode: z.number().int().optional(),
  absoluteNumber: z.number().int().optional(),
  season: z.number().int().optional(),
  blockType: z.string().optional(),
  source: z.string().optional(),
  sourceKey: z.string().optional(),
})

/**
 * 근거 한 줄 — `layer 1` → `{회차}화 · 가이드 · {blockType}`, `layer 2` → `{회차}화 · {source} · {sourceKey}`.
 * 시즌이 2 이상이면 앞에 `시즌 N ·`, 회차가 없으면 절대 회차. 모양이 다르면 그 항목 JSON 한 줄이다.
 */
export function evidenceLine(item: unknown) {
  const parsed = evidenceItemSchema.safeParse(item)
  const value = parsed.success ? parsed.data : null
  const episode = value?.episode ?? value?.absoluteNumber
  const tail =
    value?.layer === 1
      ? value.blockType !== undefined && ['가이드', value.blockType]
      : value?.layer === 2 &&
        value.source !== undefined &&
        value.sourceKey !== undefined && [value.source, value.sourceKey]
  if (value === null || episode === undefined || !tail) {
    return JSON.stringify(item)
  }
  const season =
    value.season !== undefined && value.season >= 2
      ? `시즌 ${value.season} · `
      : ''
  return `${season}${episode}화 · ${tail.join(' · ')}`
}
