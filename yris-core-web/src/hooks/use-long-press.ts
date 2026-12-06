import { useEffect, useRef, type MouseEvent, type PointerEvent } from 'react'

/** 길게 누름으로 보는 시간(SPEC-FDH-344-chat-web §2 「화면 배치」). */
export const LONG_PRESS_MS = 500

/** 이만큼 움직이면 스크롤로 보고 길게 누름을 그만둔다(px). */
const MOVE_SLOP_PX = 10

/**
 * 터치·펜으로 요소를 0.5초 누르고 있으면 그 요소를 넘겨 부른다. 마우스는 보지 않는다(PC는 「•••」 메뉴다).
 * 누르는 동안 움직이거나 떼면 그만둔다. 브라우저의 길게 누름 메뉴(`contextmenu`)는 막는다. `onLongPress`가
 * `null`이면 아무것도 달지 않는다.
 */
export function useLongPress(
  onLongPress: ((element: HTMLElement) => void) | null,
) {
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const start = useRef<{ x: number; y: number } | null>(null)

  function cancel() {
    if (timer.current !== null) clearTimeout(timer.current)
    timer.current = null
    start.current = null
  }

  useEffect(
    () => () => {
      if (timer.current !== null) clearTimeout(timer.current)
    },
    [],
  )

  if (onLongPress === null) return {}
  return {
    onPointerDown(event: PointerEvent<HTMLElement>) {
      if (event.pointerType === 'mouse') return
      cancel()
      const element = event.currentTarget
      start.current = { x: event.clientX, y: event.clientY }
      timer.current = setTimeout(() => {
        timer.current = null
        start.current = null
        onLongPress(element)
      }, LONG_PRESS_MS)
    },
    onPointerMove(event: PointerEvent<HTMLElement>) {
      const from = start.current
      if (from === null) return
      const moved = Math.hypot(event.clientX - from.x, event.clientY - from.y)
      if (moved > MOVE_SLOP_PX) cancel()
    },
    onPointerUp: cancel,
    onPointerCancel: cancel,
    onContextMenu(event: MouseEvent<HTMLElement>) {
      event.preventDefault()
    },
  }
}
