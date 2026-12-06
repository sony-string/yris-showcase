import type { TurnResult } from '@/schemas/chatbot'
import { resultLabel } from './format'

/**
 * 챗봇 기록 화면의 겉모양 — 값 정본은 Figma 「💻 FDH-356 챗봇 기록」(node 5168:2).
 * 색은 토큰으로만 옮긴다(design-system.md §2 — hex 금지).
 */

export const MESSAGES = {
  title: '챗봇 기록',
  turnsEmpty: '이 기간·조건에 맞는 턴이 없어요. 기간을 넓혀 보세요.',
  conversationsEmpty: '이 기간·조건에 맞는 대화가 없어요. 기간을 넓혀 보세요.',
  animeEmpty: '맞는 작품이 없어요. 다른 이름이나 ID로 찾아보세요.',
  unavailable: '챗봇 기록을 지금 불러올 수 없어요',
  conversationNotFound: '대화를 찾을 수 없어요',
  turnNotFound: '이 턴을 찾을 수 없어요',
  loadMore: '더 보기',
  loading: '불러오는 중',
  backToTurns: '턴 목록으로',
} as const

/** 흰 카드 — 필터 띠·표·대화 정보가 같은 면에 선다. */
export const CARD = 'border-border bg-surface rounded-[12px] border'

/** 입력 칸 — 높이 34 · 둥글기 8. 폭은 부르는 자리가 정한다. */
export const FIELD =
  'border-border bg-surface text-primary placeholder:text-secondary/70 focus:border-brand-coral h-[34px] rounded-[8px] border px-3 text-[13px] outline-none'

/** 흰 바탕 테두리 단추 — 「더 보기」·「복사」·「← 턴 목록으로」. */
export const OUTLINE_BUTTON =
  'border-border bg-surface text-primary inline-flex items-center justify-center rounded-[8px] border px-3.5 py-[7px] text-[13px] font-medium whitespace-nowrap disabled:opacity-50'

/** 작은 테두리 단추 — 「복사」. */
export const SMALL_BUTTON =
  'border-border bg-surface text-primary inline-flex items-center justify-center rounded-[6px] border px-2 py-0.5 text-[12px] whitespace-nowrap'

/** 밑줄 글자 단추·링크 — 「대화 보기」·「Datadog 로그 열기 ↗」·「필터 지우기」. */
export const TEXT_LINK =
  'text-brand-coral text-[13px] font-medium whitespace-nowrap underline underline-offset-2'

/** 고정폭 글자 — 시각·토큰·식별번호. */
export const MONO = 'font-mono text-[12px]'

/** 처리 결과 칩(`FDH356/Result Chip` 5168:71) — 답함 초록 · 근거 없음 노랑 · 거절 둘 회색 · 중단 빨강 · 진행 중 파랑. */
const RESULT_TONES: Record<TurnResult | 'streaming', string> = {
  answered: 'bg-green-subtle text-green-vivid',
  absent: 'bg-yellow-subtle text-yellow-vivid',
  refused_scope: 'bg-muted text-secondary',
  refused_budget: 'bg-muted text-secondary',
  aborted: 'bg-red-subtle text-red-vivid',
  streaming: 'bg-blue-subtle text-blue-vivid',
}

export function ResultChip({ result }: { result: TurnResult | null }) {
  return (
    <span
      className={`inline-flex items-center rounded-full px-2 py-[3px] text-[11px] leading-[15px] font-bold whitespace-nowrap ${
        RESULT_TONES[result ?? 'streaming']
      }`}
    >
      {resultLabel(result)}
    </span>
  )
}

/** ▾ 단추 — 펼침의 키보드 경로(`aria-expanded`). */
export function ExpandButton({
  isOpen,
  label,
  onToggle,
}: {
  isOpen: boolean
  label: string
  onToggle: () => void
}) {
  return (
    <button
      type="button"
      aria-expanded={isOpen}
      aria-label={label}
      onClick={onToggle}
      className="text-secondary hover:text-primary flex size-6 items-center justify-center text-[12px]"
    >
      {isOpen ? '▴' : '▾'}
    </button>
  )
}
