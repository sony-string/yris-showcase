import type { FocusEvent, ReactNode } from 'react'
import { useInView } from '@/hooks/use-in-view'
import { usePageVisible } from './use-page-visible'

/** 한 벌에 최소 몇 장 — 카드 폭(최대 약 700px)을 넘겨야 두 벌 사이에 빈틈이 안 보인다. */
const MIN_SET_LENGTH = 8

/** 포스터 한 장이 제 폭만큼 흐르는 데 걸리는 시간(초) — 넓은 화면 기준 초당 약 29px. */
const SECONDS_PER_POSTER = 6

/**
 * 줄의 칸 — 오른쪽 틈을 칸 안에 넣어 칸 폭이 고르다(두 벌 폭이 정확히 같아진다). 포스터 줄·스틸 줄·스켈레톤이
 * 같은 칸을 써서 두 갈래 카드의 높이가 같고, 로딩에서 포스터로 넘어가도 줄 높이가 그대로다.
 */
export const MARQUEE_CELL = 'w-28 shrink-0 pr-3 sm:w-36 lg:w-44 lg:pr-4'

interface PosterMarqueeProps {
  /** 원본 목록(`<ul>`)의 접근 가능한 이름. 없으면 줄 전체가 장식이다(`aria-hidden`). */
  label?: string
  /** 원본 포스터 수. */
  count: number
  /** 오른쪽으로 흐른다(같이보기 갈래). 기본은 왼쪽(가이드 갈래). */
  isReversed?: boolean
  /**
   * 한 칸이 제 폭만큼 흐르는 시간(초) — 칸 폭에 비례해 주면 줄마다 같은 빠르기(초당 픽셀)로 흐른다.
   * 기본은 포스터 칸(`MARQUEE_CELL`) 기준.
   */
  secondsPerItem?: number
  /** 한 벌의 최소 칸 수 — 넓은 칸이면 줄여도 카드 폭을 넘는다. */
  minSetLength?: number
  /** `index`번째 원본을 그린다 — `isClone`이면 숨기고 탭 순서에서 뺀 복제 칸이다. */
  renderItem: (index: number, isClone: boolean, key: string) => ReactNode
}

/**
 * 마무리 갈래의 흐르는 포스터 줄 — 카드 폭 안에서 포스터가 천천히 옆으로 흘러 끝없이 돈다.
 *
 * 한 벌은 원본을 되풀이해 `MIN_SET_LENGTH`장 이상이 되게 채우고(원본 수의 배수), 같은 벌을 하나 더 이어 붙여
 * 한 벌 폭(-50%)만큼 옮긴다(`animate-landing-marquee`, transform만). 그래서 장수가 적어도 빈틈 없이 돈다.
 * 첫 벌의 원본만 목록·탭 순서에 들고, 되풀이 칸과 둘째 벌은 `aria-hidden` + 링크 `tabIndex=-1`이다.
 * 이름(`label`) 없이 부르면 줄 통째로 장식이다(같이보기 갈래가 목록을 받기 전 · 못 받았을 때의 장면 줄).
 *
 * 마우스를 올리거나 포커스가 들어오면, 화면 밖이거나 탭이 숨으면 그 자리에 멈춘다. 키보드 포커스(`:focus-visible`)는
 * 한발 더 — 줄이 움직임 줄이기 때와 같은 처음 자리에 서고 포커스 받은 포스터를 줄 안으로 민다(흐르던 자리에서는
 * 왼쪽으로 빠진 칸을 되돌려 보일 수 없다). 움직임 줄이기면 처음부터 서 있고 첫 장이 카드 안쪽 여백에 맞춰
 * 놓인다. 줄은 카드 안쪽 여백을 넘어 테두리까지 닿고, 거기서 곧게 잘린다(페이드 없음).
 */
export function PosterMarquee({
  label,
  count,
  isReversed = false,
  secondsPerItem = SECONDS_PER_POSTER,
  minSetLength = MIN_SET_LENGTH,
  renderItem,
}: PosterMarqueeProps) {
  const { ref, isInView } = useInView<HTMLDivElement>()
  const isPageVisible = usePageVisible()

  const setLength = count * Math.ceil(minSetLength / count)
  const sources = Array.from({ length: setLength }, (_, i) => i % count)
  // `animate-*`는 animation 단축 속성이라 재생 상태를 덮는다 — 멈춤은 !important로 건다.
  const motion = isReversed
    ? 'motion-safe:animate-landing-marquee-reverse'
    : 'motion-safe:animate-landing-marquee'
  const playState =
    isInView && isPageVisible ? '' : '[animation-play-state:paused]!'

  // 키보드 포커스면 줄이 처음 자리(transform 없음)로 서므로, 그 뒤에 포커스 받은 포스터를 줄 안으로 민다.
  function handleRowFocus(event: FocusEvent<HTMLDivElement>) {
    const target = event.target
    if (typeof target.scrollIntoView !== 'function') return
    requestAnimationFrame(() =>
      target.scrollIntoView({ block: 'nearest', inline: 'nearest' }),
    )
  }

  // 포커스가 줄을 떠나면 민 만큼을 되돌려 흐름이 처음 자리에서 다시 이어진다.
  function handleRowBlur(event: FocusEvent<HTMLDivElement>) {
    const next = event.relatedTarget
    if (next instanceof Node && event.currentTarget.contains(next)) return
    event.currentTarget.scrollLeft = 0
  }

  return (
    <div
      ref={ref}
      onFocus={handleRowFocus}
      onBlur={handleRowBlur}
      aria-hidden={label === undefined || undefined}
      className="group/marquee -mx-6 -my-2 overflow-hidden py-2 lg:-mx-8"
    >
      <div
        className={`flex w-max group-focus-within/marquee:[animation-play-state:paused]! group-hover/marquee:[animation-play-state:paused]! has-[:focus-visible]:ml-6 has-[:focus-visible]:animate-none! motion-reduce:ml-6 lg:has-[:focus-visible]:ml-8 lg:motion-reduce:ml-8 ${motion} ${playState}`}
        style={{ animationDuration: `${setLength * secondsPerItem}s` }}
      >
        <ul aria-label={label} className="flex">
          {sources.map((source, position) =>
            renderItem(source, position >= count, `a${position}`),
          )}
        </ul>
        <ul aria-hidden className="flex">
          {sources.map((source, position) =>
            renderItem(source, true, `b${position}`),
          )}
        </ul>
      </div>
    </div>
  )
}
