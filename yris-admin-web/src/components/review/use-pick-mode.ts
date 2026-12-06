import { useEffect, useState } from 'react'

/** 프리뷰의 지목 모드 — 값 교정 대상 고르기, 사실 목록으로 갈 카드 고르기. 둘은 같이 서지 않는다. */
export type PickMode = 'correction' | 'facts' | null

/**
 * 지목 모드 상태 — Esc로도 풀린다(「지목 취소」를 찾아 누르지 않고 빠져나올 수 있어야 한다).
 * 과거 판 열람과의 배타는 부르는 쪽(작업대)이 판 상태와 함께 정한다.
 */
export function usePickMode() {
  const [pickMode, setPickMode] = useState<PickMode>(null)

  useEffect(() => {
    if (pickMode === null) return
    function escape(event: KeyboardEvent) {
      if (event.key === 'Escape') setPickMode(null)
    }
    window.addEventListener('keydown', escape)
    return () => window.removeEventListener('keydown', escape)
  }, [pickMode])

  /** 같은 모드를 다시 누르면 풀고, 다른 모드면 그 모드로 바꾼다. */
  function togglePickMode(mode: Exclude<PickMode, null>) {
    setPickMode((previous) => (previous === mode ? null : mode))
  }

  return { pickMode, setPickMode, togglePickMode }
}
