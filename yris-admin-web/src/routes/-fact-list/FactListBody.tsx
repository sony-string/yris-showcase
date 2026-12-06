import { useState } from 'react'
import { Link } from '@tanstack/react-router'
import { useInfiniteQuery } from '@tanstack/react-query'
import { Button } from '@astryxdesign/core/Button'
import { factListQueryOptions } from '@/api/fact-list'
import { AreaError } from '@/components/AreaError'
import { ApiError } from '@/lib/fetch-client'
import type { FactCardContext } from './FactCard'
import { SubjectGroup } from './SubjectGroup'
import type { BulkToggle } from './SubjectGroup'
import { FACT_LIST_MESSAGES } from './messages'
import { hasFactFilter } from './search-schema'
import type { FactSearch } from './search-schema'

interface FactListBodyProps extends FactCardContext {
  search: FactSearch
}

function EmptyState({
  animeId,
  search,
}: {
  animeId: number
  search: FactSearch
}) {
  const animeIdParam = String(animeId)
  if (search.subject !== undefined) {
    return (
      <div role="status" className="flex flex-col items-center gap-3 py-16">
        <p className="text-secondary text-[13px]">
          {FACT_LIST_MESSAGES.emptySubject}
        </p>
        <Link
          to="/anime/$animeId/facts"
          params={{ animeId: animeIdParam }}
          search={{ ...search, subject: undefined }}
          className="text-brand-coral text-[13px] font-bold"
        >
          {FACT_LIST_MESSAGES.clearSubject}
        </Link>
      </div>
    )
  }
  if (hasFactFilter(search)) {
    return (
      <div role="status" className="flex flex-col items-center gap-3 py-16">
        <p className="text-secondary text-[13px]">
          {FACT_LIST_MESSAGES.emptyFiltered}
        </p>
        <Link
          to="/anime/$animeId/facts"
          params={{ animeId: animeIdParam }}
          search={{}}
          className="text-brand-coral text-[13px] font-bold"
        >
          {FACT_LIST_MESSAGES.clearFilter}
        </Link>
      </div>
    )
  }
  return (
    <p role="status" className="text-secondary py-16 text-center text-[13px]">
      {FACT_LIST_MESSAGES.emptyAll}
    </p>
  )
}

/**
 * 사실 목록 본문 — 대상 단위로 끊어 받아 묶음을 서버 순서대로 그린다. 다음 쪽은 단추로만 받는다
 * (자동 이어 받기 없음 — 검수는 천천히 읽고, DOM은 요청할 때만 는다). 다음 쪽 실패는 받은 대상을
 * 그대로 두고 끝자리에만 알린다.
 */
export function FactListBody({ search, ...context }: FactListBodyProps) {
  const {
    data,
    isPending,
    isError,
    error,
    refetch,
    fetchNextPage,
    hasNextPage,
    isFetchingNextPage,
    isFetchNextPageError,
  } = useInfiniteQuery(factListQueryOptions(context.animeId, search))
  const [bulk, setBulk] = useState<BulkToggle | null>(null)
  // 필터가 바뀌면 새 목록은 기본 펼침(주소의 대상 유무)으로 돌아간다.
  const searchKey = JSON.stringify(search)
  const [bulkSearchKey, setBulkSearchKey] = useState(searchKey)
  if (searchKey !== bulkSearchKey) {
    setBulkSearchKey(searchKey)
    setBulk(null)
  }
  const animeIdParam = String(context.animeId)

  function toggleAll(open: boolean) {
    setBulk((previous) => ({ open, seq: (previous?.seq ?? 0) + 1 }))
  }

  if (isPending) {
    return (
      <p role="status" className="text-secondary py-16 text-center text-[13px]">
        {FACT_LIST_MESSAGES.loading}
      </p>
    )
  }

  if (isError && !isFetchNextPageError) {
    const isInvalidQuery =
      error instanceof ApiError && error.type === 'invalid-query'
    return isInvalidQuery ? (
      <div className="flex flex-col items-center">
        <AreaError
          area={FACT_LIST_MESSAGES.listArea}
          message={FACT_LIST_MESSAGES.invalidQuery}
        />
        <Link
          to="/anime/$animeId/facts"
          params={{ animeId: animeIdParam }}
          search={{}}
          className="text-brand-coral text-[13px] font-bold"
        >
          {FACT_LIST_MESSAGES.clearFilter}
        </Link>
      </div>
    ) : (
      <AreaError
        area={FACT_LIST_MESSAGES.listArea}
        onRetry={() => {
          void refetch()
        }}
      />
    )
  }

  const pages = data.pages
  if (pages.every((page) => page.subjects.length === 0)) {
    return <EmptyState animeId={context.animeId} search={search} />
  }

  return (
    <section
      aria-label={FACT_LIST_MESSAGES.listArea}
      className="flex flex-col gap-3"
    >
      <div
        role="group"
        aria-label={FACT_LIST_MESSAGES.bulkToggleArea}
        className="flex justify-end gap-2"
      >
        <Button
          variant="secondary"
          size="sm"
          label={FACT_LIST_MESSAGES.expandAll}
          onClick={() => toggleAll(true)}
        />
        <Button
          variant="secondary"
          size="sm"
          label={FACT_LIST_MESSAGES.collapseAll}
          onClick={() => toggleAll(false)}
        />
      </div>
      {pages.flatMap((page) =>
        page.subjects.map((subject) => (
          <SubjectGroup
            key={`${subject.block}|${subject.subjectKey}`}
            subject={subject}
            entityNames={page.entityNames}
            isInitiallyOpen={search.subject !== undefined}
            bulk={bulk}
            {...context}
          />
        )),
      )}
      <div className="flex flex-col items-center gap-2 py-3">
        {isFetchNextPageError && (
          <AreaError
            area={FACT_LIST_MESSAGES.nextPageArea}
            onRetry={() => {
              void fetchNextPage()
            }}
          />
        )}
        {hasNextPage && !isFetchNextPageError && (
          <Button
            variant="secondary"
            label={
              isFetchingNextPage
                ? FACT_LIST_MESSAGES.loadingShort
                : FACT_LIST_MESSAGES.loadMore
            }
            aria-label={FACT_LIST_MESSAGES.loadMore}
            isLoading={isFetchingNextPage}
            onClick={() => {
              void fetchNextPage()
            }}
          />
        )}
        {!hasNextPage && (
          <p role="status" className="text-secondary text-[13px]">
            {FACT_LIST_MESSAGES.lastSubject}
          </p>
        )}
      </div>
    </section>
  )
}
