import { useEffect, useState } from 'react'
import { usePageVisible } from './use-page-visible'
import { useReducedMotion } from './use-reduced-motion'

export interface UseLoopStepOptions {
  /** 단계 수(1 이상). 단계 번호는 0부터 `steps - 1`까지다. */
  steps: number
  /**
   * 한 단계에 머무는 시간(ms). 숫자 하나면 모든 단계가 같고, 배열이면 `intervalMs[i]`가 i단계에
   * 머무는 시간이다(모자라면 마지막 값을 쓴다).
   */
  intervalMs: number | readonly number[]
  /** 이 조건이 참일 때만 진행한다 — 보통 `useInView().isInView`. 거짓이면 그 자리에서 멈춘다. */
  isActive: boolean
  /** 마지막 단계 뒤 처음으로 돌아가는가. 기본 true. false면 마지막 단계에서 멈춘다. */
  loop?: boolean
  /** 움직임 줄이기가 켜져 있을 때 보여 줄 고정 단계. 기본 `'last'`(완성 상태). */
  reducedMotionStep?: 'first' | 'last'
}

export interface LoopStep {
  /** 지금 보여 줄 단계(0부터). */
  step: number
  /** 지금 타이머가 돌고 있는가(화면 안 · 탭 보임 · 움직임 허용 · 멈춤 아님 · 끝 아님). */
  isRunning: boolean
  /** 사용자가 조작해 자동 진행을 멈췄는가. */
  isPaused: boolean
  /** 자동 진행을 멈추고 지금 보이는 단계에 선다 — 사용자가 목업을 만지는 순간 부른다. */
  pause: () => void
  /** 멈춘 자동 진행을 다시 잇는다. */
  resume: () => void
  /** 사용자가 고른 단계로 옮기고 자동 진행을 멈춘다(범위 밖 값은 끝으로 맞춘다). */
  goTo: (step: number) => void
}

/**
 * 목업 자동 재생 타이머 — 화면 안에 있고 탭이 보이고 움직임이 허용될 때만 단계를 넘긴다.
 *
 * 「보기만 해도 이해 → 만지면 더 재미」: 자동으로 돌다가 사용자가 조작하면(`pause`·`goTo`) 멈추고
 * 사용자 조작을 따른다. 움직임 줄이기가 켜져 있으면 돌지 않고 완성 단계(기본 마지막)를 보인다 —
 * 그 상태에서도 `goTo`로 고른 단계는 그대로 보인다.
 */
export function useLoopStep({
  steps,
  intervalMs,
  isActive,
  loop = true,
  reducedMotionStep = 'last',
}: UseLoopStepOptions): LoopStep {
  const isReducedMotion = useReducedMotion()
  const isPageVisible = usePageVisible()
  const [autoStep, setAutoStep] = useState(0)
  const [isPaused, setIsPaused] = useState(false)

  const lastStep = Math.max(steps - 1, 0)
  const current = Math.min(autoStep, lastStep)
  const fixedStep = reducedMotionStep === 'last' ? lastStep : 0
  const step = isReducedMotion && !isPaused ? fixedStep : current
  const isAtEnd = !loop && current >= lastStep
  const isRunning =
    isActive &&
    isPageVisible &&
    !isReducedMotion &&
    !isPaused &&
    steps > 1 &&
    !isAtEnd
  const delay =
    typeof intervalMs === 'number'
      ? intervalMs
      : (intervalMs[current] ?? intervalMs.at(-1) ?? 0)

  useEffect(() => {
    if (!isRunning) return
    const timer = window.setTimeout(() => {
      setAutoStep((previous) => (Math.min(previous, lastStep) + 1) % steps)
    }, delay)
    return () => window.clearTimeout(timer)
  }, [isRunning, current, delay, lastStep, steps])

  function pause() {
    setAutoStep(step)
    setIsPaused(true)
  }

  function resume() {
    setIsPaused(false)
  }

  function goTo(next: number) {
    setAutoStep(Math.min(Math.max(next, 0), lastStep))
    setIsPaused(true)
  }

  return { step, isRunning, isPaused, pause, resume, goTo }
}
