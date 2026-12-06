import { useEffect, useRef } from 'react'

/**
 * 시험 중 키보드 — 시험이 진행 중일 때만 창 전체의 키를 듣는다. 꾹 누르고 있어 반복되는 키(`repeat`)는 버린다 —
 * 연타 시험이 손을 떼지 않고 누른 채로 셈되지 않게. 처리한 키는 기본 동작(스페이스 스크롤·버튼 누름)을 막는다.
 */
export function useExamKeys(
  keys: readonly string[],
  /** `at`은 키를 누른 시각(`event.timeStamp` — `performance.now()`와 같은 시계)이다. */
  onKey: (key: string, at: number) => void,
  isActive: boolean,
): void {
  const handlerRef = useRef(onKey)

  useEffect(() => {
    handlerRef.current = onKey
  })

  useEffect(() => {
    if (!isActive) return
    const handleKeyDown = (event: KeyboardEvent) => {
      if (!keys.includes(event.code)) return
      event.preventDefault()
      if (event.repeat) return
      handlerRef.current(event.code, event.timeStamp)
    }
    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [isActive, keys])
}
