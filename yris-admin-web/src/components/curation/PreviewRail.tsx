import { useCallback, useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

interface PreviewRailProps {
  /** 화살표 이름에 붙는 줄 이름 — 보통 섹션 제목이다. */
  label: string
  children: ReactNode
}

/** 밀 수 있는 방향 — 끝에 닿은 쪽은 화살표를 아예 그리지 않는다. */
interface RailEdges {
  canSlideBack: boolean
  canSlideForward: boolean
}

const ARROW_CLASS =
  'border-border bg-surface text-primary absolute top-1/2 z-10 grid h-9 w-9 -translate-y-1/2 place-items-center rounded-full border text-[18px] leading-none opacity-0 shadow-md transition-opacity group-hover:opacity-100 focus-visible:opacity-100'

/**
 * 카드 한 줄을 가로로 미는 자리.
 *
 * 넘치는 카드를 줄바꿈으로 흘리지 않고 한 줄에 둔 채 민다 — 메인에서 한 줄에 몇 개가 걸리고
 * 그다음이 무엇인지가 그대로 보여야 순서를 손볼 수 있다. 화살표는 커서가 줄 위에 올라왔을
 * 때만 나타나 카드를 가리지 않고, 밀 수 있는 쪽에만 뜬다.
 *
 * 스크롤 자체는 브라우저 것을 그대로 쓴다(트랙패드·휠·스크롤바). 화살표는 마우스 하나로
 * 다음 폭까지 밀어 주는 지름길일 뿐이라, 초점을 받는 버튼으로 두어 키보드에서도 눌린다.
 */
export function PreviewRail({ label, children }: PreviewRailProps) {
  const viewport = useRef<HTMLDivElement>(null)
  const [edges, setEdges] = useState<RailEdges>({
    canSlideBack: false,
    canSlideForward: false,
  })

  const syncEdges = useCallback(() => {
    const node = viewport.current
    if (!node) return
    // 1px은 소수점 폭이 남긴 찌꺼기다 — 끝에 닿았는데 화살표가 남지 않게 버린다.
    const canSlideBack = node.scrollLeft > 1
    const canSlideForward =
      node.scrollWidth - node.clientWidth - node.scrollLeft > 1
    setEdges((current) =>
      current.canSlideBack === canSlideBack &&
      current.canSlideForward === canSlideForward
        ? current
        : { canSlideBack, canSlideForward },
    )
  }, [])

  // 카드가 늘고 줄 때마다 다시 잰다 — 렌더 뒤 상태가 같으면 그대로 두므로 되돌지 않는다.
  useEffect(syncEdges)

  // 창 폭이 바뀌면 카드 폭도 함께 바뀐다 — 렌더 없이 넘침이 생기거나 사라지는 유일한 경우다.
  useEffect(() => {
    const node = viewport.current
    if (!node || typeof ResizeObserver === 'undefined') return

    const observer = new ResizeObserver(syncEdges)
    observer.observe(node)
    return () => observer.disconnect()
  }, [syncEdges])

  function slide(direction: -1 | 1) {
    const node = viewport.current
    if (!node || typeof node.scrollBy !== 'function') return
    node.scrollBy({ left: direction * node.clientWidth, behavior: 'smooth' })
  }

  return (
    <div className="group relative">
      <div
        ref={viewport}
        onScroll={syncEdges}
        className="flex gap-4 overflow-x-auto pb-1"
      >
        {children}
      </div>

      {edges.canSlideBack && (
        <button
          type="button"
          aria-label={`${label} 이전 카드`}
          onClick={() => slide(-1)}
          className={`${ARROW_CLASS} left-1`}
        >
          ‹
        </button>
      )}
      {edges.canSlideForward && (
        <button
          type="button"
          aria-label={`${label} 다음 카드`}
          onClick={() => slide(1)}
          className={`${ARROW_CLASS} right-1`}
        >
          ›
        </button>
      )}
    </div>
  )
}
