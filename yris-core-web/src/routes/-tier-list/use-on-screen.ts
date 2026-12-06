import { useEffect, useState } from 'react'

/** 요소가 화면에 보이는가 — 돌려준 ref를 요소에 단다. `rootMargin`으로 화면 위에 붙은 머리 자리를 뺀다. */
export function useOnScreen(rootMargin: string) {
  const [element, setElement] = useState<Element | null>(null)
  const [isOnScreen, setIsOnScreen] = useState(true)

  useEffect(() => {
    if (element === null) return
    const observer = new IntersectionObserver(
      (entries) => setIsOnScreen(entries.some((entry) => entry.isIntersecting)),
      { rootMargin },
    )
    observer.observe(element)
    return () => observer.disconnect()
  }, [element, rootMargin])

  return [setElement, isOnScreen] as const
}
