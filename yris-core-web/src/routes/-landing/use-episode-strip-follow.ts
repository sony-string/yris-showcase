import { useEffect, useRef, type RefObject } from 'react'

interface UseEpisodeStripFollowOptions {
  viewportRef: RefObject<HTMLDivElement | null>
  /** 따라갈 x(띠 왼쪽 끝 기준 px) — 손잡이 자리. */
  x: number
  /** 끄는 중이면 바로 붙고(부드러운 스크롤이 손가락을 쫓아가며 밀리지 않게), 아니면 부드럽게 간다. */
  isImmediate: boolean
  /** 손잡이 오른쪽에 늘 남길 폭(px) — 다음 칸(「N화도 봤어요?」 단추)이 잘리지 않게. */
  ahead: number
}

/** 손잡이가 뷰포트 가장자리 안쪽에 오도록 민다. 이미 안쪽이면 그대로 둔다. */
function follow(
  viewport: HTMLDivElement,
  x: number,
  ahead: number,
  behavior: ScrollBehavior,
) {
  const width = viewport.clientWidth
  if (width === 0) return
  const margin = Math.min(width / 4, 160)
  const end = Math.min(Math.max(margin, ahead), width / 2)
  const start = viewport.scrollLeft
  let target: number | null = null
  if (x < start + margin) target = x - margin
  else if (x > start + width - end) target = x - width + end
  if (target === null) return
  // 손잡이가 첫 화면 폭 안에 들면 끝까지 되감는다 — 첫 배치 때 폭이 덜 잡혔거나, 스크롤 연동이 3화에서 1화로
  // 되돌아올 때 조금 밀린 채로 1화가 잘려 남지 않게.
  const left = target < margin || x <= width - end ? 0 : target
  if (typeof viewport.scrollTo === 'function') {
    viewport.scrollTo({ left, behavior })
  } else {
    viewport.scrollLeft = left
  }
}

/**
 * 회차 띠 뷰포트를 손잡이 근처로 가로 스크롤한다 — 손잡이가 뷰포트 가장자리(왼쪽은 폭의 1/4·최대 160px,
 * 오른쪽은 다음 칸 하나가 들어갈 `ahead`·최대 폭의 절반) 안쪽에 있으면 그대로 두고, 밖으로 나가면 그만큼만
 * 민다. 뷰포트 폭이 바뀌어도(첫 배치·창 크기·회전) 다시 맞춘다.
 *
 * 뷰포트 자신의 `scrollLeft`만 바꾼다 — `scrollIntoView`처럼 페이지 세로 스크롤을 건드리지 않는다
 * (자동 진행이 화면 밖에서 돌아도 페이지가 끌려가지 않는다). 레이아웃이 없는 환경(jsdom)은 건너뛴다.
 */
export function useEpisodeStripFollow({
  viewportRef,
  x,
  isImmediate,
  ahead,
}: UseEpisodeStripFollowOptions): void {
  // 폭 변화 감시는 마지막 x로 맞춘다 — 감시자를 x마다 새로 걸지 않는다.
  const xRef = useRef(x)
  const hasPlacedRef = useRef(false)

  useEffect(() => {
    xRef.current = x
    const isFirst = !hasPlacedRef.current
    hasPlacedRef.current = true
    const viewport = viewportRef.current
    if (viewport === null) return
    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)')
    const isInstant = isFirst || isImmediate || reduced.matches
    follow(viewport, x, ahead, isInstant ? 'auto' : 'smooth')
  }, [viewportRef, x, isImmediate, ahead])

  useEffect(() => {
    const viewport = viewportRef.current
    if (viewport === null || typeof ResizeObserver !== 'function') return
    // 첫 배치와 폭 변화는 미끄러지지 않고 바로 선다(페이지를 열자마자 띠가 흐르면 산만하다).
    const observer = new ResizeObserver(() =>
      follow(viewport, xRef.current, ahead, 'auto'),
    )
    observer.observe(viewport)
    return () => observer.disconnect()
  }, [viewportRef, ahead])
}
