import { useEffect } from 'react'
import { createFileRoute, useRouterState } from '@tanstack/react-router'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { InternationalizationProvider, Pagination } from '@astryxdesign/core'
import { z } from 'zod'
import {
  INQUIRY_PAGE_SIZE,
  inquiryCategoryListQueryOptions,
  inquiryPageQueryOptions,
} from '@/api/inquiries'
import { AreaError } from '@/components/AreaError'
import { INQUIRY_STATUSES } from '@/schemas/inquiries'
import type { InquiryStatus } from '@/schemas/inquiries'
import { InquiryFilters } from './-inquiries/InquiryFilters'
import { InquiryTable } from './-inquiries/InquiryTable'
import { INQUIRY_MESSAGES, isInvalidQuery } from './-inquiries/messages'

/** Astryx 기본 문구가 영어라 이 화면에서 쓰는 조작 이름만 한국어로 덮는다(대시보드 선례). */
const PAGINATION_MESSAGES = {
  ko: {
    '@astryx.pagination.label': '문의 목록 페이지',
    '@astryx.pagination.previous': '이전 페이지',
    '@astryx.pagination.next': '다음 페이지',
    '@astryx.pagination.goToPage': '{page, number}페이지',
  },
}

const CATEGORY_SLUG = /^[a-z0-9]+(?:-[a-z0-9]+)*$/
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/**
 * 좁히기와 쪽 번호의 유일한 원천은 주소다 — 새로고침과 링크 공유가 공짜로 성립하고, 뒤로 가기가
 * 이전 조건을 그대로 되살린다.
 *
 * 필드마다 `catch`를 두어 손으로 고친 값은 기본값으로 접힌다. 화면이 죽는 대신 「전체」로
 * 돌아가는 것이 어드민이 잃는 것이 적은 실패다.
 */
const inquiriesSearchSchema = z.object({
  category: z.string().max(32).regex(CATEGORY_SLUG).optional().catch(undefined),
  status: z.enum(INQUIRY_STATUSES).optional().catch(undefined),
  submitterUid: z.string().regex(UUID).optional().catch(undefined),
  page: z.coerce.number().int().positive().catch(1),
})

export const Route = createFileRoute('/inquiries/')({
  validateSearch: inquiriesSearchSchema,
  loaderDeps: ({ search }) => search,
  /**
   * 목록과 카테고리를 미리 받아 둔다. 실패를 여기서 삼키는 것이 **영역 격리의 조건**이다 —
   * 로더가 거절하면 라우터 오류 화면이 페이지 전체를 덮어, 필터 줄까지 함께 사라진다.
   */
  loader: async ({ context, deps }) => {
    await Promise.all([
      context.queryClient
        .ensureQueryData(inquiryPageQueryOptions(deps))
        .catch(() => undefined),
      context.queryClient
        .ensureQueryData(inquiryCategoryListQueryOptions)
        .catch(() => undefined),
    ])
  },
  component: InquiriesPage,
})

function InquiriesPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  // 되돌아온 직후 한 번만 뜨는 안내 둘 — 새로고침에는 남지 않는다.
  const banners = useRouterState({
    select: (state) => ({
      notFound: state.location.state.inquiryNotFound === true,
      filterReset: state.location.state.inquiryFilterReset === true,
    }),
  })

  /**
   * 표시가 남긴 자국을 지운다 — 브라우저는 새로고침에도 history state 를 되살리므로, 지우지
   * 않으면 F5 마다 같은 안내가 다시 뜬다(실측). 라우터 상태는 건드리지 않아 지금 보고 있는
   * 안내는 그대로 서 있고, 다음 방문에만 사라진다.
   */
  useEffect(() => {
    if (!banners.notFound && !banners.filterReset) return
    const state = window.history.state as Record<string, unknown> | null
    if (state === null) return
    const STAMPS = ['inquiryNotFound', 'inquiryFilterReset']
    window.history.replaceState(
      Object.fromEntries(
        Object.entries(state).filter(([key]) => !STAMPS.includes(key)),
      ),
      '',
    )
  }, [banners.notFound, banners.filterReset])

  const list = useQuery({
    ...inquiryPageQueryOptions(search),
    // 쪽을 옮기는 동안 이전 행을 그대로 둔다 — 표가 비었다 차면 눈이 자리를 잃는다.
    placeholderData: keepPreviousData,
  })

  const lastPage = list.data
    ? Math.max(1, Math.ceil(list.data.totalCount / list.data.size))
    : 1
  const isOutOfRange = list.data !== undefined && search.page > lastPage

  // 건수가 줄어 없어진 쪽으로 들어왔을 때의 보정이다. 기록을 남기지 않는다 — 남기면 뒤로 가기가
  // 없어진 쪽으로 돌아가고 그 자리에서 다시 보정이 일어나, 앞으로도 뒤로도 못 나가는 덫이 된다.
  useEffect(() => {
    if (isOutOfRange) {
      void navigate({
        search: (previous) => ({ ...previous, page: lastPage }),
        replace: true,
      })
    }
  }, [isOutOfRange, lastPage, navigate])

  /**
   * 서버가 조건을 거절했다 — 필터를 통째로 풀어 다시 받는다.
   *
   * 어느 값이 문제인지 가려내지 않는 이유는 그 판정이 서버 쪽에 있기 때문이다. 화면이 할 수 있는
   * 정직한 복구는 「보이는 것이 전체 목록임을 알리고 다시 고르게 하는 것」이다.
   */
  useEffect(() => {
    if (!isInvalidQuery(list.error)) return
    void navigate({
      search: { page: 1 },
      replace: true,
      state: { inquiryFilterReset: true },
    })
  }, [list.error, navigate])

  function handleFilterChange(
    next: Partial<{
      category?: string
      status?: InquiryStatus
      submitterUid?: string
    }>,
  ) {
    // 3쪽에서 조건을 바꾸면 빈 화면이 뜬다 — 좁히기가 바뀌면 첫 쪽으로 돌아간다.
    void navigate({ search: (previous) => ({ ...previous, ...next, page: 1 }) })
  }

  const hasFilter =
    search.category !== undefined ||
    search.status !== undefined ||
    search.submitterUid !== undefined

  return (
    <section className="flex flex-col gap-5">
      <header className="flex flex-wrap items-end justify-between gap-3">
        <div className="flex flex-col gap-1">
          <h1 className="text-primary text-[26px] font-bold">
            {INQUIRY_MESSAGES.listTitle}
          </h1>
          <p className="text-secondary text-[13px]">
            {INQUIRY_MESSAGES.listSubtitle}
          </p>
        </div>
        {list.data && (
          <p className="text-secondary text-[13px]">{`전체 ${list.data.totalCount}건`}</p>
        )}
      </header>

      {banners.notFound && (
        <p role="status" className="text-error text-[13px]">
          {INQUIRY_MESSAGES.notFoundBanner}
        </p>
      )}
      {banners.filterReset && (
        <p role="status" className="text-secondary text-[13px]">
          {INQUIRY_MESSAGES.invalidQueryBanner}
        </p>
      )}

      <InquiryFilters
        category={search.category}
        status={search.status}
        submitterUid={search.submitterUid}
        onChange={handleFilterChange}
      />

      {/* 표는 면 위에 올린다 — 어드민의 다른 목록 화면과 같은 짜임이고, 회색 바닥과 흰 면이
          갈려야 표의 좌우 끝이 어디인지 읽힌다. */}
      <div className="border-border bg-surface flex flex-col gap-4 rounded-lg border px-6 py-6">
        {list.isError && !isInvalidQuery(list.error) ? (
          <AreaError area="문의 목록" onRetry={() => void list.refetch()} />
        ) : list.data === undefined ? (
          <p className="text-secondary py-16 text-center text-[13px]">
            {INQUIRY_MESSAGES.loading}
          </p>
        ) : list.data.totalCount === 0 ? (
          <p
            role="status"
            className="text-secondary py-24 text-center text-[13px]"
          >
            {hasFilter
              ? INQUIRY_MESSAGES.emptyFiltered
              : INQUIRY_MESSAGES.emptyAll}
          </p>
        ) : (
          <>
            <InquiryTable rows={list.data.items} />
            <div className="flex items-center justify-between gap-4">
              <p className="text-secondary text-[13px]">
                {rangeText(
                  list.data.page,
                  list.data.items.length,
                  list.data.totalCount,
                )}
              </p>
              <InternationalizationProvider
                locale="ko"
                overrides={PAGINATION_MESSAGES}
              >
                <Pagination
                  page={list.data.page}
                  onChange={(page) =>
                    void navigate({
                      search: (previous) => ({ ...previous, page }),
                    })
                  }
                  totalItems={list.data.totalCount}
                  pageSize={INQUIRY_PAGE_SIZE}
                />
              </InternationalizationProvider>
            </div>
          </>
        )}
      </div>
    </section>
  )
}

function rangeText(page: number, count: number, totalCount: number) {
  const from = (page - 1) * INQUIRY_PAGE_SIZE + 1
  return `${from}–${from + count - 1} / 전체 ${totalCount}건`
}
