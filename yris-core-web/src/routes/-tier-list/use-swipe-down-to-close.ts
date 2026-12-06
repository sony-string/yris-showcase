import { useRef, type PointerEvent, type RefObject } from 'react'

/** 놓을 때 이만큼(px) 넘게 내려와 있으면 닫는다. */
const CLOSE_DISTANCE = 120
/** 놓기 직전 아래로 이보다 빠르면(px/ms) 거리와 상관없이 닫는다 — 튕겨 닫기. */
const FLICK_SPEED = 0.5
/** 이만큼(px) 움직이기 전에는 끌기가 아니다 — 윗단의 닫기 버튼 누름은 그대로 간다. */
const SLOP = 6
/** 놓은 뒤 닫히거나 제자리로 돌아가는 시간(ms). */
const SETTLE_MS = 200

interface Grab {
  pointerId: number
  startY: number
  lastY: number
  lastAt: number
  /** 마지막 움직임의 속도(px/ms, 아래가 +). */
  speed: number
  isDragging: boolean
}

/**
 * 시트 윗단을 아래로 끌어 닫는다(SPEC-FDH-392-social-web §2 「댓글 보기」) — 끄는 만큼 시트가 따라 내려가고, 놓을
 * 때 충분히 내렸거나 빠르게 튕겼으면 아래로 내려 닫고 아니면 제자리로 돌린다. 돌려준 핸들러를 윗단에 단다(`touch-none`
 * 이어야 브라우저가 스크롤·당겨서 새로고침으로 가져가지 않는다). 터치는 누른 요소가 포인터를 잡고 있어 윗단 밖으로
 * 나가도 움직임이 온다.
 */
export function useSwipeDownToClose(
  sheetRef: RefObject<HTMLElement | null>,
  onClose: () => void,
) {
  const grabRef = useRef<Grab | null>(null)

  // 시트 위치는 매 프레임 바뀌는 값이라 렌더를 거치지 않고 시트 요소에 바로 쓴다.
  function place(offset: string, isAnimated: boolean) {
    const sheet = sheetRef.current
    if (sheet === null) return
    sheet.style.transition = isAnimated
      ? `transform ${SETTLE_MS}ms var(--ease-standard)`
      : 'none'
    sheet.style.transform = offset === '0px' ? '' : `translateY(${offset})`
  }

  function handlePointerDown(event: PointerEvent<HTMLElement>) {
    if (!event.isPrimary) return
    grabRef.current = {
      pointerId: event.pointerId,
      startY: event.clientY,
      lastY: event.clientY,
      lastAt: event.timeStamp,
      speed: 0,
      isDragging: false,
    }
  }

  function handlePointerMove(event: PointerEvent<HTMLElement>) {
    const grab = grabRef.current
    if (grab === null || grab.pointerId !== event.pointerId) return
    const distance = Math.max(0, event.clientY - grab.startY)
    if (!grab.isDragging && distance < SLOP) return
    grab.isDragging = true
    const elapsed = event.timeStamp - grab.lastAt
    if (elapsed > 0) grab.speed = (event.clientY - grab.lastY) / elapsed
    grab.lastY = event.clientY
    grab.lastAt = event.timeStamp
    place(`${distance}px`, false)
  }

  /** 떼면 닫을지 정하고, 브라우저가 끊으면(취소) 제자리로 돌린다. */
  function finish(event: PointerEvent<HTMLElement>, isCancelled: boolean) {
    const grab = grabRef.current
    if (grab === null || grab.pointerId !== event.pointerId) return
    grabRef.current = null
    if (!grab.isDragging) return
    const isClosing =
      !isCancelled &&
      (grab.lastY - grab.startY > CLOSE_DISTANCE || grab.speed > FLICK_SPEED)
    if (!isClosing) {
      place('0px', true)
    } else if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      onClose()
    } else {
      place('100%', true)
      setTimeout(onClose, SETTLE_MS)
    }
  }

  return {
    onPointerDown: handlePointerDown,
    onPointerMove: handlePointerMove,
    onPointerUp: (event: PointerEvent<HTMLElement>) => finish(event, false),
    onPointerCancel: (event: PointerEvent<HTMLElement>) => finish(event, true),
  }
}
