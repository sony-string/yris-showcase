import { useEffect, useState } from 'react'

export interface UseInViewOptions {
  /** 한 번 들어오면 계속 「안」으로 둔다 — 진입 연출(Reveal)·한 번만 불러오기(메인 큐레이션 섹션)용. 기본 false. */
  once?: boolean
  /** IntersectionObserver `rootMargin` — 예: `'0px 0px -10% 0px'`(아래 10% 앞에서 판정). */
  rootMargin?: string
  /**
   * 요소가 이 비율(0~1) 이상 보여야 「안」이다. 기본 0(한 픽셀이라도 걸치면 안). 0.5면 절반 넘게 보일 때만
   * 안이고, 절반 밑으로 빠지면 다시 밖이다. 요소가 화면보다 커서 그 비율까지 보일 수 없으면 늘 밖이므로
   * 큰 요소에는 0을 쓴다.
   */
  threshold?: number
}

export interface InView<T extends Element> {
  /** 감시할 요소에 `ref={ref}`로 단다. */
  ref: (element: T | null) => void
  /** 지금 화면 안에 있는가. IntersectionObserver가 없는 환경이면 늘 true다. */
  isInView: boolean
}

/**
 * 요소가 화면 안에 있는가 — 랜딩의 목업 루프는 화면 안에서만 돌고 섹션은 들어올 때 한 번 떠오르며, 메인의 큐레이션 섹션은
 * 화면 가까이 왔을 때 카드를 한 번 불러온다.
 *
 * jsdom 스텁은 처음에 「밖」을 알린다(`src/test/intersection-observer.ts`) — 테스트는
 * `setIntersecting(true)`로 안에 들인다.
 */
export function useInView<T extends Element = HTMLElement>({
  once = false,
  rootMargin = '0px',
  threshold = 0,
}: UseInViewOptions = {}): InView<T> {
  const [element, setElement] = useState<T | null>(null)
  const [isIntersecting, setIsIntersecting] = useState(false)
  const isSupported = typeof IntersectionObserver === 'function'

  useEffect(() => {
    if (element === null || !isSupported) return
    const observer = new IntersectionObserver(
      (entries) => {
        const entry = entries.at(-1)
        if (!entry) return
        // `isIntersecting`은 한 픽셀만 걸쳐도 참이라 비율을 따로 본다 — 관찰 시작 직후 알림과 경계를
        // 넘는 알림이 모두 여기로 온다(경계 0을 함께 걸어 완전히 빠져나간 순간도 받는다).
        const isInside =
          entry.isIntersecting && entry.intersectionRatio >= threshold
        // `once`면 한 번 들어온 뒤 「밖」 알림을 받아도 되돌리지 않는다.
        setIsIntersecting((previous) =>
          once ? previous || isInside : isInside,
        )
        if (once && isInside) observer.disconnect()
      },
      { rootMargin, threshold: threshold > 0 ? [0, threshold] : 0 },
    )
    observer.observe(element)
    return () => observer.disconnect()
  }, [element, once, rootMargin, threshold, isSupported])

  return { ref: setElement, isInView: isSupported ? isIntersecting : true }
}
