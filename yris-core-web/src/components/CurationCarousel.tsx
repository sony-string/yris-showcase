import { useEffect, useRef, useState } from 'react'
import type { CSSProperties, ReactNode, RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import { Carousel } from '@astryxdesign/core/Carousel'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import { ThinChevronIcon } from '@/components/CowatchIcons'
import { scrollRemains } from '@/lib/scroll-hint'

/** 좁은 화면 — 큐레이션 카드가 한 장씩 보이는 폭. 꺾쇠를 표시로만 두고 줄을 한 번 밀어 보인다. */
export const CURATION_NARROW_QUERY = '(max-width: 767.98px)'

/** 흐림 폭 — 좁은 화면은 다음 카드가 걸친 만큼, 넓은 화면은 카드 끝이 충분히 흐려 보이는 만큼. */
const FADE_PX = { narrow: 56, wide: 80 } as const
/** 처음 보일 때 줄을 미는 거리. */
const NUDGE_PX = 56

/**
 * 큐레이션 한 줄의 캐러셀 — 줄이 넘친 쪽 가장자리를 흐리고 그 안에 꺾쇠를 둬 「카드가 더 있다」를 알린다
 * (PRD-FDH-351 FR-2·FR-3·FR-5).
 *
 * Astryx `Carousel`도 흐림과 둥근 이전·다음 버튼을 그리지만 흐림 폭이 4px로 고정이고 버튼 모양이 방 배너
 * 꺾쇠와 달라 둘 다 끄고(`hasEdgeFade`·`hasButtons`) 같은 판정을 여기서 다시 해 그린다. 좁은 화면 꺾쇠는
 * 표시만 하고 터치를 카드로 통과시킨다 — 걸쳐 보이는 다음 카드와 함께 단서가 된다(SD-3 — 카드 폭은
 * `CurationCard`). 넓은 화면 꺾쇠는 누르면 넘기는 버튼이다.
 */
interface CurationCarouselProps {
  'aria-label': string
  children: ReactNode
}

export function CurationCarousel({
  'aria-label': ariaLabel,
  children,
}: CurationCarouselProps) {
  const rootRef = useRef<HTMLDivElement>(null)
  const isNarrow = useMediaQuery(CURATION_NARROW_QUERY)
  const isReducedMotion = useMediaQuery('(prefers-reduced-motion: reduce)')
  const { before, after } = useScrollerRemains(rootRef)
  useFirstViewNudge(rootRef, isNarrow && !isReducedMotion)

  const fade = isNarrow ? FADE_PX.narrow : FADE_PX.wide
  const mask = `linear-gradient(to right, transparent 0, #000 ${before ? fade : 0}px, #000 calc(100% - ${after ? fade : 0}px), transparent 100%)`

  return (
    <div className="relative">
      <Carousel
        ref={rootRef}
        gap={4}
        hasSnap
        hasEdgeFade={false}
        hasButtons={false}
        aria-label={ariaLabel}
        // 스크롤 영역(Carousel 안쪽 첫 자식 — 키보드 초점을 받는 tabindex 요소)에 마스크를 건다.
        className="[&>[tabindex]]:[mask-image:var(--curation-mask)] [&>[tabindex]]:[-webkit-mask-image:var(--curation-mask)]"
        style={{ '--curation-mask': mask } as CSSProperties}
      >
        {children}
      </Carousel>
      <EdgeChevron
        direction="left"
        isShown={before}
        isNarrow={isNarrow}
        rootRef={rootRef}
      />
      <EdgeChevron
        direction="right"
        isShown={after}
        isNarrow={isNarrow}
        rootRef={rootRef}
      />
    </div>
  )
}

interface EdgeChevronProps {
  direction: 'left' | 'right'
  isShown: boolean
  isNarrow: boolean
  rootRef: RefObject<HTMLDivElement | null>
}

/**
 * 흐림 띠 안의 꺾쇠 — 띠와 같은 폭에 바깥 끝 가까이 둔다. 남은 카드가 없는 쪽은 투명하게 감춘다.
 * 좁은 화면은 장식(`aria-hidden` · 터치 통과), 넓은 화면은 Astryx 버튼과 같은 이름·넘김 폭의 버튼이다.
 */
function EdgeChevron({
  direction,
  isShown,
  isNarrow,
  rootRef,
}: EdgeChevronProps) {
  const { t } = useTranslation()
  const isLeft = direction === 'left'
  const place = isLeft ? 'left-0 justify-start' : 'right-0 justify-end'
  const hidden = isShown ? '' : 'opacity-0'
  const transition =
    'transition-opacity duration-200 motion-reduce:transition-none'

  if (isNarrow) {
    return (
      <span
        aria-hidden
        className={`text-text-primary pointer-events-none absolute inset-y-0 z-10 flex w-14 items-center px-1 ${place} ${transition} ${isShown ? 'opacity-70' : 'opacity-0'}`}
      >
        <ThinChevronIcon direction={direction} className="h-[22px] w-[11px]" />
      </span>
    )
  }

  return (
    <button
      type="button"
      aria-label={t(isLeft ? 'carousel.scrollLeft' : 'carousel.scrollRight')}
      // 감춘 쪽은 누를 수도 초점을 받을 수도 없게 한다.
      disabled={!isShown}
      onClick={() =>
        scrollByPage(findScroller(rootRef.current), isLeft ? -1 : 1)
      }
      className={`group text-text-primary absolute inset-y-0 z-10 flex w-[72px] cursor-pointer items-center px-3 disabled:pointer-events-none ${place} ${transition} ${hidden}`}
    >
      <ThinChevronIcon
        direction={direction}
        className={`h-[22px] w-[11px] opacity-55 transition-[opacity,translate] duration-150 group-hover:opacity-100 group-focus-visible:opacity-100 motion-reduce:transition-none ${
          isLeft
            ? 'group-hover:-translate-x-0.5'
            : 'group-hover:translate-x-0.5'
        }`}
      />
    </button>
  )
}

/** Astryx `Carousel` 버튼과 같은 넘김 폭 — 한 화면에서 카드 반 장을 뺀 만큼(최소 한 장). */
function scrollByPage(scroller: HTMLElement | null, direction: -1 | 1) {
  if (scroller === null) return
  const itemWidth =
    (scroller.firstElementChild as HTMLElement | null)?.offsetWidth ?? 0
  const amount = Math.max(scroller.clientWidth - itemWidth * 0.5, itemWidth)
  const isReducedMotion = window.matchMedia(
    '(prefers-reduced-motion: reduce)',
  ).matches
  scroller.scrollBy({
    left: direction * amount,
    behavior: isReducedMotion ? 'auto' : 'smooth',
  })
}

function findScroller(root: HTMLElement | null): HTMLElement | null {
  return root?.querySelector<HTMLElement>(':scope > [tabindex]') ?? null
}

/** 스크롤 영역이 앞·뒤로 카드를 남겼는가 — 스크롤·크기 변화마다 다시 잰다. */
function useScrollerRemains(rootRef: RefObject<HTMLDivElement | null>) {
  const [remains, setRemains] = useState({ before: false, after: false })

  useEffect(() => {
    const scroller = findScroller(rootRef.current)
    if (scroller === null) return
    const target = scroller
    function update() {
      const next = scrollRemains(
        target.scrollLeft,
        target.clientWidth,
        target.scrollWidth,
      )
      setRemains((prev) =>
        prev.before === next.before && prev.after === next.after ? prev : next,
      )
    }
    update()
    target.addEventListener('scroll', update, { passive: true })
    const resizeObserver =
      typeof ResizeObserver === 'function' ? new ResizeObserver(update) : null
    resizeObserver?.observe(target)
    return () => {
      target.removeEventListener('scroll', update)
      resizeObserver?.disconnect()
    }
  }, [rootRef])

  return remains
}

/**
 * 줄이 처음 화면에 보이면 한 번 살짝 밀었다 되돌린다 — 옆으로 넘길 수 있다는 걸 움직임으로 보인다.
 * 스냅이 미는 도중 첫 카드로 되감지 않게 그동안만 스냅을 끈다.
 */
function useFirstViewNudge(
  rootRef: RefObject<HTMLDivElement | null>,
  isEnabled: boolean,
) {
  useEffect(() => {
    const root = rootRef.current
    const scroller = findScroller(root)
    if (!isEnabled || root === null || scroller === null) return
    if (typeof IntersectionObserver !== 'function') return
    const target = scroller
    const timers: number[] = []

    function nudge() {
      const { after } = scrollRemains(
        target.scrollLeft,
        target.clientWidth,
        target.scrollWidth,
      )
      if (target.scrollLeft > 0 || !after) return
      target.style.scrollSnapType = 'none'
      target.scrollTo({ left: NUDGE_PX, behavior: 'smooth' })
      timers.push(
        window.setTimeout(() => {
          target.scrollTo({ left: 0, behavior: 'smooth' })
          timers.push(
            window.setTimeout(() => {
              target.style.scrollSnapType = ''
            }, 500),
          )
        }, 520),
      )
    }

    const observer = new IntersectionObserver(
      (entries) => {
        if (!entries.some((entry) => entry.isIntersecting)) return
        observer.disconnect()
        nudge()
      },
      { threshold: 0.6 },
    )
    observer.observe(root)
    return () => {
      observer.disconnect()
      timers.forEach((timer) => window.clearTimeout(timer))
      target.style.scrollSnapType = ''
    }
  }, [rootRef, isEnabled])
}
