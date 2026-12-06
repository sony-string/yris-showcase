import { useEffect, useSyncExternalStore } from 'react'

const SCROLL_KEYS = new Set([
  ' ',
  'PageUp',
  'PageDown',
  'ArrowUp',
  'ArrowDown',
  'Home',
  'End',
])

// 지금 잠겨 있는가 — 잠근 쪽(경계 데모)과 멀리 떨어진 랜딩 스크롤 힌트가 같이 본다.
let isLockedNow = false
const listeners = new Set<() => void>()

function setLockedNow(value: boolean) {
  isLockedNow = value
  for (const listener of listeners) listener()
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** 어디선가 `useScrollLock`이 페이지 스크롤을 잠그고 있는가. */
export function useIsScrollLocked(): boolean {
  return useSyncExternalStore(
    subscribe,
    () => isLockedNow,
    () => false,
  )
}

/**
 * 켜져 있는 동안 페이지 스크롤을 무시한다 — 휠·터치 밀기·스크롤 키를 막고, 그래도 움직이면 켠 순간 위치로
 * 되돌린다.
 *
 * 손을 뗀 뒤 이어지는 관성 스크롤은 막을 이벤트가 없어, 되돌리기만 하면 관성과 다투며 화면이 흔들린다. 그래서
 * 문서 스크롤 영역을 잠시 닫아(`overflow: hidden`) 브라우저가 관성을 끊게 한다. 스크롤바 자리는
 * `scrollbar-gutter: stable`로 남겨 데스크톱에서 본문 폭이 흔들리지 않는다.
 */
export function useScrollLock(isLocked: boolean): void {
  useEffect(() => {
    if (!isLocked) return
    const top = window.scrollY
    const root = document.documentElement
    const { overflow, scrollbarGutter } = root.style
    root.style.scrollbarGutter = 'stable'
    root.style.overflow = 'hidden'
    const block = (event: Event) => event.preventDefault()
    const blockKey = (event: KeyboardEvent) => {
      if (SCROLL_KEYS.has(event.key)) event.preventDefault()
    }
    const pin = () => {
      if (window.scrollY !== top) window.scrollTo({ top, behavior: 'instant' })
    }
    const options = { passive: false } as const
    window.addEventListener('wheel', block, options)
    window.addEventListener('touchmove', block, options)
    window.addEventListener('keydown', blockKey)
    window.addEventListener('scroll', pin)
    setLockedNow(true)
    return () => {
      root.style.overflow = overflow
      root.style.scrollbarGutter = scrollbarGutter
      setLockedNow(false)
      window.removeEventListener('wheel', block)
      window.removeEventListener('touchmove', block)
      window.removeEventListener('keydown', blockKey)
      window.removeEventListener('scroll', pin)
    }
  }, [isLocked])
}
