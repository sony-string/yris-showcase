import { useEffect, useRef } from 'react'
import type { CSSProperties } from 'react'
import { useTranslation } from 'react-i18next'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import { CowatchTextScope } from '@/components/cowatch/CowatchTextScope'
import type { RoomSummary } from '@/schemas/cowatch'
import type { ImageBanner } from '@/schemas/main-banners'
import { SpotlightCard } from '../-CowatchSpotlightCard'
import { ImageBannerSlide } from './ImageBannerSlide'
import { useAutoAdvance } from './use-auto-advance'

/**
 * 그릴 장 — 1위 방 장은 스포트라이트 조회가 아직이면 같은 크기 자리표시(`pending`)다. `rank`는 같이보기
 * 섹션 스위치로 장 전체가 인기순 방일 때의 순위다(머리 문구가 「n위」).
 */
export type BannerSlide =
  | { kind: 'room'; key: string; room: RoomSummary; rank?: number }
  | { kind: 'image'; key: string; banner: ImageBanner }
  | { kind: 'pending'; key: string }

/** 이 폭부터 겹쳐 쌓기 + 이전·다음 버튼, 미만은 한 장씩 밀어 넘긴다(FR-2). */
export const BANNER_WIDE_QUERY = '(min-width: 1024px)'
/** 좁은 폭 장 사이 간격(px) — `gap-3`과 같다. 스크롤 위치 ↔ 순번 환산에 쓴다. */
const SNAP_GAP_PX = 12
/** 끝에 붙인 첫 장 사본에서 진짜 첫 장으로 옮기는 때를 `scrollend`로 안다 — 없는 브라우저는 사본 없이 뒤로 감는다. */
const SUPPORTS_SCROLL_END =
  typeof window !== 'undefined' && 'onscrollend' in window
/** 좁은 폭 한 장 칸 — 진짜 장과 끝의 첫 장 사본이 같이 쓴다. */
const SNAP_SLIDE_CLASS =
  // snap-always — 세게 밀어도 한 번에 한 장만 넘어간다.
  'aspect-[4/3] w-full shrink-0 snap-start snap-always overflow-hidden rounded-[12px]'

/**
 * 겹쳐 쌓기 깊이별 모양 — 시안 기준 묶음 1012 · 앞 장 900×360이고 뒤 장은 56px씩 비어져 나온다.
 * 이동은 앞 장 폭 기준이라 56 ÷ 900 = 6.222%. 셋째 뒤는 셋째 자리에 숨긴다.
 */
const STACK_STYLES: CSSProperties[] = [
  { zIndex: 3 },
  {
    zIndex: 2,
    transform: 'translateX(6.222%) scale(0.86)',
    filter: 'brightness(0.6)',
  },
  {
    zIndex: 1,
    transform: 'translateX(12.444%) scale(0.72)',
    filter: 'brightness(0.4)',
  },
  {
    zIndex: 0,
    transform: 'translateX(12.444%) scale(0.72)',
    opacity: 0,
  },
]

/**
 * 메인 공지 배너 캐러셀 (SPEC-FDH-391 §6) — 모양은 화면 폭으로 가른다. lg 이상은 앞 장 뒤로 다음 두
 * 장이 겹쳐 보이고 이전·다음 버튼이 있다. 미만은 한 장씩 가로 스크롤 스냅(`-CowatchSpotlightCarousel`과
 * 같은 방식)이고 버튼이 없다. 둘 다 아래 가운데에 점 표시와 일시정지 버튼을 두고, 마지막 다음은 첫 장이다.
 * 좁은 폭은 마지막 → 첫 장도 앞으로 한 장 넘기듯 보이게, 끝에 첫 장 사본을 붙여 그리로 넘긴 뒤 진짜 첫 장으로 순간 이동한다.
 * 뒤 장은 누를 수 없고 보조 기술·탭 이동에서도 빠진다.
 */
export function MainBannerCarousel({ slides }: { slides: BannerSlide[] }) {
  const { t } = useTranslation()
  const isWide = useMediaQuery(BANNER_WIDE_QUERY)
  const scrollerRef = useRef<HTMLDivElement>(null)
  const total = slides.length
  const auto = useAutoAdvance(total, { intervalMs: 3_000 })
  const { index, isReducedMotion } = auto
  const hasControls = total > 1
  const live = auto.isRunning ? 'off' : 'polite'
  const hasLoopCopy =
    !isWide && hasControls && !isReducedMotion && SUPPORTS_SCROLL_END
  const prevIndexRef = useRef(index)

  // 좁은 폭 — 순번이 바뀌면(자동 넘김·점) 그 장으로 스크롤한다. 스와이프로 멈춘 자리는 아래가 순번으로 맞춘다.
  useEffect(() => {
    const scroller = scrollerRef.current
    const prevIndex = prevIndexRef.current
    prevIndexRef.current = index
    if (isWide || scroller === null) return
    const step = scroller.clientWidth + SNAP_GAP_PX
    // 마지막 장에 서 있다가 첫 장으로 가면 뒤로 감지 않고 앞의 사본으로 넘긴다.
    const isWrap =
      hasLoopCopy &&
      prevIndex === total - 1 &&
      index === 0 &&
      Math.round(scroller.scrollLeft / step) === total - 1
    scroller.scrollTo?.({
      left: (isWrap ? total : index) * step,
      behavior: isReducedMotion ? 'auto' : 'smooth',
    })
  }, [index, isWide, isReducedMotion, hasLoopCopy, total])

  function handleScrollEnd() {
    const scroller = scrollerRef.current
    if (scroller === null || scroller.clientWidth === 0) return
    const position = Math.round(
      scroller.scrollLeft / (scroller.clientWidth + SNAP_GAP_PX),
    )
    // 사본에 닿으면(자동 넘김·스와이프) 진짜 첫 장으로 순간 이동 — 같은 그림이라 티가 안 난다.
    if (position >= total) scroller.scrollTo({ left: 0, behavior: 'instant' })
    auto.goTo(position)
  }

  function slideProps(position: number) {
    return {
      role: 'group',
      'aria-roledescription': 'slide',
      'aria-label': t('mainBanner.slide', { n: position, total }),
    } as const
  }

  return (
    <section
      aria-roledescription="carousel"
      aria-label={t('mainBanner.label')}
      className="flex flex-col gap-3.5"
      {...auto.handlers}
    >
      {isWide ? (
        <div aria-live={live} className="relative aspect-[1012/360] w-full">
          {slides.map((slide, i) => {
            const depth = (i - index + total) % total
            return (
              <div
                key={slide.key}
                {...slideProps(i + 1)}
                aria-hidden={depth > 0 || undefined}
                inert={depth > 0}
                style={STACK_STYLES[Math.min(depth, 3)]}
                className="absolute inset-y-0 left-0 w-[88.93%] origin-right overflow-hidden rounded-[12px] transition-[transform,filter,opacity] duration-[450ms] ease-[cubic-bezier(.2,0,0,1)] motion-reduce:transition-none"
              >
                <SlideBody slide={slide} position={i + 1} isWide />
              </div>
            )
          })}
          {hasControls && (
            <div className="pointer-events-none absolute inset-y-0 left-0 z-10 w-[88.93%]">
              <ArrowButton
                direction="prev"
                label={t('mainBanner.prev')}
                onClick={() => auto.goTo(index - 1)}
              />
              <ArrowButton
                direction="next"
                label={t('mainBanner.next')}
                onClick={() => auto.goTo(index + 1)}
              />
            </div>
          )}
        </div>
      ) : (
        <div
          ref={scrollerRef}
          aria-live={live}
          onScrollEnd={handleScrollEnd}
          className="flex snap-x snap-mandatory [scrollbar-width:none] gap-3 overflow-x-auto"
        >
          {slides.map((slide, i) => (
            <div
              key={slide.key}
              {...slideProps(i + 1)}
              className={SNAP_SLIDE_CLASS}
            >
              <SlideBody slide={slide} position={i + 1} isWide={false} />
            </div>
          ))}
          {hasLoopCopy && (
            <div aria-hidden inert className={SNAP_SLIDE_CLASS}>
              <SlideBody slide={slides[0]} position={1} isWide={false} />
            </div>
          )}
        </div>
      )}
      {hasControls && (
        <div className="flex items-center justify-center gap-3.5 lg:w-[88.93%]">
          <div className="flex items-center">
            {slides.map((slide, i) => (
              <button
                key={slide.key}
                type="button"
                aria-label={t('mainBanner.goTo', { n: i + 1 })}
                aria-current={i === index || undefined}
                onClick={() => auto.goTo(i)}
                className="group flex h-6 items-center px-[3px]"
              >
                <span className="bg-border-strong group-aria-[current=true]:bg-primary block h-2 w-2 rounded-full group-aria-[current=true]:w-5" />
              </button>
            ))}
          </div>
          <button
            type="button"
            aria-label={t(
              auto.isPaused ? 'mainBanner.play' : 'mainBanner.pause',
            )}
            onClick={auto.togglePause}
            className="border-border bg-surface text-primary flex size-7 items-center justify-center rounded-full border"
          >
            <svg
              aria-hidden
              viewBox="0 0 10 10"
              fill="currentColor"
              className="size-2.5"
            >
              {auto.isPaused ? (
                <path d="M2 1l7 4-7 4z" />
              ) : (
                <>
                  <rect x="1.5" y="1" width="2.2" height="8" rx="0.6" />
                  <rect x="6.3" y="1" width="2.2" height="8" rx="0.6" />
                </>
              )}
            </svg>
          </button>
        </div>
      )}
    </section>
  )
}

function SlideBody({
  slide,
  position,
  isWide,
}: {
  slide: BannerSlide
  position: number
  isWide: boolean
}) {
  const { t } = useTranslation()
  if (slide.kind === 'pending') {
    return <div className="bg-border size-full" />
  }
  if (slide.kind === 'room') {
    // 같이보기 글씨라 같이보기 화면과 같은 한국어 줄바꿈을 따른다.
    return (
      <CowatchTextScope>
        <SpotlightCard
          room={slide.room}
          variant={isWide ? 'hero' : 'compact'}
          position={position}
          eyebrow={
            slide.rank === undefined
              ? t('mainBanner.cowatchEyebrow')
              : t('mainBanner.cowatchRankEyebrow', { n: slide.rank })
          }
        />
      </CowatchTextScope>
    )
  }
  return (
    <ImageBannerSlide
      banner={slide.banner}
      position={position}
      isWide={isWide}
    />
  )
}

/** 앞 장 안쪽 왼쪽·오른쪽 16px의 44px 원 버튼. 사진 위라 모드와 무관한 흰 바탕이다. */
function ArrowButton({
  direction,
  label,
  onClick,
}: {
  direction: 'prev' | 'next'
  label: string
  onClick: () => void
}) {
  return (
    <button
      type="button"
      aria-label={label}
      onClick={onClick}
      className={`bg-on-cover-under-text/90 text-cover-under-text pointer-events-auto absolute top-1/2 flex size-11 -translate-y-1/2 items-center justify-center rounded-full shadow-[0_2px_10px_rgba(23,21,28,0.18)] ${
        direction === 'prev' ? 'left-4' : 'right-4'
      }`}
    >
      <svg
        aria-hidden
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        strokeWidth="2.2"
        className="size-[18px]"
      >
        <path d={direction === 'prev' ? 'M15 5l-7 7 7 7' : 'M9 5l7 7-7 7'} />
      </svg>
    </button>
  )
}
