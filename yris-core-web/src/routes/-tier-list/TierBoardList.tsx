import { useEffect, useState } from 'react'
import { keepPreviousData, useInfiniteQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Spinner } from '@astryxdesign/core/Spinner'
import { tierBoardsInfiniteQueryOptions } from '@/api/tier-list'
import { InlineFailure } from '@/components/InlineFailure'
import type {
  TierBoardPage,
  TierBoardSort,
  TierBoardSummary,
} from '@/schemas/tier-list'
import { useIsNearViewport } from '../-use-lobby-infinite-scroll'
import { GRID, TierBoardCard, TierBoardCardSkeletons } from './TierBoardCard'

/** 이어 붙일 때 이미 보인 티어표는 다시 그리지 않는다 — 추천순은 쪽 사이에 순서가 바뀔 수 있다. */
function uniqueBoards(pages: TierBoardPage[]): TierBoardSummary[] {
  const seen = new Set<number>()
  return pages
    .flatMap((page) => page.boards)
    .filter(
      (board) => !seen.has(board.listId) && Boolean(seen.add(board.listId)),
    )
}

interface TierBoardListProps {
  sort: TierBoardSort
  q: string
  mine: boolean
}

/** 카드 격자 + 커서 무한 스크롤(SPEC-FDH-392-board-web §2 「목록」). 조건을 바꾸는 동안은 앞 결과를 그대로 둔다. */
export function TierBoardList({ sort, q, mine }: TierBoardListProps) {
  const { t } = useTranslation()
  const query = useInfiniteQuery({
    ...tierBoardsInfiniteQueryOptions(sort, q, mine),
    placeholderData: keepPreviousData,
  })
  const [sentinel, setSentinel] = useState<HTMLElement | null>(null)
  const isNearEnd = useIsNearViewport(sentinel, query.data?.pages.length ?? 0)
  const { fetchNextPage } = query
  // 관찰자는 교차가 바뀔 때만 알린다 — 짧은 쪽이 붙어 감시 요소가 화면 안에 머물러도 요청 상태가 바뀔 때마다 다시 본다.
  const canLoadMore =
    isNearEnd &&
    query.hasNextPage &&
    !query.isFetching &&
    !query.isFetchNextPageError &&
    !query.isPlaceholderData
  useEffect(() => {
    if (canLoadMore) void fetchNextPage()
  }, [canLoadMore, fetchNextPage])

  if (query.isPending) return <TierBoardCardSkeletons />
  if (query.isError && !query.isFetchNextPageError) {
    return (
      <InlineFailure
        message={t('tierList.list.loadFailed')}
        retryLabel={t('tierList.retry')}
        onRetry={() => void query.refetch()}
      />
    )
  }
  const boards = uniqueBoards(query.data.pages)
  if (boards.length === 0 && !query.isPlaceholderData) {
    return (
      <p
        data-clarity-mask="true"
        className="text-secondary py-16 text-center text-base"
      >
        {q !== ''
          ? t('tierList.list.emptyWithQuery', { q })
          : t(mine ? 'tierList.list.emptyMine' : 'tierList.list.empty')}
      </p>
    )
  }
  return (
    <>
      <div className={`${GRID} ${query.isPlaceholderData ? 'opacity-60' : ''}`}>
        {boards.map((board) => (
          <TierBoardCard
            key={board.listId}
            board={board}
            now={query.dataUpdatedAt}
          />
        ))}
      </div>
      <div ref={setSentinel} aria-hidden className="h-px" />
      {query.isFetchingNextPage && (
        <p
          role="status"
          className="text-secondary flex items-center justify-center gap-2.5 p-4 text-sm"
        >
          <Spinner size="sm" />
          {t('tierList.list.loadingMore')}
        </p>
      )}
      {query.isFetchNextPageError && (
        <InlineFailure
          message={t('tierList.list.loadFailed')}
          retryLabel={t('tierList.retry')}
          onRetry={() => void fetchNextPage()}
        />
      )}
    </>
  )
}
