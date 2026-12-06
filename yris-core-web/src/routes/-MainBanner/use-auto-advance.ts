import { useEffect, useRef, useState } from 'react'
import type { FocusEvent, PointerEvent } from 'react'
import { useMediaQuery } from '@astryxdesign/core/hooks'

/** 손을 뗀 뒤 자동 넘김을 다시 켜기까지 — 스와이프로 넘긴 장을 읽을 틈을 둔다. */
const TOUCH_GRACE_MS = 5_000

/** 키보드로 온 초점인가 — 마우스 클릭으로 버튼에 남은 초점은 넘김을 멈추지 않는다. */
function isKeyboardFocus(target: Element): boolean {
  try {
    return target.matches(':focus-visible')
  } catch {
    return true
  }
}

/**
 * 메인 공지 배너 자동 넘김 (SPEC-FDH-391 §6 · NFR-4) — 지금 장 순번과 일시정지를 쥐고, 멈춤 조건이
 * 하나도 없을 때만 `intervalMs`마다 다음 장(마지막 다음은 첫 장)으로 넘긴다.
 *
 * 멈춤 조건: 2장 미만 · 동작 줄이기 · 일시정지 · 마우스가 위에 있음 · 키보드 초점이 안에 있음 ·
 * 터치 중(손을 뗀 뒤 5초까지) · 탭이 숨음. 손으로 장을 옮기면 타이머가 그 장에서 다시 시작한다.
 * 위 넷은 돌려주는 `handlers`를 캐러셀 바깥 요소에 펴서 받는다.
 */
export function useAutoAdvance(
  count: number,
  { intervalMs }: { intervalMs: number },
) {
  const isReducedMotion = useMediaQuery('(prefers-reduced-motion: reduce)')
  const [index, setIndex] = useState(0)
  const [isPaused, setIsPaused] = useState(false)
  const [isHovered, setIsHovered] = useState(false)
  const [isFocused, setIsFocused] = useState(false)
  const [isTouching, setIsTouching] = useState(false)
  const [isHidden, setIsHidden] = useState(
    () => document.visibilityState === 'hidden',
  )
  const touchTimer = useRef<ReturnType<typeof setTimeout>>(undefined)

  const current = count === 0 ? 0 : Math.min(index, count - 1)
  const isRunning =
    count >= 2 &&
    !isReducedMotion &&
    !isPaused &&
    !isHovered &&
    !isFocused &&
    !isTouching &&
    !isHidden

  useEffect(() => {
    function handleVisibilityChange() {
      setIsHidden(document.visibilityState === 'hidden')
    }
    document.addEventListener('visibilitychange', handleVisibilityChange)
    return () => {
      document.removeEventListener('visibilitychange', handleVisibilityChange)
      clearTimeout(touchTimer.current)
    }
  }, [])

  useEffect(() => {
    if (!isRunning) return
    const timer = setTimeout(() => setIndex((current + 1) % count), intervalMs)
    return () => clearTimeout(timer)
  }, [isRunning, current, count, intervalMs])

  function handleTouchEnd(event: PointerEvent) {
    if (event.pointerType !== 'touch') return
    clearTimeout(touchTimer.current)
    touchTimer.current = setTimeout(() => setIsTouching(false), TOUCH_GRACE_MS)
  }

  return {
    index: current,
    goTo: (next: number) => setIndex(((next % count) + count) % count),
    isRunning,
    isPaused,
    isReducedMotion,
    togglePause: () => setIsPaused((paused) => !paused),
    handlers: {
      // 마우스만 센다 — 터치 탭도 호환 mouseenter를 쏘는데 mouseleave는 밖을 다시 탭할 때까지 안 와서 멈춘 채 남는다.
      onPointerEnter: (event: PointerEvent) => {
        if (event.pointerType === 'mouse') setIsHovered(true)
      },
      onPointerLeave: (event: PointerEvent) => {
        if (event.pointerType === 'mouse') setIsHovered(false)
      },
      onFocus: (event: FocusEvent<HTMLElement>) => {
        if (isKeyboardFocus(event.target)) setIsFocused(true)
      },
      onBlur: (event: FocusEvent<HTMLElement>) => {
        if (!event.currentTarget.contains(event.relatedTarget)) {
          setIsFocused(false)
        }
      },
      onPointerDown: (event: PointerEvent) => {
        if (event.pointerType !== 'touch') return
        clearTimeout(touchTimer.current)
        setIsTouching(true)
      },
      onPointerUp: handleTouchEnd,
      onPointerCancel: handleTouchEnd,
    },
  }
}
