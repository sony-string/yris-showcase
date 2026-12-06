import { useEffect, useRef, useState, useSyncExternalStore } from 'react'
import type { KeyboardEvent, PointerEvent } from 'react'
import { useTranslation } from 'react-i18next'
import {
  CHAT_PANEL_DEFAULT_WIDTH,
  clampChatPanelWidth,
  useChatPanelStore,
} from '@/stores/chat-panel-store'

/** 방향키 한 번에 움직이는 폭(px). */
const KEY_STEP = 16

function subscribeToViewport(notify: () => void): () => void {
  const handleResize = () => {
    // 창이 줄어 상한이 폭보다 작아지면 폭을 상한에 맞춘다 — 같은 값을 다시 넣어 가두기만 한다.
    const { width, setWidth } = useChatPanelStore.getState()
    setWidth(width)
    notify()
  }
  window.addEventListener('resize', handleResize)
  return () => window.removeEventListener('resize', handleResize)
}

/**
 * 패널 폭 조절 손잡이 (Figma `resize/line` 4059:1670 · `resize/grip` 4059:1671 · SD-9 개정 ②).
 *
 * 데스크톱 도킹 패널의 왼쪽 경계다 — 왼쪽으로 끌면 패널이 넓어지고 가이드가 그만큼 좁아진다.
 * 기본 폭보다 좁힐 수 없고 상한은 720과 화면 폭 절반 중 작은 쪽이다. 좌우 방향키로도 움직인다.
 * 모바일 시트에는 없다. 평소에는 경계선뿐이고, 가리키거나 초점이 오거나 끄는 동안 선과 손잡이가 보인다.
 */
export function ChatResizeHandle() {
  const { t } = useTranslation()
  const width = useChatPanelStore((state) => state.width)
  const setWidth = useChatPanelStore((state) => state.setWidth)
  const viewportWidth = useSyncExternalStore(
    subscribeToViewport,
    () => window.innerWidth,
  )
  const [isDragging, setIsDragging] = useState(false)
  /** 잡은 순간의 포인터 자리와 폭 — 끄는 동안의 폭은 여기서 움직인 거리만큼이다. */
  const grabRef = useRef<{ x: number; width: number } | null>(null)

  // 끄는 동안 가이드 본문의 글자가 선택되지 않게 한다.
  useEffect(() => {
    if (!isDragging) return
    document.body.style.userSelect = 'none'
    return () => {
      document.body.style.userSelect = ''
    }
  }, [isDragging])

  function handlePointerDown(event: PointerEvent<HTMLDivElement>) {
    event.currentTarget.setPointerCapture(event.pointerId)
    grabRef.current = { x: event.clientX, width }
    setIsDragging(true)
  }

  function handlePointerMove(event: PointerEvent<HTMLDivElement>) {
    const grab = grabRef.current
    // 패널이 화면 오른쪽에 붙어 있다 — 잡은 자리에서 왼쪽으로 끈 만큼 넓어진다.
    if (grab !== null) setWidth(grab.width + grab.x - event.clientX)
  }

  // 포인터를 떼든 취소되든 잡기가 풀리면 끝난다 — 이 사건 하나로 받아야 풀림을 놓쳐 글자 선택
  // 막기가 남는 일이 없다.
  function handleRelease() {
    grabRef.current = null
    setIsDragging(false)
  }

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === 'ArrowLeft') setWidth(width + KEY_STEP)
    else if (event.key === 'ArrowRight') setWidth(width - KEY_STEP)
    else return
    event.preventDefault()
  }

  const isShown = isDragging ? 'opacity-100' : 'opacity-0'
  return (
    // 값이 있고 초점을 받는 separator는 위젯이다(창 나누개) — 정적 구분선용 규칙이 이를 가리지 못한다.
    // eslint-disable-next-line jsx-a11y/no-noninteractive-element-interactions
    <div
      role="separator"
      aria-orientation="vertical"
      aria-label={t('chat.resize.label')}
      aria-valuemin={CHAT_PANEL_DEFAULT_WIDTH}
      aria-valuemax={clampChatPanelWidth(Infinity, viewportWidth)}
      aria-valuenow={width}
      // eslint-disable-next-line jsx-a11y/no-noninteractive-tabindex
      tabIndex={0}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onLostPointerCapture={handleRelease}
      onKeyDown={handleKeyDown}
      className="group absolute inset-y-0 -left-1 z-20 hidden w-2 cursor-col-resize touch-none outline-none lg:block"
    >
      <span
        aria-hidden
        className={`bg-accent absolute inset-y-0 left-0.75 w-0.5 group-hover:opacity-100 group-focus-visible:opacity-100 ${isShown}`}
      />
      <span
        aria-hidden
        className={`bg-accent absolute top-1/2 left-px h-11 w-1.5 -translate-y-1/2 rounded-full group-hover:opacity-100 group-focus-visible:opacity-100 ${isShown}`}
      />
    </div>
  )
}
