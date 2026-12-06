import { useEffect } from 'react'

/** 화면을 다 덮는 창이 떠 있는 동안 뒤 페이지가 같이 스크롤되지 않게 막는다. */
export function useLockPageScroll(isLocked: boolean) {
  useEffect(() => {
    if (!isLocked) return
    const root = document.documentElement
    const previous = root.style.overflow
    root.style.overflow = 'hidden'
    return () => {
      root.style.overflow = previous
    }
  }, [isLocked])
}
