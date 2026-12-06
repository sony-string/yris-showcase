import {
  useRef,
  useState,
  type DragEvent,
  type MouseEvent,
  type PointerEvent,
  type RefObject,
} from 'react'

/** 이만큼(px) 움직여야 끌기로 본다 — 그보다 짧으면 카드 버튼 누르기다. */
const DRAG_THRESHOLD = 5

interface DragState {
  pointerId: number
  startX: number
  startLeft: number
  isMoved: boolean
}

export interface DragScroll {
  /** 지금 끄는 중인가 — 커서 모양과 카드 고르기 멈춤에 쓴다. */
  isDragging: boolean
  /** 가로 스크롤 요소에 그대로 단다. */
  handlers: {
    onPointerDown: (event: PointerEvent<HTMLElement>) => void
    onPointerMove: (event: PointerEvent<HTMLElement>) => void
    onPointerUp: (event: PointerEvent<HTMLElement>) => void
    onPointerCancel: (event: PointerEvent<HTMLElement>) => void
    onClickCapture: (event: MouseEvent<HTMLElement>) => void
    onDragStart: (event: DragEvent<HTMLElement>) => void
  }
}

/**
 * 마우스로 누른 채 좌우로 끌어 가로 스크롤 — PC는 스크롤바를 숨긴 줄을 손으로 넘길 길이 없어서다. 손가락·펜은
 * 브라우저 기본 밀기를 그대로 쓴다(마우스만 다룬다).
 *
 * 5px 넘게 움직여야 끌기로 보고, 그 뒤에야 포인터를 붙잡는다 — 짧게 누르면 카드 안 버튼·링크가 그대로 눌린다.
 * 끌고 놓은 바로 뒤의 클릭은 삼킨다(놓은 자리의 버튼이 눌리지 않게). 그림·링크의 기본 끌어 옮기기는 막는다.
 */
export function useDragScroll(ref: RefObject<HTMLElement | null>): DragScroll {
  const drag = useRef<DragState | null>(null)
  // 끌고 놓은 직후 한 번의 클릭을 삼킨다 — 다음 누르기가 시작되면 걷는다.
  const isClickSwallowed = useRef(false)
  const [isDragging, setIsDragging] = useState(false)

  function handlePointerDown(event: PointerEvent<HTMLElement>) {
    isClickSwallowed.current = false
    const element = ref.current
    if (event.pointerType !== 'mouse' || event.button !== 0 || !element) return
    drag.current = {
      pointerId: event.pointerId,
      startX: event.clientX,
      startLeft: element.scrollLeft,
      isMoved: false,
    }
  }

  function handlePointerMove(event: PointerEvent<HTMLElement>) {
    const state = drag.current
    const element = ref.current
    if (!state || !element || state.pointerId !== event.pointerId) return
    const dx = event.clientX - state.startX
    if (!state.isMoved) {
      if (Math.abs(dx) < DRAG_THRESHOLD) return
      state.isMoved = true
      setIsDragging(true)
      element.setPointerCapture?.(event.pointerId)
      // 누르는 동안 시작된 글자 선택을 걷는다.
      window.getSelection()?.removeAllRanges()
    }
    element.scrollLeft = state.startLeft - dx
  }

  function handlePointerEnd(event: PointerEvent<HTMLElement>) {
    const state = drag.current
    if (!state || state.pointerId !== event.pointerId) return
    drag.current = null
    if (!state.isMoved) return
    isClickSwallowed.current = true
    setIsDragging(false)
    ref.current?.releasePointerCapture?.(event.pointerId)
  }

  function handleClickCapture(event: MouseEvent<HTMLElement>) {
    if (!isClickSwallowed.current) return
    isClickSwallowed.current = false
    event.preventDefault()
    event.stopPropagation()
  }

  function handleDragStart(event: DragEvent<HTMLElement>) {
    event.preventDefault()
  }

  return {
    isDragging,
    handlers: {
      onPointerDown: handlePointerDown,
      onPointerMove: handlePointerMove,
      onPointerUp: handlePointerEnd,
      onPointerCancel: handlePointerEnd,
      onClickCapture: handleClickCapture,
      onDragStart: handleDragStart,
    },
  }
}
