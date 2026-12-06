import { useCallback, useEffect, useState } from 'react'
import { Link, createFileRoute, useRouterState } from '@tanstack/react-router'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import {
  cowatchTitlePageQueryOptions,
  refreshTargetsQueryOptions,
} from '@/api/cowatch-titles'
import { AreaError } from '@/components/AreaError'
import { COWATCH_STATUSES } from '@/schemas/cowatch-titles'
import type { CowatchStatus } from '@/schemas/cowatch-titles'
import { CowatchPagination } from './-cowatch-titles/CowatchPagination'
import { TitleListFilters } from './-cowatch-titles/TitleListFilters'
import { TitleListTable } from './-cowatch-titles/TitleListTable'
import { objectParticle } from './-cowatch-titles/display'
import { BUTTON, CountChip, PageHeading, TableCard } from './-cowatch-titles/ui'
import {
  COWATCH_MESSAGES,
  isSlug,
  slugMessage,
  slugOf,
} from './-cowatch-titles/messages'

/**
 * 좁히기와 쪽의 유일한 원천은 주소다. 손으로 고친 값은 필드마다 `catch`로 기본값에 접힌다 —
 * 화면이 죽는 대신 「전체」로 돌아가는 것이 잃는 것이 적은 실패다(문의 목록 선례).
 */
const listSearchSchema = z.object({
  query: z.string().trim().min(1).max(100).optional().catch(undefined),
  status: z.enum(COWATCH_STATUSES).optional().catch(undefined),
  page: z.coerce.number().int().positive().catch(1),
})

export const Route = createFileRoute('/cowatch/titles/')({
  validateSearch: listSearchSchema,
  loaderDeps: ({ search }) => search,
  // 실패를 여기서 삼켜야 h1·조건 줄이 남는다 — 로더가 거절하면 라우터 오류 화면이 전부를 덮는다.
  loader: async ({ context, deps }) => {
    await context.queryClient
      .ensureQueryData(cowatchTitlePageQueryOptions(deps))
      .catch(() => undefined)
  },
  component: CowatchTitleListPage,
})

function CowatchTitleListPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const banners = useRouterState({
    select: (state) => ({
      notFound: state.location.state.cowatchTitleNotFound === true,
      deleted: state.location.state.cowatchTitleDeleted,
    }),
  })
  /** 조건을 풀게 만든 실패 — 배너를 한 번 보이는 근거다. 조건을 다시 고르면 지운다. */
  const [resetBy, setResetBy] = useState<unknown>(null)

  useClearOnceStamps(banners.notFound || banners.deleted !== undefined)

  const list = useQuery({
    ...cowatchTitlePageQueryOptions(search),
    placeholderData: keepPreviousData,
  })
  // 「정기 갱신 {n}」 — 정기 갱신 화면과 같은 대상 조회의 길이다(SD-40). 받기 전에는 뺀다.
  const targets = useQuery(refreshTargetsQueryOptions())
  const targetCount =
    targets.data === undefined ? '' : ` · 정기 갱신 ${targets.data.length}`

  const lastPage = list.data
    ? Math.max(1, Math.ceil(list.data.totalCount / list.data.size))
    : 1
  const isOutOfRange = list.data !== undefined && search.page > lastPage

  // 건수가 줄어 없어진 쪽 — 기록 없이 마지막 쪽으로. 기록을 남기면 뒤로 가기가 덫이 된다.
  useEffect(() => {
    if (isOutOfRange) {
      void navigate({
        search: (previous) => ({ ...previous, page: lastPage }),
        replace: true,
      })
    }
  }, [isOutOfRange, lastPage, navigate])

  // 서버가 조건을 거절했다 — 조건을 통째로 풀어 다시 받고 그 사실을 한 번 알린다.
  const isInvalidQuery = isSlug(list.error, 'invalid-query')
  if (isInvalidQuery && resetBy !== list.error) setResetBy(list.error)
  const filterReset = resetBy !== null
  useEffect(() => {
    if (!isInvalidQuery) return
    void navigate({ search: { page: 1 }, replace: true })
  }, [isInvalidQuery, navigate])

  const handleQueryChange = useCallback(
    (query: string | undefined) => {
      setResetBy(null)
      void navigate({
        search: (previous) => ({ ...previous, query, page: 1 }),
        replace: true,
      })
    },
    [navigate],
  )

  function handleStatusChange(status: CowatchStatus | undefined) {
    setResetBy(null)
    void navigate({ search: (previous) => ({ ...previous, status, page: 1 }) })
  }

  const hasFilter = search.query !== undefined || search.status !== undefined
  const data = list.data
  /** 한 쪽에 다 보일 때만 센다 — 목록 조회는 쪽 단위라 넘치면 공개 수를 모른다. */
  const isWhole = data !== undefined && data.totalCount <= data.size
  const publishedCount = isWhole
    ? data.items.filter((item) => item.published).length
    : null
  const episodeTotal = isWhole
    ? data.items.reduce((sum, item) => sum + item.episodeCount, 0)
    : null

  return (
    <section className="flex flex-col gap-5">
      <PageHeading
        title={COWATCH_MESSAGES.listTitle}
        description={COWATCH_MESSAGES.listDescription}
        aside={
          data === undefined ? undefined : (
            <CountChip>
              {publishedCount === null
                ? `전체 ${data.totalCount}작품`
                : `지원 ${publishedCount}작품`}
            </CountChip>
          )
        }
      />

      {banners.notFound && (
        <p role="status" className="text-error text-[13px]">
          {COWATCH_MESSAGES.titleNotFound}
        </p>
      )}
      {banners.deleted !== undefined && (
        <p role="status" className="text-secondary text-[13px]">
          {`${banners.deleted}${objectParticle(banners.deleted)} 지웠다`}
        </p>
      )}
      {filterReset && (
        <p role="status" className="text-secondary text-[13px]">
          {COWATCH_MESSAGES.filterReset}
        </p>
      )}

      <div className="flex flex-col gap-3.5">
        <div className="flex flex-wrap items-center gap-2">
          <TitleListFilters
            query={search.query}
            status={search.status}
            onQueryChange={handleQueryChange}
            onStatusChange={handleStatusChange}
          />
          {data !== undefined && (
            <p className="text-secondary/70 ml-auto text-[10px]">
              {episodeTotal === null
                ? `최근 추가 순 · ${data.totalCount}작품${targetCount}`
                : `최근 추가 순 · ${data.totalCount}작품 · 회차 ${episodeTotal}건${targetCount}`}
            </p>
          )}
          <Link
            to="/cowatch/titles/history"
            search={{ page: 1 }}
            className={`${BUTTON.outlineMd} ${data === undefined ? 'ml-auto' : ''}`}
          >
            변경 이력
          </Link>
          <Link to="/cowatch/titles/new" className={BUTTON.dark}>
            작품 추가
          </Link>
        </div>

        {list.isError && !isInvalidQuery ? (
          <div className="bg-surface rounded-[12px] px-6 py-6">
            <AreaError
              area="같이보기 작품 목록"
              message={
                slugOf(list.error) === 'upstream-unavailable'
                  ? slugMessage('upstream-unavailable')
                  : COWATCH_MESSAGES.loadFailed
              }
              onRetry={() => void list.refetch()}
            />
          </div>
        ) : data === undefined ? (
          <p className="text-secondary py-16 text-center text-[13px]">
            {COWATCH_MESSAGES.loading}
          </p>
        ) : data.totalCount === 0 ? (
          <p
            role="status"
            className="bg-surface text-secondary rounded-[12px] py-24 text-center text-[13px]"
          >
            {hasFilter
              ? COWATCH_MESSAGES.emptyFiltered
              : COWATCH_MESSAGES.emptyAll}
          </p>
        ) : (
          <>
            <TableCard foot={COWATCH_MESSAGES.listFoot}>
              <TitleListTable rows={data.items} />
            </TableCard>
            {data.totalCount > data.size && (
              <CowatchPagination
                label="같이보기 작품 목록"
                page={data.page}
                totalCount={data.totalCount}
                onChange={(page) =>
                  void navigate({
                    search: (previous) => ({ ...previous, page }),
                  })
                }
              />
            )}
          </>
        )}

        <ul
          aria-label="상태 범례"
          className="bg-surface/60 text-primary flex flex-wrap gap-x-3.5 gap-y-1 rounded-[10px] px-4 py-3 text-[10px]"
        >
          {LEGEND.map((line) => (
            <li key={line}>{line}</li>
          ))}
        </ul>
      </div>
    </section>
  )
}

/** 시안 230.0 legend — 상태 알약 셋과 공개의 뜻. */
const LEGEND = [
  '정상 — 링크·러닝타임이 전 회차에 있다',
  '누락 있음 — 링크·러닝타임이 빈 회차가 있다(분모는 TMDB 방영 회차와 직접 추가한 회차)',
  '수집 실패 — 마지막 수집이 실패했다',
  '공개 — 공개 중인 작품만 같이보기에 나간다 · 우리 회차 연결은 상태에 안 들어간다',
]

/**
 * 한 번짜리 배너가 남긴 자국을 지운다 — 브라우저는 새로고침에도 history state를 되살리므로
 * 지우지 않으면 F5마다 같은 안내가 다시 뜬다(문의 목록 선례). 지금 보고 있는 안내는 그대로다.
 */
function useClearOnceStamps(hasStamp: boolean) {
  useEffect(() => {
    if (!hasStamp) return
    const state = window.history.state as Record<string, unknown> | null
    if (state === null) return
    const STAMPS = ['cowatchTitleNotFound', 'cowatchTitleDeleted']
    window.history.replaceState(
      Object.fromEntries(
        Object.entries(state).filter(([key]) => !STAMPS.includes(key)),
      ),
      '',
    )
  }, [hasStamp])
}
