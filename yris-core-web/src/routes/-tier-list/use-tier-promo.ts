import { useCallback, useEffect, useRef, useState, type RefObject } from 'react'
import type { TierPromoTrigger } from '@/lib/analytics'
import type { TierItem } from '@/schemas/tier-list'

export interface TierPromoTarget {
  /** 고를 때마다 다르다 — 띠를 새로 그려 보이는 시간을 처음부터 센다. */
  key: number
  animeId: number
  title: string
  posterUrl: string | null
  trigger: TierPromoTrigger
}

/**
 * 작품 홍보 띠의 대상(SPEC-FDH-392-board-web §2 「작품 홍보 띠」) — 누르거나 옮겨 놓은 작품 가운데 가이드 작품이
 * 이어진 것. 한 번에 하나이고, 같은 작품은 이 티어표에서 한 번이며, 닫으면 이 티어표에서는 더 고르지 않는다. 무엇을
 * 권할지(같이보기·가이드)는 띠가 정한다.
 *
 * 누름은 판에서 click을 한 번에 받는다 — 드래그가 시작된 누름은 @dnd-kit이 뒤따르는 click을 막아 여기 오지 않는다.
 * 옮겨 놓음은 판이 이동을 보낸 뒤 `promote`를 부른다.
 */
export function useTierPromo(
  containerRef: RefObject<HTMLElement | null>,
  items: readonly TierItem[],
) {
  const [target, setTarget] = useState<TierPromoTarget | null>(null)
  const shownRef = useRef(new Set<number>())
  const isDismissedRef = useRef(false)
  const keyRef = useRef(0)

  const promote = useCallback(
    (itemId: number, trigger: TierPromoTrigger) => {
      const item = items.find((candidate) => candidate.id === itemId)
      const animeId = item?.animeId
      if (
        item === undefined ||
        animeId == null ||
        isDismissedRef.current ||
        shownRef.current.has(animeId)
      ) {
        return
      }
      shownRef.current.add(animeId)
      keyRef.current += 1
      setTarget({
        key: keyRef.current,
        animeId,
        title: item.title,
        posterUrl: item.posterUrl,
        trigger,
      })
    },
    [items],
  )

  useEffect(() => {
    const container = containerRef.current
    if (container === null) return
    function handleCardClick(event: MouseEvent) {
      const card =
        event.target instanceof Element
          ? event.target.closest('[data-tier-item]')
          : null
      if (card === null) return
      promote(Number(card.getAttribute('data-tier-item')), 'tap')
    }
    container.addEventListener('click', handleCardClick)
    return () => container.removeEventListener('click', handleCardClick)
  }, [containerRef, promote])

  const hide = useCallback(() => setTarget(null), [])
  const dismiss = useCallback(() => {
    isDismissedRef.current = true
    setTarget(null)
  }, [])
  return { target, promote, hide, dismiss }
}
