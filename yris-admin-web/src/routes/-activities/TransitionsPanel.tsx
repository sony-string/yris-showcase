import { useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { transitionPageQueryOptions } from '@/api/activities'
import type { ActivityRequest } from '@/api/activities'
import { AreaError } from '@/components/AreaError'
import { ActivityFilters, EMPTY_ACTIVITY_FILTER } from './ActivityFilters'
import type { ActivityFilterValue } from './ActivityFilters'
import {
  ACTIVITY_MESSAGES,
  TRANSITION_GROUP_CHIPS,
  describeQueryFailure,
} from './messages'
import { toDateRange } from './period'
import { TransitionTable } from './TransitionTable'

interface TransitionsPanelProps {
  animeId: string
}

/**
 * 상태 전이 서브 탭의 패널 — 명령 기록 패널과 같은 뼈대(필터 3축·페이지는 `useState`, 재조회 중 이전
 * 표 유지). 갈래 어휘만 전이 것이고, 이름 검색은 사람만 대상이라 입력칸에 도움말을 둔다.
 *
 * 이 패널이 마운트돼야 전이 조회가 처음 나간다 — 명령 기록만 열어 둔 동안 미리 돌리지 않는다(SPEC §2).
 */
export function TransitionsPanel({ animeId }: TransitionsPanelProps) {
  const [filter, setFilter] = useState<ActivityFilterValue>(
    EMPTY_ACTIVITY_FILTER,
  )
  const [page, setPage] = useState(1)

  const range = toDateRange(filter.period)
  const request: ActivityRequest = {
    group: filter.group === 'all' ? null : filter.group,
    actor: filter.actor === '' ? null : filter.actor,
    from: range.from,
    to: range.to,
    page,
  }
  const { data, isPending, isError, error, refetch, isPlaceholderData } =
    useQuery({
      ...transitionPageQueryOptions(animeId, request),
      placeholderData: keepPreviousData,
    })

  function handleFilterChange(next: ActivityFilterValue) {
    setFilter(next)
    setPage(1)
  }

  const failure = isError ? describeQueryFailure(error) : null

  return (
    <div className="flex flex-col">
      <div className="px-[22px] pt-4 pb-4">
        <ActivityFilters
          chips={TRANSITION_GROUP_CHIPS}
          value={filter}
          onChange={handleFilterChange}
          periodError={range.error}
          actorHint={ACTIVITY_MESSAGES.transitionActorHint}
        />
      </div>

      {isPending && (
        <p className="text-secondary px-[22px] pb-5 text-[13px]">
          {ACTIVITY_MESSAGES.loading}
        </p>
      )}

      {failure && (
        <div className="px-[22px] pb-5">
          <AreaError
            area={ACTIVITY_MESSAGES.transitionsTab}
            message={failure.message}
            onRetry={
              failure.retryable
                ? () => {
                    void refetch()
                  }
                : undefined
            }
          />
        </div>
      )}

      {data && !isError && (
        <TransitionTable
          data={data}
          isStale={isPlaceholderData}
          onPageChange={setPage}
        />
      )}
    </div>
  )
}
