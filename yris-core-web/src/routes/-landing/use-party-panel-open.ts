import { useEffect, useState } from 'react'
import { useReducedMotion } from './use-reduced-motion'

export interface PartyPanelOpen {
  /** 여는 선 — 플레이어 높이 85% 자리의 1px 표식에 단다. */
  openMarkRef: (element: HTMLElement | null) => void
  /** 닫는 선 — 플레이어 높이 40% 자리의 1px 표식에 단다. */
  closeMarkRef: (element: HTMLElement | null) => void
  isOpen: boolean
}

/**
 * 같이보기 패널을 여닫는 경계 — 플레이어가 화면에 거의 다 들어오면 열고, 위로 되돌아가 플레이어가
 * 절반 넘게 아래로 빠지면 닫는다. 여는 선(85%)과 닫는 선(40%)을 달리 둬 경계에서 떨지 않는다.
 *
 * 표식이 화면 안에 있거나 화면 위로 지나갔으면 「넘었다」로 본다 — 빠르게 지나쳐 내려가도 열린 채다.
 * 움직임 줄이기면 처음부터 열린 완성 상태다. IntersectionObserver가 없는 환경도 열어 둔다.
 */
export function usePartyPanelOpen(): PartyPanelOpen {
  const isReducedMotion = useReducedMotion()
  const [openMark, setOpenMark] = useState<HTMLElement | null>(null)
  const [closeMark, setCloseMark] = useState<HTMLElement | null>(null)
  const [isOpen, setIsOpen] = useState(false)
  const isSupported = typeof IntersectionObserver === 'function'

  useEffect(() => {
    if (openMark === null || closeMark === null || !isSupported) return
    const passed = new Map<Element, boolean>()
    const observer = new IntersectionObserver((entries) => {
      for (const entry of entries) passed.set(entry.target, hasPassed(entry))
      if (passed.get(openMark) === true) setIsOpen(true)
      else if (passed.get(closeMark) === false) setIsOpen(false)
    })
    observer.observe(openMark)
    observer.observe(closeMark)
    return () => observer.disconnect()
  }, [openMark, closeMark, isSupported])

  return {
    openMarkRef: setOpenMark,
    closeMarkRef: setCloseMark,
    isOpen: isOpen || isReducedMotion || !isSupported,
  }
}

/** 표식이 화면 안이거나 이미 화면 위로 지나갔는가. jsdom 스텁은 상자를 주지 않는다(교차만 본다). */
function hasPassed(entry: IntersectionObserverEntry): boolean {
  if (entry.isIntersecting) return true
  const box: DOMRectReadOnly | undefined = entry.boundingClientRect
  if (box === undefined) return false
  return box.bottom <= (entry.rootBounds?.top ?? 0)
}
