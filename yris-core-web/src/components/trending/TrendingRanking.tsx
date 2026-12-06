import { useEffect, useId, useRef, useState } from 'react'
import type { FocusEvent, ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import { useTranslation } from 'react-i18next'
import { trendingQueryOptions } from '@/api/trending'
import { AnimeCover } from '@/components/AnimeCover'
import { useLanguage } from '@/hooks/use-language'
import { useOpenGuidePicker } from '@/hooks/use-open-guide-picker'
import type { Trend, TrendingItem } from '@/schemas/trending'

/** 순위는 이 폭부터만 그린다 — 미만이면 마운트하지 않아 조회도 없다(SPEC-FDH-401 §7). */
export const TRENDING_WIDE_QUERY = '(min-width: 1280px)'

/** 메인에서 접힌 동안 보이는 줄 수 — 1위 + 2~5위. */
const COLLAPSED_COUNT = 5

interface TrendingRankingProps {
  /** `compact` = 메인 배너 옆(접힘·펼침) · `column` = 가이드 목록·가이드 페이지 오른쪽 열(1~10위 전부). */
  variant: 'compact' | 'column'
  /** 지금 보는 작품 — 그 줄을 강조하고 「보는 중」을 단다. */
  currentAnimeId?: number
  openFrom: 'trending_main' | 'trending_list' | 'trending_guide'
}

/**
 * 지금 많이 보는 가이드 (SPEC-FDH-401 §7) — 최근 24시간 가이드를 연 사람 수 1~10위.
 *
 * 줄을 누르면 작품 카드와 같은 회차 고르기 창이 열린다. 기다리는 동안은 같은 크기 자리표시, 실패하거나
 * 비었으면 모듈째 그리지 않는다(NFR-4).
 *
 * 자리는 어느 페이지든 같다 — 창 오른쪽 끝에서 띄운 세로 띠(`TrendingRail`) 안에서 스크롤을 따라온다.
 * 본문이 이 띠를 비켜서는 것은 셸이 `data-trending-rail`을 보고 맡는다(`__root.tsx`).
 *
 * `compact`는 마우스를 올리거나 키보드 초점이 들어오거나 펼치기 버튼을 누르면 10위까지 펼쳐지고, 나가면
 * 접힌다. 마우스를 올린 줄은 포스터와 함께 커진다 — `compact`는 펼친 동안, `column`은 늘.
 */
export function TrendingRanking(props: TrendingRankingProps) {
  const isWide = useMediaQuery(TRENDING_WIDE_QUERY)
  return isWide ? <RankingPanel {...props} /> : null
}

function RankingPanel({
  variant,
  currentAnimeId,
  openFrom,
}: TrendingRankingProps) {
  const { t } = useTranslation()
  const query = useQuery(trendingQueryOptions(useLanguage()))
  const openGuidePicker = useOpenGuidePicker()
  const headingId = useId()
  const listId = useId()
  const panelRef = useRef<HTMLElement>(null)
  const [isHovered, setIsHovered] = useState(false)
  const [hasFocus, setHasFocus] = useState(false)
  const [isPinned, setIsPinned] = useState(false)
  const [hoveredRank, setHoveredRank] = useState<number | null>(null)

  // 펼치기 버튼으로 연 것(터치)은 바깥을 누르면 접는다 — 마우스가 없어 「나감」이 오지 않는다.
  useEffect(() => {
    if (!isPinned) return
    function handlePointerDown(event: PointerEvent) {
      if (!panelRef.current?.contains(event.target as Node)) setIsPinned(false)
    }
    document.addEventListener('pointerdown', handlePointerDown)
    return () => document.removeEventListener('pointerdown', handlePointerDown)
  }, [isPinned])

  const isCompact = variant === 'compact'
  const isExpanded = isCompact && (isHovered || hasFocus || isPinned)

  if (query.isPending) return <RankingSkeleton />
  // 띠째 없앤다 — 셸이 띠를 보고 본문 오른쪽 여백을 잡으므로, 빈 띠를 남기면 빈 여백이 남는다.
  if (query.isError || query.data.items.length === 0) return null

  const items = query.data.items.slice(
    0,
    isCompact && !isExpanded ? COLLAPSED_COUNT : undefined,
  )

  // 마우스로 누른 줄에 남은 초점까지 「초점이 들어옴」으로 치면 마우스가 나가도 접히지 않는다 — 키보드 초점만 센다.
  // `:focus-visible`을 모르는 환경이면 초점이 들어온 것으로 친다.
  function handleFocus(event: FocusEvent) {
    let isKeyboard = true
    try {
      isKeyboard = event.target.matches(':focus-visible')
    } catch {
      // 그대로 둔다.
    }
    if (isKeyboard) setHasFocus(true)
  }

  function handleBlur(event: FocusEvent) {
    if (event.currentTarget.contains(event.relatedTarget)) return
    setHasFocus(false)
    setIsPinned(false)
  }

  function handleMouseLeave() {
    setIsHovered(false)
    setIsPinned(false)
    setHoveredRank(null)
  }

  function handleOpen(item: TrendingItem) {
    openGuidePicker({
      animeId: item.animeId,
      title: item.title,
      coverAssetUrl: item.coverUrl,
      openFrom,
    })
  }

  return (
    <TrendingRail>
      <aside
        ref={panelRef}
        aria-labelledby={headingId}
        onMouseEnter={isCompact ? () => setIsHovered(true) : undefined}
        onMouseLeave={handleMouseLeave}
        onFocus={isCompact ? handleFocus : undefined}
        onBlur={isCompact ? handleBlur : undefined}
        className={`border-border bg-surface sticky top-6 flex flex-col gap-3 rounded-[12px] border px-4 pt-4.5 ${
          isCompact
            ? `z-20 pb-2.5 ${isExpanded ? 'shadow-trending-panel' : ''}`
            : 'pb-3'
        }`}
      >
        <h2 id={headingId} className="text-primary text-lg font-bold">
          {t('trending.title')}
        </h2>
        <ol id={listId} className="flex flex-col">
          {items.map((item, index) => (
            <li
              key={item.animeId}
              onMouseEnter={() => setHoveredRank(item.rank)}
              className={
                index === 0
                  ? 'mb-3'
                  : `border-hover border-b ${index === 1 ? 'border-border border-t' : ''}`
              }
            >
              <RankingRow
                item={item}
                isTop={index === 0}
                isCurrent={item.animeId === currentAnimeId}
                isTruncated={isCompact && !isExpanded}
                isEnlarged={
                  (isExpanded || !isCompact) && hoveredRank === item.rank
                }
                onOpen={() => handleOpen(item)}
              />
            </li>
          ))}
        </ol>
        {isCompact && (
          // 펼친 동안은 보이지 않게 두되 DOM에 남긴다 — 누른 버튼이 사라지면 초점을 잃는다.
          <button
            type="button"
            aria-expanded={isExpanded}
            aria-controls={listId}
            onClick={() => setIsPinned((pinned) => !pinned)}
            className={`text-secondary inline-flex h-7 items-center gap-1 self-center px-2 text-xs ${
              isExpanded ? 'sr-only focus-visible:not-sr-only' : ''
            }`}
          >
            {t('trending.expand')}
            <svg
              aria-hidden
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2.2"
              className="size-3"
            >
              <path d="M6 9l6 6 6-6" />
            </svg>
          </button>
        )}
      </aside>
    </TrendingRail>
  )
}

/**
 * 순위가 서는 세로 띠 — 셸 본문 영역(`main`)의 위아래 여백 안쪽, 300px 폭이다. 창 오른쪽 끝에서 24px 띄우되
 * 본문과는 48px보다 멀어지지 않게 안쪽으로 당긴다 — 본문 오른쪽 끝은 셸의 오른쪽 여백(`--trending-pr`)이라
 * 그 값에서 순위 폭과 간격을 뺀다. 띠가 본문 높이만큼 길어서 안의 순위가 스크롤을 따라오고, 푸터 앞에서 멈춘다.
 */
function TrendingRail({ children }: { children: ReactNode }) {
  return (
    <div
      data-trending-rail
      className="absolute top-8 right-[max(1.5rem,calc(var(--trending-pr)-21.75rem))] bottom-8 w-75"
    >
      {children}
    </div>
  )
}

function RankingRow({
  item,
  isTop,
  isCurrent,
  isTruncated,
  isEnlarged,
  onOpen,
}: {
  item: TrendingItem
  isTop: boolean
  isCurrent: boolean
  isTruncated: boolean
  isEnlarged: boolean
  onOpen: () => void
}) {
  const { t } = useTranslation()
  const currentChip = isCurrent && (
    <span className="bg-accent-bg text-on-accent shrink-0 self-center rounded px-1.5 py-0.5 text-[10px] leading-none font-bold">
      {t('trending.current')}
    </span>
  )

  if (isTop) {
    return (
      <button
        type="button"
        aria-current={isCurrent ? 'page' : undefined}
        onClick={onOpen}
        className={`flex w-full gap-3 rounded-lg text-left ${isCurrent ? 'bg-hover' : ''}`}
      >
        <span className="relative shrink-0">
          <AnimeCover
            url={item.coverUrl}
            animeTitle={item.title}
            isDecorative
            className="h-34.5 w-23 rounded-lg"
          />
          <span
            aria-hidden
            className="bg-brand-coral text-on-dark absolute top-0 left-0 flex size-6.5 items-center justify-center rounded-tl-lg rounded-br-lg text-sm font-bold"
          >
            {item.rank}
          </span>
        </span>
        <span className="flex min-w-0 flex-col items-start justify-center gap-1.5">
          <span className="text-primary text-[17px] leading-[1.3] font-bold">
            {item.title}
          </span>
          {currentChip}
          <TrendMark trend={item.trend} className="text-xs" />
        </span>
      </button>
    )
  }

  return (
    <button
      type="button"
      aria-current={isCurrent ? 'page' : undefined}
      onClick={onOpen}
      className={`text-primary flex min-h-10 w-full items-center gap-2.5 rounded-md px-1.5 text-left ${
        isCurrent || isEnlarged ? 'bg-hover' : ''
      } ${isCurrent ? 'font-bold' : ''} ${isEnlarged ? 'py-2.5' : ''}`}
    >
      <span
        aria-hidden
        className="w-4.5 shrink-0 text-center text-sm font-bold"
      >
        {item.rank}
      </span>
      {isEnlarged && (
        <AnimeCover
          url={item.coverUrl}
          animeTitle={item.title}
          isDecorative
          className="h-19.5 w-13 shrink-0 rounded-md"
        />
      )}
      <span
        className={`min-w-0 flex-1 text-sm leading-[1.4] ${
          isTruncated ? 'truncate' : 'py-2.25 break-keep'
        }`}
      >
        {item.title}
      </span>
      {currentChip}
      <TrendMark trend={item.trend} className="text-[11px]" />
    </button>
  )
}

/** 변화 표시 — 눈에는 ▲2 같은 기호, 화면 낭독기에는 문장이다. 비교 대상이 없으면(null) 아무것도 없다. */
function TrendMark({
  trend,
  className,
}: {
  trend: Trend | null
  className: string
}) {
  const { t } = useTranslation()
  if (trend === null) return null

  const [mark, color, label] = {
    UP: [
      `▲ ${'delta' in trend ? trend.delta : ''}`,
      'text-brand-coral',
      'trending.trend.up',
    ],
    DOWN: [
      `▼ ${'delta' in trend ? trend.delta : ''}`,
      'text-trend-down',
      'trending.trend.down',
    ],
    NEW: [t('trending.new'), 'text-brand-violet-ink', 'trending.trend.new'],
    SAME: ['–', 'text-border-strong', 'trending.trend.same'],
  }[trend.kind]

  return (
    <span className={`shrink-0 font-bold ${color} ${className}`}>
      <span aria-hidden>{mark}</span>
      <span className="sr-only">
        {t(label, { n: 'delta' in trend ? trend.delta : undefined })}
      </span>
    </span>
  )
}

/** 기다리는 동안의 자리표시 — 띠를 미리 세워 본문이 순위가 도착할 때 다시 비켜서지 않게 한다. */
function RankingSkeleton() {
  const { t } = useTranslation()
  return (
    <TrendingRail>
      <div
        role="status"
        aria-label={t('common.loading')}
        className="bg-muted sticky top-6 h-105 rounded-[12px]"
      />
    </TrendingRail>
  )
}
