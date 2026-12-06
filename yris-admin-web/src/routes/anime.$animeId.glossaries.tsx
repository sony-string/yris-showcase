import { Link, createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import {
  glossaryListQueryOptions,
  manualTermListQueryOptions,
} from '@/api/glossary'
import { AreaError } from '@/components/AreaError'
import { GlossaryFilters } from './-glossary/GlossaryFilters'
import { GlossaryTable } from './-glossary/GlossaryTable'
import { ManualTermSection } from './-glossary/ManualTermSection'
import {
  GLOSSARY_PERSONS,
  GLOSSARY_STATUSES,
  countPending,
  narrowEntries,
} from './-glossary/filters'
import type { GlossaryFilterState } from './-glossary/filters'
import { GLOSSARY_MESSAGES } from './-glossary/messages'

const SECTION_TITLE = GLOSSARY_MESSAGES.entrySectionTitle

/**
 * 좁히기 상태의 유일한 원천은 주소다 — 새로고침과 링크 공유가 공짜로 성립한다.
 *
 * 필드마다 `catch`를 두어 손으로 고친 값은 기본값으로 접힌다. 화면이 죽는 대신 「전체」로
 * 돌아가는 것이 어드민이 잃는 것이 적은 실패다.
 */
const glossarySearchSchema = z.object({
  status: z.enum(GLOSSARY_STATUSES).catch('all'),
  person: z.enum(GLOSSARY_PERSONS).catch('all'),
  q: z.string().catch(''),
  page: z.coerce.number().int().positive().catch(1),
})

export const Route = createFileRoute('/anime/$animeId/glossaries')({
  validateSearch: (search: Record<string, unknown>) =>
    glossarySearchSchema.parse(search),
  /**
   * 조회 2종을 미리 받아 둔다. 실패를 여기서 삼키는 것이 **영역 격리의 조건**이다 — 로더가
   * 거절하면 라우터 오류 화면이 탭 전체를 덮어, 한 영역의 실패가 다른 영역까지 지운다.
   */
  loader: async ({ context, params }) => {
    await Promise.all([
      context.queryClient
        .ensureQueryData(glossaryListQueryOptions(params.animeId))
        .catch(() => undefined),
      context.queryClient
        .ensureQueryData(manualTermListQueryOptions(params.animeId))
        .catch(() => undefined),
    ])
  },
  component: AnimeGlossariesPage,
})

/**
 * 글로서리 탭 — 등재 표와 수기 사전 두 영역을 배치한다.
 *
 * 좁히기·잔량 계수·쪽 나누기가 전부 이미 받은 배열 위의 계산이라 필터를 바꿔도 네트워크가 돌지
 * 않는다(ARCH §6 LD-2). 그래서 조회는 여기 한 번이고 아래로는 배열이 내려간다.
 */
function AnimeGlossariesPage() {
  const { animeId } = Route.useParams()
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const { data, isPending, isError, refetch } = useQuery(
    glossaryListQueryOptions(animeId),
  )

  const filter: GlossaryFilterState = {
    status: search.status,
    person: search.person,
    q: search.q,
  }

  /** 좁히기가 바뀌면 첫 쪽으로 돌아간다 — 3쪽에서 필터를 걸면 빈 화면이 뜬다. */
  function handleFilterChange(next: Partial<GlossaryFilterState>) {
    void navigate({
      search: (prev) => ({ ...prev, ...next, page: 1 }),
      replace: true,
    })
  }

  function handlePageChange(page: number) {
    void navigate({ search: (prev) => ({ ...prev, page }) })
  }

  const entries = data?.items ?? []
  const rows = narrowEntries(entries, filter)

  return (
    <div className="flex flex-col gap-5">
      <section
        aria-label={SECTION_TITLE}
        className="border-border bg-surface flex flex-col rounded-lg border"
      >
        <div className="flex flex-col gap-3 px-[22px] pt-5 pb-4">
          <div className="flex items-center justify-between gap-4">
            <div className="flex items-center gap-2">
              <h2 className="text-primary text-[17px] font-bold">
                {SECTION_TITLE}
              </h2>
              <span className="bg-brand-coral-tint text-brand-coral rounded-full px-[10px] py-[3px] text-[11px] font-bold">
                {GLOSSARY_MESSAGES.entrySectionBadge}
              </span>
            </div>
            <p className="text-secondary text-[12px]">{entries.length}건</p>
          </div>
          <p className="text-secondary text-[13px]">
            {GLOSSARY_MESSAGES.entrySectionDescription}
          </p>
          <GlossaryFilters
            animeId={animeId}
            counts={countPending(entries)}
            filter={filter}
            onFilterChange={handleFilterChange}
          />
        </div>

        {isPending && (
          <p className="text-secondary px-[22px] pb-5 text-[13px]">
            {GLOSSARY_MESSAGES.loading}
          </p>
        )}

        {isError && (
          <div className="px-[22px] pb-5">
            <AreaError
              area={SECTION_TITLE}
              onRetry={() => {
                void refetch()
              }}
            />
          </div>
        )}

        {data && (
          <GlossaryTable
            animeId={animeId}
            rows={rows}
            totalCount={entries.length}
            page={search.page}
            onPageChange={handlePageChange}
          />
        )}
      </section>

      <ManualTermSection animeId={animeId} />

      {/* 반영 시점과 반영 실행 자리를 화면에 상주시킨다 — 교정 성공 안내만으로는 나중에 들어온
       * 어드민이 「왜 목록의 표기가 그대로인가」를 알 수 없다(SD-9). */}
      <p className="text-secondary flex flex-wrap items-center gap-2 text-[12.5px]">
        {GLOSSARY_MESSAGES.applyNotice}
        <Link
          to="/anime/$animeId/overviews"
          params={{ animeId }}
          className="text-brand-coral font-bold"
        >
          작품 개요 탭으로 이동
        </Link>
      </p>
    </div>
  )
}
