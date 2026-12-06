import type { ReactNode } from 'react'
import { FOCUS_RING, HEAVY_FONT, PRESS } from '../kurumi-theme'

export type TradeButtonTone = 'up' | 'down' | 'plain' | 'alert'

/** 바탕색 — 사자는 핑크(양봉), 팔자는 청록(음봉), 청산은 흰색, 아빠 귀가는 노랑. */
const TONE_CLASS: Record<TradeButtonTone, string> = {
  up: 'bg-(--ku-primary) text-(--ku-ink)',
  down: 'bg-(--ku-secondary) text-(--ku-ink)',
  plain: 'bg-(--ku-surface) text-(--ku-ink)',
  alert: 'bg-(--ku-highlight) text-(--ku-ink)',
}

interface TradeButtonProps {
  label: string
  tone: TradeButtonTone
  isDisabled?: boolean
  /** 보이는 글자를 바꿀 때 — 접근 가능 이름은 `label`이다. */
  children?: ReactNode
  className?: string
  onClick: () => void
}

/**
 * 게임 버튼 — 엄지로 누르기 쉽게 64 높이(시안 A/Button Primary의 굵은 테두리·4,4 그림자 그대로 크기만 키움).
 * 꺼지면 줄무늬 바탕·옅은 테두리·그림자 없음(쿠루미 버튼과 같은 꺼짐 모양).
 */
export function TradeButton({
  label,
  tone,
  isDisabled = false,
  children,
  className = '',
  onClick,
}: TradeButtonProps) {
  return (
    <button
      type="button"
      aria-label={children === undefined ? undefined : label}
      disabled={isDisabled}
      onClick={onClick}
      className={`flex h-16 min-w-0 items-center justify-center rounded-2xl border-[2.5px] border-(--ku-ink) px-3 text-lg leading-tight break-keep shadow-(--ku-shadow-4) disabled:cursor-not-allowed disabled:border-2 disabled:border-(--ku-ink-soft) disabled:bg-(--ku-stripe) disabled:text-(--ku-ink-soft) disabled:shadow-none md:text-xl ${TONE_CLASS[tone]} ${HEAVY_FONT} ${FOCUS_RING} ${PRESS} ${className}`}
    >
      {children ?? label}
    </button>
  )
}
