import type { ReactNode, Ref } from 'react'
import { BODY_FONT, FOCUS_RING, HEAVY_FONT, PRESS } from './kurumi-theme'

export type KurumiButtonVariant =
  'primary' | 'accent' | 'secondary' | 'ghost' | 'danger'

/**
 * 시안 A/Button 네 가지와 Accent. Primary·Danger 48 높이 2.5 테두리 4,4 그림자, Secondary 40 높이 2 테두리 3,3
 * 그림자, Ghost는 테두리·바탕 없는 작은 글자(「신고」·「삭제」). Accent는 Secondary 크기에 Primary 핑크 —
 * 결과 화면의 「다시 하기」·「결과 공유」처럼 두 버튼이 한 줄에 같은 높이로 설 때 주 버튼으로 쓴다. 꺼진 버튼은
 * 줄무늬 바탕에 옅은 테두리, 그림자 없음.
 */
const VARIANT_CLASS: Record<KurumiButtonVariant, string> = {
  primary: `${HEAVY_FONT} h-12 rounded-full border-[2.5px] border-(--ku-ink) bg-(--ku-primary) px-6 text-base text-(--ku-ink) shadow-(--ku-shadow-4) disabled:border-2 disabled:border-(--ku-ink-soft) disabled:bg-(--ku-stripe) disabled:text-(--ku-ink-soft) disabled:shadow-none`,
  accent: `${HEAVY_FONT} h-10 rounded-full border-2 border-(--ku-ink) bg-(--ku-primary) px-4 text-sm text-(--ku-ink) shadow-(--ku-shadow-3) disabled:border-(--ku-ink-soft) disabled:bg-(--ku-stripe) disabled:text-(--ku-ink-soft) disabled:shadow-none`,
  secondary: `${HEAVY_FONT} h-10 rounded-full border-2 border-(--ku-ink) bg-(--ku-surface) px-4 text-sm text-(--ku-ink) shadow-(--ku-shadow-3) disabled:border-(--ku-ink-soft) disabled:bg-(--ku-bg) disabled:text-(--ku-ink-soft) disabled:shadow-none`,
  ghost: `${BODY_FONT} h-7.5 rounded-full px-2.5 text-[13px] font-extrabold text-(--ku-ink-soft)`,
  danger: `${HEAVY_FONT} h-12 rounded-full border-[2.5px] border-(--ku-ink) bg-(--ku-danger) px-6 text-base text-(--ku-surface) shadow-(--ku-shadow-4) disabled:opacity-60 disabled:shadow-none`,
}

interface KurumiButtonProps {
  /** 보이는 글자이자 접근 가능 이름. `children`을 주면 이름만 맡는다. */
  label: string
  children?: ReactNode
  variant?: KurumiButtonVariant
  type?: 'button' | 'submit'
  isDisabled?: boolean
  /** 요청 중 — 누를 수 없고 바쁜 상태로 읽힌다(시안에 따로 모양이 없다). */
  isLoading?: boolean
  /** 폭 등 자리 맞춤만 덧붙인다(색·모양은 `variant`가 정한다). */
  className?: string
  /** 버튼 요소 — 화면이 자리를 잴 때 쓴다(설문 공지가 시작 버튼을 덮지 않게). */
  ref?: Ref<HTMLButtonElement>
  onClick?: () => void
}

/** 버튼 모양 클래스 — 자리·글자 정렬 + 모양별 색·크기 + 포커스 표시. */
function kurumiButtonClass(variant: KurumiButtonVariant): string {
  return `inline-flex shrink-0 items-center justify-center leading-none whitespace-nowrap ${VARIANT_CLASS[variant]} ${FOCUS_RING}`
}

/**
 * 쿠루미 페이지 버튼 — Astryx `Button`은 높이·테두리·글꼴이 테마에 묶여 시안의 굵은 먹 테두리·번지지 않는
 * 그림자·페이지 글꼴을 덮기 어려워, 이 페이지만 기본 `<button>`으로 그린다(학생회 이벤트와 같은 선택).
 */
export function KurumiButton({
  label,
  children,
  variant = 'secondary',
  type = 'button',
  isDisabled = false,
  isLoading = false,
  className = '',
  ref,
  onClick,
}: KurumiButtonProps) {
  return (
    <button
      ref={ref}
      type={type}
      aria-label={children === undefined ? undefined : label}
      aria-busy={isLoading || undefined}
      disabled={isDisabled || isLoading}
      onClick={onClick}
      className={`disabled:cursor-not-allowed ${kurumiButtonClass(variant)} ${variant === 'ghost' ? '' : PRESS} ${className}`}
    >
      {children ?? label}
    </button>
  )
}
