import { useLayoutEffect, useRef, type RefObject } from 'react'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import type { Lanes } from './tier-board-state'

/** 다른 사람이 옮긴 작품이 새 자리로 미끄러지는 시간. */
const SLIDE_MS = 200

interface PagePoint {
  x: number
  y: number
}

function pagePoint(element: HTMLElement): PagePoint {
  const rect = element.getBoundingClientRect()
  return { x: rect.left + window.scrollX, y: rect.top + window.scrollY }
}

/**
 * 다른 사람의 이동을 보는 사람 화면에서 미끄러뜨린다(SPEC-FDH-392-board-web §2 「실시간 반영」) — 줄이 바뀌면 작품
 * 요소가 다른 줄에 새로 그려지므로, 그리기 직전 위치를 작품 ID로 기억해 두었다가 옛 자리에서 새 자리로 옮겨 보인다.
 * 움직임 줄이기 설정이면 바로 옮긴다.
 */
export function useSlideOnRemoteMove(
  containerRef: RefObject<HTMLElement | null>,
  slide: { itemId: number; seq: number } | null,
  lanes: Lanes,
) {
  const pointsRef = useRef(new Map<number, PagePoint>())
  const isReducedMotion = useMediaQuery('(prefers-reduced-motion: reduce)')

  // 아래 기억하기보다 먼저 돈다 — 기억해 둔 값이 아직 옛 자리다.
  useLayoutEffect(() => {
    const container = containerRef.current
    if (slide === null || container === null || isReducedMotion) return
    const element = container.querySelector<HTMLElement>(
      `[data-tier-item="${slide.itemId}"]`,
    )
    const before = pointsRef.current.get(slide.itemId)
    if (!element || !before || typeof element.animate !== 'function') return
    const after = pagePoint(element)
    const dx = before.x - after.x
    const dy = before.y - after.y
    if (dx === 0 && dy === 0) return
    element.animate(
      [
        { transform: `translate(${dx}px, ${dy}px)` },
        { transform: 'translate(0, 0)' },
      ],
      { duration: SLIDE_MS, easing: 'ease-out' },
    )
    // `slide`가 바뀔 때만 — 기억해 둔 위치·움직임 설정은 그 순간 값을 읽으면 된다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [slide])

  useLayoutEffect(() => {
    const container = containerRef.current
    if (container === null) return
    const points = new Map<number, PagePoint>()
    container
      .querySelectorAll<HTMLElement>('[data-tier-item]')
      .forEach((element) =>
        points.set(Number(element.dataset.tierItem), pagePoint(element)),
      )
    pointsRef.current = points
  }, [containerRef, lanes])
}
