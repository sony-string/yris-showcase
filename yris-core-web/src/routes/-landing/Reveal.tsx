import type { ReactNode } from 'react'
import { useInView } from '@/hooks/use-in-view'
import { useReducedMotion } from './use-reduced-motion'

/** 같은 줄 카드를 차례로 띄울 때 주는 지연(ms). */
export type RevealDelay = 0 | 100 | 200 | 300 | 400 | 500

// Tailwind가 찾을 수 있게 클래스를 통째로 적는다.
const DELAY_CLASS: Record<RevealDelay, string> = {
  0: '',
  100: 'delay-100',
  200: 'delay-200',
  300: 'delay-300',
  400: 'delay-400',
  500: 'delay-500',
}

interface RevealProps {
  children: ReactNode
  /** 진입 지연 — 같은 줄 카드를 0·100·200 식으로 차례로 띄운다. */
  delay?: RevealDelay
  /** 감싸는 `<div>`에 덧붙일 클래스(배치용). */
  className?: string
  /**
   * 화면 아래 끝에 닿자마자 띄운다 — 기본은 아래 10% 앞에서 판정해, 첫 화면 맨 아래에 걸친 머리는 안 뜬 빈칸으로
   * 남는다(모바일 표지 아래로 엿보이는 가이드 챕터 머리).
   */
  isEager?: boolean
}

/**
 * 진입 페이드업 — 화면에 들어오면 한 번 짧게 떠오른다.
 *
 * 화면 밖에서는 투명하게 둘 뿐 내용은 DOM에 있고 보조 기술·검색엔진·찾기(⌘F)가 그대로 읽는다.
 * 움직임 줄이기가 켜져 있으면 처음부터 보이고 전환도 없다.
 */
export function Reveal({
  children,
  delay = 0,
  className = '',
  isEager = false,
}: RevealProps) {
  const { ref, isInView } = useInView<HTMLDivElement>({
    once: true,
    rootMargin: isEager ? '0px' : '0px 0px -10% 0px',
  })
  const isReducedMotion = useReducedMotion()

  const isShown = isInView || isReducedMotion
  const state = isShown
    ? 'translate-y-0 opacity-100'
    : 'translate-y-6 opacity-0'

  return (
    <div
      ref={ref}
      data-revealed={isShown}
      className={`transition-[opacity,translate] duration-(--duration-medium-max) ease-out motion-reduce:transition-none ${state} ${DELAY_CLASS[delay]} ${className}`}
    >
      {children}
    </div>
  )
}
