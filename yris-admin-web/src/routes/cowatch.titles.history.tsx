import { useEffect, useState } from 'react'
import { Link, createFileRoute } from '@tanstack/react-router'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import {
  COWATCH_PAGE_SIZE,
  cowatchHistoryPageQueryOptions,
} from '@/api/cowatch-titles'
import { AreaError } from '@/components/AreaError'
import { CowatchPagination } from './-cowatch-titles/CowatchPagination'
import { HistoryFilters } from './-cowatch-titles/HistoryFilters'
import { HistoryTable } from './-cowatch-titles/HistoryTable'
import { BUTTON, CountChip, PageHeading, TableCard } from './-cowatch-titles/ui'
import {
  COWATCH_MESSAGES,
  HISTORY_ACTIONS,
  isSlug,
} from './-cowatch-titles/messages'

const ACTION_VALUES = HISTORY_ACTIONS.map((row) => row.action) as [
  string,
  ...string[],
]

const historySearchSchema = z.object({
  titleId: z.coerce.number().int().positive().optional().catch(undefined),
  action: z.enum(ACTION_VALUES).optional().catch(undefined),
  page: z.coerce.number().int().positive().catch(1),
})

export const Route = createFileRoute('/cowatch/titles/history')({
  validateSearch: historySearchSchema,
  loaderDeps: ({ search }) => search,
  loader: async ({ context, deps }) => {
    await context.queryClient
      .ensureQueryData(cowatchHistoryPageQueryOptions(deps))
      .catch(() => undefined)
  },
  component: CowatchHistoryPage,
})

/** 시안 230.5 머리 설명 — 빵부스러기(「같이보기 작품 › 변경 이력」)가 설명 줄 앞에 붙어 있다. */
const HISTORY_DESCRIPTION =
  '같이보기 작품 › 변경 이력 · 수집·수정·연결·공개 전환·삭제를 누가 언제 했는지 남는다. 지운 작품의 이력도 남는다'

/** 시안 230.5 표 바닥 안내. */
const HISTORY_FOOT =
  '작품을 지워도 이력은 남는다 · 동시 수정은 나중 저장이 이긴다 — 덮인 값은 여기서 되짚는다 · 기록 없이 되는 변경은 없다'

/**
 * 같이보기 변경 이력(FR-10, US-5.5 · 시안 230.5). 경로가 목록과 앞부분이 같아 사이드바 강조가
 * 유지된다. 작품·한 일로 거르고 서버가 20개씩 나눈다.
 *
 * 머리 칩은 시안의 「최근 300건」 대신 「최신순 · 20건씩」이다 — 서버는 300건으로 자르지 않고 20개씩
 * 쪽을 나눈다(web §3.7). 조건 줄 오른쪽 건수는 지금 조건의 전체 건수다.
 */
function CowatchHistoryPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  /** 조건을 풀게 만든 실패 — 배너를 한 번 보이는 근거다. 조건을 다시 고르면 지운다. */
  const [resetBy, setResetBy] = useState<unknown>(null)
  const history = useQuery({
    ...cowatchHistoryPageQueryOptions(search),
    placeholderData: keepPreviousData,
  })

  const lastPage = history.data
    ? Math.max(1, Math.ceil(history.data.totalCount / history.data.size))
    : 1
  const isOutOfRange = history.data !== undefined && search.page > lastPage
  useEffect(() => {
    if (isOutOfRange) {
      void navigate({
        search: (previous) => ({ ...previous, page: lastPage }),
        replace: true,
      })
    }
  }, [isOutOfRange, lastPage, navigate])

  const isInvalidQuery = isSlug(history.error, 'invalid-query')
  if (isInvalidQuery && resetBy !== history.error) setResetBy(history.error)
  const filterReset = resetBy !== null
  useEffect(() => {
    if (!isInvalidQuery) return
    void navigate({ search: { page: 1 }, replace: true })
  }, [isInvalidQuery, navigate])

  // 거른 작품의 이름은 첫 행의 표지다 — 0건이면 번호로 적는다.
  const titleLabel =
    search.titleId !== undefined && history.data !== undefined
      ? (history.data.items[0]?.targetLabel ?? null)
      : null

  function handleFilter(next: { titleId?: number; action?: string }) {
    setResetBy(null)
    void navigate({ search: (previous) => ({ ...previous, ...next, page: 1 }) })
  }

  const data = history.data

  return (
    <section className="flex flex-col gap-5">
      <PageHeading
        title={
          search.titleId === undefined
            ? '변경 이력'
            : `변경 이력 · ${titleLabel ?? `작품 #${search.titleId}`}`
        }
        description={HISTORY_DESCRIPTION}
        aside={<CountChip>{`최신순 · ${COWATCH_PAGE_SIZE}건씩`}</CountChip>}
      />

      {filterReset && (
        <p role="status" className="text-secondary text-[13px]">
          {COWATCH_MESSAGES.filterReset}
        </p>
      )}

      <div className="flex flex-col gap-3.5">
        <div className="flex flex-wrap items-center gap-2">
          <HistoryFilters
            titleId={search.titleId}
            titleLabel={titleLabel}
            action={search.action}
            onTitleChange={(titleId) => handleFilter({ titleId })}
            onActionChange={(action) => handleFilter({ action })}
          />
          {data !== undefined && (
            <p className="text-secondary/70 ml-auto text-[10px]">
              {`${data.totalCount}건`}
            </p>
          )}
          <Link
            to="/cowatch/titles"
            search={{ page: 1 }}
            className={`${BUTTON.outlineMd} ${data === undefined ? 'ml-auto' : ''}`}
          >
            목록으로
          </Link>
        </div>

        {history.isError && !isInvalidQuery ? (
          <div className="bg-surface rounded-[12px] px-6 py-6">
            <AreaError
              area="같이보기 변경 이력"
              message={COWATCH_MESSAGES.loadFailed}
              onRetry={() => void history.refetch()}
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
            {COWATCH_MESSAGES.historyEmpty}
          </p>
        ) : (
          <>
            <TableCard foot={HISTORY_FOOT}>
              <HistoryTable rows={data.items} />
            </TableCard>
            {data.totalCount > data.size && (
              <CowatchPagination
                label="같이보기 변경 이력"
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
      </div>
    </section>
  )
}
