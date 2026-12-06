import { useEffect, useId, useRef, useState, type ReactNode } from 'react'
import {
  useInfiniteQuery,
  type InfiniteData,
  type UseInfiniteQueryResult,
} from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Skeleton } from '@astryxdesign/core/Skeleton'
import { josa } from 'es-hangul'
import { cowatchTitleSearchInfiniteOptions } from '@/api/cowatch-titles'
import { CowatchCover } from '@/components/CowatchCover'
import { CowatchGuideTag } from '@/components/CowatchGuideTag'
import { InlineFailure } from '@/components/InlineFailure'
import { useAnimeTitlePicker } from '@/lib/anime-title'
import { useLobbyActions } from '@/lib/cowatch-lobby-actions'
import type { CowatchTitlePage, CowatchTitleSummary } from '@/schemas/cowatch'

/** 처음 보이는 작품 수이자 「더 보기」 한 번에 늘어나는 수 — 넓은 폭 6열 두 줄. */
const REVEAL_STEP = 12

/** 작품 칸 — 좁은 폭 2열, md 3열, lg 6열. 칸 사이 16, 줄 사이 24. */
const GRID =
  'm-0 grid list-none grid-cols-2 gap-x-4 gap-y-6 p-0 md:grid-cols-3 lg:grid-cols-6'

type TitlePagesQuery = UseInfiniteQueryResult<
  InfiniteData<CowatchTitlePage, unknown>,
  unknown
>

/** 보이는 수를 늘린 뒤 초점을 둘 곳 — 기다리느라 꺼졌던 「더 보기」, 또는 버튼이 사라질 때 새로 보인 첫 작품(순번). */
type FocusAfterReveal = 'more' | number

interface TitleShelfBlockProps {
  /** 작품 칸 위에 함께 두는 것 — 빈 로비의 안내 띠, 방 목록 끝의 구분선. 대체로 바뀌면 함께 빠진다. */
  children?: ReactNode
  /** 작품 목록 첫 쪽을 못 받았거나 작품이 0개일 때 대신 그릴 것 — 빈 로비는 흰 상자, 방 목록 끝은 없음. */
  fallback: ReactNode
}

/**
 * 작품 목록을 받아 작품 칸을 그리는 자리 — 빈 로비와 방 목록 끝이 같이 쓴다. 작품 목록은 방 만들기
 * 자동완성과 같은 조회(같은 캐시)이고, 이 자리가 그려질 때 처음 받는다. 첫 쪽을 기다리는 동안 칸 자리를
 * 스켈레톤으로 잡는다.
 */
export function TitleShelfBlock({ children, fallback }: TitleShelfBlockProps) {
  const titles = useInfiniteQuery(cowatchTitleSearchInfiniteOptions(''))
  const firstPage = titles.data?.pages[0]

  if (
    (titles.isError && firstPage === undefined) ||
    firstPage?.items.length === 0
  ) {
    return <>{fallback}</>
  }

  return (
    <div className="flex flex-col gap-10">
      {children}
      {firstPage === undefined ? (
        <TitleShelfSkeleton />
      ) : (
        <CowatchTitleShelf query={titles} />
      )}
    </div>
  )
}

interface CowatchTitleShelfProps {
  /** 작품 목록 첫 쪽까지 받은 조회 — 부르는 쪽이 대기·실패·0개를 먼저 거른다. */
  query: TitlePagesQuery
}

/**
 * 작품 칸 — 방을 열 수 있는 작품을 서버 순서대로 12개 보이고, 목록 아래 「더 보기」로 12개씩
 * 늘린다. 다음 쪽(서버는 20개씩 준다)은 늘릴 수가 받아 둔 작품을 넘을 때만 받는다. 다 보이면 버튼 자리에
 * 작품을 더할 예정이라는 끝 줄을 둔다. 작품을 누르면 그 작품을 골라 둔 채 방 만들기를 연다(비회원이면
 * 「방 만들기」와 같은 로그인 창).
 */
function CowatchTitleShelf({ query }: CowatchTitleShelfProps) {
  const { t } = useTranslation()
  const headingId = useId()
  const gridId = useId()
  const sectionRef = useRef<HTMLElement>(null)
  const listRef = useRef<HTMLUListElement>(null)
  const moreButtonRef = useRef<HTMLButtonElement>(null)
  const focusAfterReveal = useRef<FocusAfterReveal | null>(null)
  const [visibleCount, setVisibleCount] = useState(REVEAL_STEP)
  const { hasNextPage, isFetchingNextPage, isFetchNextPageError } = query
  const { fetchNextPage } = query
  const items = flattenTitles(query.data)
  const total = Math.max(query.data?.pages[0]?.total ?? 0, items.length)
  const hasMore = visibleCount < items.length || hasNextPage
  const moreCount = Math.min(total - visibleCount, REVEAL_STEP)

  // 받는 동안 꺼진 버튼은 초점을 잃는다 — 늘린 뒤 버튼이 남으면 버튼으로, 사라지면 새로 보인 첫 작품으로 옮긴다.
  useEffect(() => {
    const target = focusAfterReveal.current
    if (target === null) return
    focusAfterReveal.current = null
    if (target === 'more') {
      moreButtonRef.current?.focus()
      return
    }
    listRef.current
      ?.querySelectorAll<HTMLButtonElement>(':scope > li > button')
      [target]?.focus()
  }, [visibleCount])

  async function handleShowMore() {
    const nextCount = visibleCount + REVEAL_STEP
    let loadedCount = items.length
    let hasMoreAfter = hasNextPage
    const needsNextPage = nextCount > loadedCount && hasNextPage
    if (needsNextPage) {
      const result = await fetchNextPage()
      if (result.isError) {
        // 버튼이 실패 안내로 바뀐다 — 초점을 body로 떨어뜨리지 않고 작품 칸에 둔다.
        sectionRef.current?.focus()
        return
      }
      loadedCount = flattenTitles(result.data).length
      hasMoreAfter = result.hasNextPage
    }
    if (nextCount >= loadedCount && !hasMoreAfter) {
      focusAfterReveal.current = visibleCount
    } else if (needsNextPage) {
      focusAfterReveal.current = 'more'
    }
    setVisibleCount(nextCount)
  }

  function handleRetry() {
    void handleShowMore()
    // 누른 「다시 시도」는 대기 중인 「더 보기」로 바뀌며 사라진다.
    sectionRef.current?.focus()
  }

  return (
    <section
      ref={sectionRef}
      aria-labelledby={headingId}
      tabIndex={-1}
      className="flex flex-col gap-5 outline-none"
    >
      <div className="flex min-w-0 flex-col gap-1">
        <h2 id={headingId} className="text-primary text-[20px] font-bold">
          {t('cowatch.lobby.shelf.title')}
        </h2>
        <p className="text-secondary text-base font-normal">
          {t('cowatch.lobby.shelf.description')}
        </p>
      </div>
      <ul ref={listRef} id={gridId} className={GRID}>
        {items.slice(0, visibleCount).map((item) => (
          <li key={item.cowatchTitleId} className="min-w-0">
            <TitleTile item={item} />
          </li>
        ))}
      </ul>
      {isFetchNextPageError ? (
        <InlineFailure
          message={t('cowatch.lobby.shelf.moreError')}
          retryLabel={t('cowatch.lobby.retry')}
          onRetry={handleRetry}
        />
      ) : hasMore ? (
        <Button
          ref={moreButtonRef}
          label={t('cowatch.lobby.shelf.more', { count: moreCount })}
          variant="secondary"
          isLoading={isFetchingNextPage}
          aria-controls={gridId}
          className="self-center"
          onClick={() => void handleShowMore()}
        />
      ) : (
        // 끝 줄은 로비 목록 끝 줄과 같은 모양이다. 초점은 새로 보인 첫 작품으로 가므로 알림 영역으로 두지 않는다.
        <p className="text-secondary text-center text-sm">
          {t('cowatch.lobby.shelf.end')}
        </p>
      )}
    </section>
  )
}

/** 받아 둔 쪽들을 서버 순서 그대로 한 줄로 편다. */
function flattenTitles(
  data: InfiniteData<CowatchTitlePage, unknown> | undefined,
): CowatchTitleSummary[] {
  return data?.pages.flatMap((page) => page.items) ?? []
}

/** 작품 하나 — 커버(16:9)와 작품명, 이은 가이드 작품이 있으면 「가이드 있음」. 올리거나 초점이 오면 커버 위에 동작을 띄운다. */
function TitleTile({ item }: { item: CowatchTitleSummary }) {
  const { t } = useTranslation()
  const actions = useLobbyActions()
  const pickTitle = useAnimeTitlePicker()
  const name = pickTitle(item.title)

  function handleClick() {
    actions.run({
      kind: 'create',
      anime: { cowatchTitleId: item.cowatchTitleId, title: item.title },
    })
  }

  return (
    <button
      type="button"
      aria-label={t('cowatch.lobby.shelf.createWith', {
        title: name,
        ro: josa.pick(name, '으로/로'),
      })}
      onClick={handleClick}
      className="group flex w-full flex-col gap-2.5 rounded-[10px] text-left"
    >
      <span className="relative block">
        <CowatchCover
          url={item.coverAssetUrl ?? null}
          animeTitle={name}
          className="block aspect-video w-full rounded-[10px]"
          isDecorative
          hasPlaceholderLabel
        />
        {/* 덮개·알약은 모드와 무관한 고정색이다 — 커버 그림 위라 다크에서 뒤집히면 글씨가 묻힌다. */}
        <span
          aria-hidden
          className="bg-cover-veil/45 absolute inset-0 flex items-center justify-center rounded-[10px] opacity-0 transition-opacity group-hover:opacity-100 group-focus-visible:opacity-100"
        >
          <span className="bg-on-cover-under-text text-cover-under-text rounded-full px-4 py-2 text-base font-bold">
            {t('cowatch.lobby.shelf.create')}
          </span>
        </span>
      </span>
      <span className="flex min-w-0 flex-col items-start gap-1.5">
        <span className="text-primary w-full truncate text-[15px] font-medium">
          {name}
        </span>
        {item.animeId !== null && <CowatchGuideTag hasGuide />}
      </span>
    </button>
  )
}

/** 작품 목록을 기다리는 동안 칸 자리 — 머리 두 줄과 작품 12개 모양. */
function TitleShelfSkeleton() {
  const { t } = useTranslation()

  return (
    <div
      role="status"
      aria-label={t('cowatch.lobby.shelf.loading')}
      className="flex flex-col gap-5"
    >
      <div aria-hidden className="flex flex-col gap-2">
        <Skeleton width={260} height={24} />
        <Skeleton width="50%" height={14} />
      </div>
      <div aria-hidden className={GRID}>
        {Array.from({ length: REVEAL_STEP }, (_, index) => (
          <div key={index} className="flex flex-col gap-2.5">
            <div className="aspect-video w-full overflow-hidden rounded-[10px]">
              <Skeleton radius="none" index={index} />
            </div>
            <Skeleton width="70%" height={16} index={index} />
          </div>
        ))}
      </div>
    </div>
  )
}
