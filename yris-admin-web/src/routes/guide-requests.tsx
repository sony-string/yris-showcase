import { createFileRoute } from '@tanstack/react-router'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'
import { z } from 'zod'
import { guideRequestListQueryOptions } from '@/api/guide-requests'
import { AreaError } from '@/components/AreaError'
import {
  GUIDE_REQUEST_SORTS,
  GUIDE_REQUEST_STATUS_FILTERS,
} from '@/schemas/guide-requests'
import type {
  GuideRequestList,
  GuideRequestSort,
  GuideRequestStatusFilter,
} from '@/schemas/guide-requests'
import { GUIDE_REQUEST_MESSAGES, summaryText } from './-guide-requests/display'
import { GuideRequestFilters } from './-guide-requests/GuideRequestFilters'
import { GuideRequestTable } from './-guide-requests/GuideRequestTable'

const DEFAULT_STATUS: GuideRequestStatusFilter = 'preparing'
const DEFAULT_SORT: GuideRequestSort = 'count'

/**
 * 조건의 유일한 원천은 주소다 — 새로고침과 링크 공유가 공짜로 성립한다.
 *
 * 기본값은 주소에 남기지 않는다. 손으로 고친 어휘 밖 값은 `catch`가 기본값으로 접는다 — 화면이
 * 죽는 대신 기본 목록으로 돌아가는 것이 어드민이 잃는 것이 적은 실패다.
 */
const guideRequestsSearchSchema = z.object({
  status: z.enum(GUIDE_REQUEST_STATUS_FILTERS).optional().catch(undefined),
  sort: z.enum(GUIDE_REQUEST_SORTS).optional().catch(undefined),
})

export const Route = createFileRoute('/guide-requests')({
  validateSearch: guideRequestsSearchSchema,
  loaderDeps: ({ search }) => search,
  /** 실패를 여기서 삼켜야 필터 줄이 남은 채 표 영역만 오류로 선다. */
  loader: async ({ context, deps }) => {
    await context.queryClient
      .ensureQueryData(
        guideRequestListQueryOptions({
          status: deps.status ?? DEFAULT_STATUS,
          sort: deps.sort ?? DEFAULT_SORT,
        }),
      )
      .catch(() => undefined)
  },
  component: GuideRequestsPage,
})

function GuideRequestsPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const status = search.status ?? DEFAULT_STATUS
  const sort = search.sort ?? DEFAULT_SORT

  const list = useQuery({
    ...guideRequestListQueryOptions({ status, sort }),
    // 조건을 바꾸는 동안 이전 행을 그대로 둔다 — 표가 비었다 차면 눈이 자리를 잃는다.
    placeholderData: keepPreviousData,
  })

  function handleStatusChange(next: GuideRequestStatusFilter) {
    void navigate({
      search: (previous) => ({
        ...previous,
        status: next === DEFAULT_STATUS ? undefined : next,
      }),
    })
  }

  function handleSortChange(next: GuideRequestSort) {
    void navigate({
      search: (previous) => ({
        ...previous,
        sort: next === DEFAULT_SORT ? undefined : next,
      }),
    })
  }

  return (
    <section className="flex flex-col gap-5">
      <header className="flex flex-wrap items-end justify-between gap-3">
        <div className="flex flex-col gap-1">
          <h1 className="text-primary text-[26px] font-bold">
            {GUIDE_REQUEST_MESSAGES.title}
          </h1>
          <p className="text-secondary text-[13px]">
            {GUIDE_REQUEST_MESSAGES.subtitle}
          </p>
        </div>
        {list.data && (
          <p className="text-secondary text-[13px]">
            {summaryText(list.data.items)}
          </p>
        )}
      </header>

      <GuideRequestFilters
        status={status}
        sort={sort}
        onStatusChange={handleStatusChange}
        onSortChange={handleSortChange}
      />

      {/* 표는 흰 면 위에 올린다 — 문의 목록과 같은 짜임이다. */}
      <div className="border-border bg-surface flex flex-col gap-4 rounded-lg border px-6 py-6">
        <GuideRequestBody
          list={list}
          isPreparingOnly={status === 'preparing'}
        />
      </div>
    </section>
  )
}

function GuideRequestBody({
  list,
  isPreparingOnly,
}: {
  list: UseQueryResult<GuideRequestList>
  isPreparingOnly: boolean
}) {
  if (list.isError) {
    return (
      <AreaError area="가이드 요청 목록" onRetry={() => void list.refetch()} />
    )
  }
  if (list.data === undefined) {
    return (
      <p className="text-secondary py-16 text-center text-[13px]">
        {GUIDE_REQUEST_MESSAGES.loading}
      </p>
    )
  }
  if (list.data.items.length === 0) {
    return (
      <>
        <GuideRequestTable rows={[]} />
        <div
          role="status"
          className="flex flex-col items-center gap-1 py-16 text-center"
        >
          <p className="text-primary text-[13px] font-bold">
            {GUIDE_REQUEST_MESSAGES.emptyTitle}
          </p>
          <p className="text-secondary text-[12px]">
            {GUIDE_REQUEST_MESSAGES.emptyBody}
          </p>
        </div>
        {isPreparingOnly && (
          <p className="text-secondary text-[12px]">
            {GUIDE_REQUEST_MESSAGES.emptyPreparingHint}
          </p>
        )}
      </>
    )
  }
  return (
    <>
      <GuideRequestTable rows={list.data.items} />
      <p className="text-secondary text-[12px]">
        {GUIDE_REQUEST_MESSAGES.footnote}
      </p>
    </>
  )
}
