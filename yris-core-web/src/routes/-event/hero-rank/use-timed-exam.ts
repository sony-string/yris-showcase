import { useCallback, useEffect, useState } from 'react'

export type ExamPhase = 'ready' | 'countdown' | 'play' | 'done'

const COUNTDOWN_FROM = 3

export interface TimedExam {
  phase: ExamPhase
  /** 시작 전 셋을 세는 동안의 숫자(3 → 1). */
  count: number
  /** 시간을 재는 시험의 남은 시간(ms). 시간이 없는 시험은 0이다. */
  remainingMs: number
  start: () => void
  /** 시간이 없는 시험(반응 속도·멀리뛰기·필기)이 스스로 끝낼 때. */
  finish: () => void
}

/**
 * 시험 한 판의 진행 — 준비 → 셋 세기(3·2·1) → 진행 → 끝. `durationMs`가 있으면 그 시간이 다 되면 저절로 끝난다.
 */
export function useTimedExam(durationMs: number | null): TimedExam {
  const [phase, setPhase] = useState<ExamPhase>('ready')
  const [count, setCount] = useState(COUNTDOWN_FROM)
  const [remainingMs, setRemainingMs] = useState(durationMs ?? 0)

  useEffect(() => {
    if (phase !== 'countdown') return
    const timer = window.setTimeout(() => {
      if (count <= 1) setPhase('play')
      else setCount((value) => value - 1)
    }, 1000)
    return () => window.clearTimeout(timer)
  }, [phase, count])

  useEffect(() => {
    if (phase !== 'play' || durationMs === null) return
    const startedAt = performance.now()
    const timer = window.setInterval(() => {
      const left = Math.max(0, durationMs - (performance.now() - startedAt))
      setRemainingMs(left)
      if (left === 0) setPhase('done')
    }, 100)
    return () => window.clearInterval(timer)
  }, [phase, durationMs])

  // 시험 화면의 효과가 의존해도 다시 돌지 않게 두 동작은 같은 함수를 유지한다.
  const start = useCallback(() => {
    setCount(COUNTDOWN_FROM)
    setRemainingMs(durationMs ?? 0)
    setPhase('countdown')
  }, [durationMs])
  const finish = useCallback(() => setPhase('done'), [])

  return { phase, count, remainingMs, start, finish }
}
