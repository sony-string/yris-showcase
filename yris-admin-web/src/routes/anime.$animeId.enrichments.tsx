import { useCallback, useEffect, useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import {
  FAILED_CONDITIONS,
  enrichmentCandidatePageQueryOptions,
} from '@/api/enrichment'
import type {
  EnrichmentCandidateRequest,
  FailedCondition,
} from '@/api/enrichment'
import { AreaError } from '@/components/AreaError'
import { workspaceTabLabel } from '@/lib/workspace-tabs'
import type { EnrichmentCandidate } from '@/schemas/enrichment'
import { CandidatePagination } from './-enrichment/CandidatePagination'
import { DecisionDialog } from './-enrichment/DecisionDialog'
import { EnrichmentCard } from './-enrichment/EnrichmentCard'
import { EnrichmentFilters } from './-enrichment/EnrichmentFilters'
import type { EnrichmentFilterValue } from './-enrichment/EnrichmentFilters'
import { ENRICHMENT_MESSAGES, describeFailure } from './-enrichment/messages'
import { useEnrichmentDecisions } from './-enrichment/use-enrichment-decisions'

/** 탭 이름은 탭바와 같은 상수를 읽는다 — 문자열 재선언 금지(ARCH-FDH-134 LD-2). */
const SECTION_TITLE = workspaceTabLabel('/anime/$animeId/enrichments')

/**
 * 좁히기·쪽 상태의 유일한 원천은 주소다 — 서버가 좁히므로 주소가 곧 조회 키이고, 새로고침·링크
 * 공유가 그대로 성립한다(ARCH §3 · 글로서리 탭 선례).
 *
 * 필드마다 `catch`를 두어 손으로 고친 값은 기본값으로 접힌다. 화면이 죽는 대신 그 축만 「전체」로
 * 돌아가는 것이 어드민이 잃는 것이 적은 실패다.
 *
 * **쪽 크기는 주소에도 요청에도 담지 않는다** — 서버 기본값을 쓰고 응답이 돌려준 값을 그린다.
 */
const enrichmentSearchSchema = z.object({
  episodeFrom: z.coerce.number().int().positive().optional().catch(undefined),
  episodeTo: z.coerce.number().int().positive().optional().catch(undefined),
  blockType: z.string().optional().catch(undefined),
  failedCondition: z.enum(FAILED_CONDITIONS).optional().catch(undefined),
  page: z.coerce.number().int().positive().catch(1),
})

type EnrichmentSearch = z.infer<typeof enrichmentSearchSchema>

/** 좁히기가 거부됐을 때 되돌아갈 자리 — 조건 없음 · 1쪽. */
const DEFAULT_SEARCH: EnrichmentSearch = {
  episodeFrom: undefined,
  episodeTo: undefined,
  blockType: undefined,
  failedCondition: undefined,
  page: 1,
}

export const Route = createFileRoute('/anime/$animeId/enrichments')({
  validateSearch: (search: Record<string, unknown>) =>
    enrichmentSearchSchema.parse(search),
  component: AnimeEnrichmentsPage,
})

function toRequest(search: EnrichmentSearch): EnrichmentCandidateRequest {
  return {
    episodeFrom: search.episodeFrom ?? null,
    episodeTo: search.episodeTo ?? null,
    blockType: search.blockType ?? null,
    failedCondition: search.failedCondition ?? null,
    page: search.page,
  }
}

/** 드롭다운은 슬러그 5종만 내지만, 주소로 들어오는 값과 형을 맞추려면 여기서 한 번 좁힌다. */
function toFailedCondition(value: string | null): FailedCondition | undefined {
  return FAILED_CONDITIONS.find((slug) => slug === value)
}

/** 좁히기가 하나라도 걸렸나 — 「큐가 비었다」와 「조건에 맞는 것이 없다」를 가르는 값이다(FR-9). */
function isNarrowed(search: EnrichmentSearch) {
  return (
    search.episodeFrom !== undefined ||
    search.episodeTo !== undefined ||
    search.blockType !== undefined ||
    search.failedCondition !== undefined ||
    search.page > 1
  )
}

/**
 * `보강 후보` 탭 — 서버가 좁힌 한 쪽을 카드로 세우고, 승격·반려·회수 셋을 그 카드에서 끝낸다.
 *
 * 목록을 상태로 거르지 않는다 — 소화된 후보는 대기 모수를 벗어나 다음 조회에서 사라진다
 * (ARCH §4 불변식 ②). 화면이 다시 정렬하지도 않는다(회차 오름차순과 동률 규칙은 서버가 확정).
 */
function AnimeEnrichmentsPage() {
  const { animeId } = Route.useParams()
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const decisions = useEnrichmentDecisions(animeId)
  /** 좁히기가 거부돼 기본값으로 되돌렸다는 사실 — 되돌린 뒤에도 남아야 어드민이 안다. */
  const [wasQueryRejected, setWasQueryRejected] = useState(false)

  const { data, isPending, isError, error, refetch, isPlaceholderData } =
    useQuery({
      ...enrichmentCandidatePageQueryOptions(animeId, toRequest(search)),
      placeholderData: keepPreviousData,
    })

  const listFailure = isError ? describeFailure(error) : null
  const resetsFilters = listFailure?.resetsFilters ?? false

  // 되돌렸다는 사실은 렌더 중에 붙인다 — 되돌린 뒤에는 조회가 성공해 오류가 사라지므로,
  // 이 값이 없으면 「왜 조건이 풀렸는지」가 화면에서 사라진다(케이스 41).
  if (resetsFilters && !wasQueryRejected) setWasQueryRejected(true)

  useEffect(() => {
    if (!resetsFilters) return
    void navigate({ search: DEFAULT_SEARCH, replace: true })
  }, [resetsFilters, navigate])

  /**
   * 좁히기가 바뀌면 쪽을 1로 되돌린다 — 3쪽에서 필터를 걸면 빈 화면이 뜬다.
   *
   * 주소 갱신은 `replace: true`다 — 지연 뒤 갱신마다 히스토리가 쌓이면 뒤로가기가 글자 수만큼
   * 필요해진다. 쪽 이동만 히스토리에 남긴다(SPEC §3).
   */
  const handleFilterChange = useCallback(
    (next: Partial<EnrichmentFilterValue>) => {
      setWasQueryRejected(false)
      void navigate({
        search: (previous) => ({
          ...previous,
          ...(next.episodeFrom !== undefined && {
            episodeFrom: next.episodeFrom ?? undefined,
          }),
          ...(next.episodeTo !== undefined && {
            episodeTo: next.episodeTo ?? undefined,
          }),
          ...(next.blockType !== undefined && {
            blockType: next.blockType ?? undefined,
          }),
          ...(next.failedCondition !== undefined && {
            failedCondition: toFailedCondition(next.failedCondition),
          }),
          page: 1,
        }),
        replace: true,
      })
    },
    [navigate],
  )

  function handlePageChange(page: number) {
    setWasQueryRejected(false)
    void navigate({ search: (previous) => ({ ...previous, page }) })
  }

  const rows = data?.items ?? []

  return (
    <div className="flex flex-col gap-5">
      <section
        aria-label={SECTION_TITLE}
        className="border-border bg-surface flex flex-col rounded-lg border"
      >
        <div className="flex flex-col gap-3 px-[22px] pt-5 pb-4">
          <h2 className="text-primary text-[17px] font-bold">
            {SECTION_TITLE}
          </h2>
          <EnrichmentFilters
            value={{
              episodeFrom: search.episodeFrom ?? null,
              episodeTo: search.episodeTo ?? null,
              blockType: search.blockType ?? null,
              failedCondition: search.failedCondition ?? null,
            }}
            onChange={handleFilterChange}
          />
          {wasQueryRejected && (
            <p role="status" className="text-error text-[12.5px]">
              {ENRICHMENT_MESSAGES.invalidQuery}
            </p>
          )}
        </div>

        {isPending && (
          <p className="text-secondary px-[22px] pb-5 text-[13px]">
            {ENRICHMENT_MESSAGES.loading}
          </p>
        )}

        {listFailure && !resetsFilters && (
          <div className="px-[22px] pb-5">
            <AreaError
              area={SECTION_TITLE}
              message={listFailure.message}
              onRetry={
                listFailure.retryable
                  ? () => {
                      void refetch()
                    }
                  : undefined
              }
            />
          </div>
        )}

        {data && !isError && (
          <CandidateList
            animeId={animeId}
            isNarrowed={isNarrowed(search)}
            isStale={isPlaceholderData}
            page={data.page}
            size={data.size}
            totalCount={data.totalCount}
            rows={rows}
            decisions={decisions}
            onPageChange={handlePageChange}
          />
        )}
      </section>

      {decisions.dialog && (
        <DecisionDialog
          kind={decisions.dialog.kind}
          candidate={decisions.dialog.candidate}
          initialReason={decisions.dialog.reason}
          isSubmitting={decisions.isSubmitting}
          submitError={decisions.submitError}
          onSubmit={decisions.submit}
          onClose={decisions.closeDialog}
        />
      )}
    </div>
  )
}

interface CandidateListProps {
  animeId: string
  isNarrowed: boolean
  isStale: boolean
  page: number
  size: number
  totalCount: number
  rows: EnrichmentCandidate[]
  decisions: ReturnType<typeof useEnrichmentDecisions>
  onPageChange: (page: number) => void
}

/**
 * 카드 목록과 쪽 나누기 줄.
 *
 * 빈 상태가 둘이다 — 좁히기 없이 0건이면 「대기 후보가 없습니다」(큐가 실제로 비었다), 좁힌
 * 결과만 0건이면 「조건에 맞는 후보가 없습니다」. 데이터가 없는 것인지 조건이 좁은 것인지
 * 어드민이 알아야 한다(FR-9 · US-1.4).
 */
function CandidateList({
  animeId,
  isNarrowed,
  isStale,
  page,
  size,
  totalCount,
  rows,
  decisions,
  onPageChange,
}: CandidateListProps) {
  if (rows.length === 0) {
    return (
      <p
        role="status"
        className="border-border text-secondary border-t py-10 text-center text-[13px]"
      >
        {totalCount === 0 && !isNarrowed
          ? ENRICHMENT_MESSAGES.emptyQueue
          : ENRICHMENT_MESSAGES.emptyNarrowed}
      </p>
    )
  }

  return (
    <div className={`flex flex-col ${isStale ? 'opacity-60' : ''}`}>
      <ul
        aria-busy={isStale}
        aria-label={ENRICHMENT_MESSAGES.listLabel}
        className="border-border flex flex-col gap-3 border-t px-[22px] py-4"
      >
        {rows.map((candidate) => (
          <li key={candidate.candidateId}>
            <EnrichmentCard
              animeId={animeId}
              candidate={candidate}
              failure={decisions.failureOf(candidate.candidateId)}
              onPromote={() => decisions.openDialog('promote', candidate)}
              onReject={() => decisions.openDialog('reject', candidate)}
              onWithdraw={() => decisions.openDialog('withdraw', candidate)}
              onRetry={() => decisions.retry(candidate)}
            />
          </li>
        ))}
      </ul>
      <CandidatePagination
        page={page}
        size={size}
        totalCount={totalCount}
        rowCount={rows.length}
        onPageChange={onPageChange}
      />
    </div>
  )
}
