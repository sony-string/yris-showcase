import {
  useRef,
  useState,
  type MouseEvent,
  type PointerEvent,
  type RefObject,
} from 'react'

/** 놓을 때 이만큼(px) 넘게 밀었으면 상태를 바꾼다. */
const TOGGLE_DISTANCE = 80
/** 놓기 직전 이보다 빠르면(px/ms) 거리와 상관없이 바꾼다 — 튕기기. */
const FLICK_SPEED = 0.5
/** 이만큼(px) 움직이기 전에는 끌기가 아니다 — 쪽 넘김 버튼 누름은 그대로 간다. */
const SLOP = 6
/** 놓은 뒤 자리를 찾아가는 시간(ms). */
const SETTLE_MS = 200
/** 밀기 직후 따라오는 click은 손잡이 누름이 아니다. */
const CLICK_AFTER_SWIPE_MS = 400

/** 탭만 남은 칸 · 바닥에 붙은 칸 · 화면 가득 펼친 칸 — 낮은 순서다. */
const POSITIONS = ['closed', 'open', 'full'] as const
export type TrayPosition = (typeof POSITIONS)[number]

/** 밀기가 끝난 뒤의 자리 — 한 번에 한 칸 옮긴다. `rise`·`speed`는 위로 갈 때 +고, 튕기기가 거리보다 먼저다. */
export function nextTrayPosition(
  position: TrayPosition,
  rise: number,
  speed: number,
): TrayPosition {
  const isFlick = Math.abs(speed) > FLICK_SPEED
  const isFar = Math.abs(rise) > TOGGLE_DISTANCE
  if (!isFlick && !isFar) return position
  const step = Math.sign(isFlick ? speed : rise)
  const index = POSITIONS.indexOf(position) + step
  return POSITIONS[Math.min(POSITIONS.length - 1, Math.max(0, index))]
}

interface Grab {
  pointerId: number
  startY: number
  startHeight: number
  lastY: number
  lastAt: number
  /** 마지막 움직임의 속도(px/ms, 위가 +). */
  speed: number
  isDragging: boolean
}

/**
 * 휴대폰 미선정 칸을 위로 밀어 화면 가득 펼치고 아래로 밀어 접으며, 더 내리면 `peekRef`까지만 남기고 닫는다 — 미는
 * 만큼 칸 높이가 따라오고, 놓으면 `nextTrayPosition`대로 자리를 찾는다. 돌려준 `handlers`를 손잡이·칸 머리에
 * 단다(`touch-none`이어야 브라우저가 스크롤·당겨서 새로고침으로 가져가지 않는다). 손잡이 버튼은 `toggle`로 같은
 * 일을 한다. 닫힌 칸의 내용은 그리지 않되(`isBodyShown`), 움직이는 동안에는 그린다 — 넘치는 내용은 화면 밖이다.
 */
export function useTraySheet(
  sheetRef: RefObject<HTMLElement | null>,
  peekRef: RefObject<HTMLElement | null>,
) {
  const [position, setPosition] = useState<TrayPosition>('open')
  const [isMoving, setIsMoving] = useState(false)
  const grabRef = useRef<Grab | null>(null)
  const openHeightRef = useRef(0)
  const swipedAtRef = useRef<number | null>(null)

  // 높이는 매 프레임 바뀌는 값이라 렌더를 거치지 않고 칸 요소에 바로 쓴다. 펼친 칸은 top이 붙어 있어 풀어 준다.
  function place(height: number, isAnimated: boolean) {
    const sheet = sheetRef.current
    if (sheet === null) return
    sheet.style.transition = isAnimated
      ? `height ${SETTLE_MS}ms var(--ease-standard)`
      : 'none'
    sheet.style.top = 'auto'
    sheet.style.height = `${height}px`
  }

  function release() {
    const sheet = sheetRef.current
    if (sheet === null) return
    sheet.style.transition = ''
    sheet.style.top = ''
    sheet.style.height = ''
  }

  // 닫힌 칸의 높이 — 안전 영역이 끼는 아래 여백까지 실제 값으로 잰다.
  function closedHeight(): number {
    const sheet = sheetRef.current
    const peek = peekRef.current
    if (sheet === null || peek === null) return 0
    return (
      peek.getBoundingClientRect().bottom -
      sheet.getBoundingClientRect().top +
      parseFloat(getComputedStyle(sheet).paddingBottom)
    )
  }

  function settle(next: TrayPosition) {
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      setPosition(next)
      setIsMoving(false)
      release()
      return
    }
    setIsMoving(true)
    const heights = {
      closed: closedHeight(),
      open: openHeightRef.current,
      full: window.innerHeight,
    }
    place(heights[next], true)
    setTimeout(() => {
      setPosition(next)
      setIsMoving(false)
      release()
    }, SETTLE_MS)
  }

  function rememberOpenHeight() {
    if (position === 'open') {
      openHeightRef.current = sheetRef.current?.offsetHeight ?? 0
    }
  }

  function handlePointerDown(event: PointerEvent<HTMLElement>) {
    if (!event.isPrimary) return
    rememberOpenHeight()
    grabRef.current = {
      pointerId: event.pointerId,
      startY: event.clientY,
      startHeight: sheetRef.current?.offsetHeight ?? 0,
      lastY: event.clientY,
      lastAt: event.timeStamp,
      speed: 0,
      isDragging: false,
    }
  }

  function handlePointerMove(event: PointerEvent<HTMLElement>) {
    const grab = grabRef.current
    if (grab === null || grab.pointerId !== event.pointerId) return
    const rise = grab.startY - event.clientY
    if (!grab.isDragging && Math.abs(rise) < SLOP) return
    grab.isDragging = true
    setIsMoving(true)
    const elapsed = event.timeStamp - grab.lastAt
    if (elapsed > 0) grab.speed = (grab.lastY - event.clientY) / elapsed
    grab.lastY = event.clientY
    grab.lastAt = event.timeStamp
    const height = Math.min(
      window.innerHeight,
      Math.max(closedHeight(), grab.startHeight + rise),
    )
    place(height, false)
  }

  function finish(event: PointerEvent<HTMLElement>, isCancelled: boolean) {
    const grab = grabRef.current
    if (grab === null || grab.pointerId !== event.pointerId) return
    grabRef.current = null
    if (!grab.isDragging) return
    swipedAtRef.current = event.timeStamp
    settle(
      isCancelled
        ? position
        : nextTrayPosition(position, grab.startY - grab.lastY, grab.speed),
    )
  }

  function isSwipeClick(clickedAt: number): boolean {
    const swipedAt = swipedAtRef.current
    swipedAtRef.current = null
    return swipedAt !== null && clickedAt - swipedAt < CLICK_AFTER_SWIPE_MS
  }

  function toggle(event: MouseEvent<HTMLElement>) {
    if (isSwipeClick(event.timeStamp)) return
    rememberOpenHeight()
    settle(position === 'open' ? 'full' : 'open')
  }

  /** 닫힌 칸의 탭을 누르면 연다. */
  function reveal() {
    if (!isSwipeClick(performance.now()) && position === 'closed') {
      settle('open')
    }
  }

  /** 밀 수 없는 사람의 닫기 — 칸이 열려 있을 때만 있는 버튼이 쓴다. */
  function close() {
    rememberOpenHeight()
    settle('closed')
  }

  return {
    position,
    isBodyShown: position !== 'closed' || isMoving,
    toggle,
    reveal,
    close,
    handlers: {
      onPointerDown: handlePointerDown,
      onPointerMove: handlePointerMove,
      onPointerUp: (event: PointerEvent<HTMLElement>) => finish(event, false),
      onPointerCancel: (event: PointerEvent<HTMLElement>) =>
        finish(event, true),
    },
  }
}
