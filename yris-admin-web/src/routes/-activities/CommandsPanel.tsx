import { useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { commandPageQueryOptions } from '@/api/activities'
import type { ActivityRequest } from '@/api/activities'
import { AreaError } from '@/components/AreaError'
import { ActivityFilters, EMPTY_ACTIVITY_FILTER } from './ActivityFilters'
import type { ActivityFilterValue } from './ActivityFilters'
import { CommandTable } from './CommandTable'
import {
  ACTIVITY_MESSAGES,
  COMMAND_GROUP_CHIPS,
  describeQueryFailure,
} from './messages'
import { toDateRange } from './period'

interface CommandsPanelProps {
  animeId: string
}

/**
 * 명령 기록 서브 탭의 패널 — 필터 3축·페이지를 `useState`로 들고 서버를 다시 부른다(SD-6 · ARCH §3).
 *
 * 필터·페이지 상태가 이 패널 안에 있어 서브 탭이 바뀌면(패널이 내려가면) 함께 사라진다 — 되돌아온
 * 탭은 처음 상태다. 재조회 중에는 이전 표를 흐리게 유지한다(`keepPreviousData`) — 20행이 깜빡이며
 * 사라지지 않게. 첫 조회만 「불러오는 중…」이다(NFR-2).
 */
export function CommandsPanel({ animeId }: CommandsPanelProps) {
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
      ...commandPageQueryOptions(animeId, request),
      placeholderData: keepPreviousData,
    })

  /** 필터가 바뀌면 1페이지로 돌아간다 — 3페이지에서 칩을 걸면 빈 화면이 뜬다. */
  function handleFilterChange(next: ActivityFilterValue) {
    setFilter(next)
    setPage(1)
  }

  const failure = isError ? describeQueryFailure(error) : null

  return (
    <div className="flex flex-col">
      <div className="px-[22px] pt-4 pb-4">
        <ActivityFilters
          chips={COMMAND_GROUP_CHIPS}
          value={filter}
          onChange={handleFilterChange}
          periodError={range.error}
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
            area={ACTIVITY_MESSAGES.commandsTab}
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
        <CommandTable
          data={data}
          isStale={isPlaceholderData}
          onPageChange={setPage}
        />
      )}
    </div>
  )
}
