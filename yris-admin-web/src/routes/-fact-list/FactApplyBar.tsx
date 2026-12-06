import { useState } from 'react'
import { Link } from '@tanstack/react-router'
import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query'
import { Button } from '@astryxdesign/core/Button'
import { jobListQueryOptions } from '@/api/anime-overview'
import { factListQueryOptions } from '@/api/fact-list'
import { FACT_APPLY_REQUEST, launchJob } from '@/api/job-launch'
import { pendingCommandsQueryOptions } from '@/api/pending-commands'
import { AreaError } from '@/components/AreaError'
import { RebuildPendingNotice } from '@/components/RebuildPendingNotice'
import { FACT_APPLY_JOB_TYPE } from '@/components/anime-overview/job-display'
import {
  OVERVIEW_MESSAGES,
  describeFactApplyFailure,
} from '@/components/anime-overview/messages'
import { useConfirm } from '@/components/confirm/use-confirm'
import { ApiError } from '@/lib/fetch-client'
import type { FactSearch } from './search-schema'
import { useFactSubjectRefresh } from './use-fact-subject-refresh'

const AREA = '사실만 반영'
const CONFIRM_DESCRIPTION =
  '블록 재생성·재번역·글로서리·이 뷰만 고치기 명령은 그대로 남습니다. 뷰의 판·승인·게시는 바뀌지 않고 챗봇 데이터는 바로 바뀝니다. 바뀐 사실은 다시 채점·임베딩되어 비용이 듭니다.'

interface FactApplyBarProps {
  animeId: number
  search: FactSearch
  /** 안내 줄의 「새로 읽기」 — 다시 만들어질 뷰·목록·블록 뷰를 다시 읽는다. */
  onRefresh: () => void
}

/**
 * 「사실만 반영」 발주 막대 — 대기·소화 실패 원천 사실 명령 수(작품 전체 값이라 필터와 무관),
 * 다시 만들어질 뷰 안내, 발주 단추. 접수 시점에는 사실이 아직 안 바뀌어 사실 목록은 다시 받지
 * 않는다 — 진행은 개요 탭 실행 이력에서 본다.
 */
export function FactApplyBar({
  animeId,
  search,
  onRefresh,
}: FactApplyBarProps) {
  const queryClient = useQueryClient()
  const confirm = useConfirm()
  const list = useInfiniteQuery(factListQueryOptions(animeId, search))
  const pending = useQuery(pendingCommandsQueryOptions(animeId))
  const jobs = useQuery({
    ...jobListQueryOptions(String(animeId)),
    refetchInterval: false,
  })
  const refreshSummary = useFactSubjectRefresh(animeId, search)
  const [notice, setNotice] = useState<{
    text: string
    isAccepted: boolean
  } | null>(null)

  const launch = useMutation({
    mutationFn: () => launchJob(animeId, FACT_APPLY_REQUEST),
    onSuccess: () => {
      setNotice({
        text: '사실만 반영을 접수했습니다 — 진행은 작품 개요의 실행 이력에서 볼 수 있고, 끝난 뒤 이 화면을 새로 읽으면 다시 만들어질 뷰 수가 보입니다',
        isAccepted: true,
      })
      void queryClient.invalidateQueries({
        queryKey: jobListQueryOptions(String(animeId)).queryKey,
      })
      void queryClient.invalidateQueries({
        queryKey: pendingCommandsQueryOptions(animeId).queryKey,
      })
    },
    onError: (error) => {
      setNotice({ text: describeFactApplyFailure(error), isAccepted: false })
      if (
        error instanceof ApiError &&
        error.type === 'no-pending-fact-commands'
      ) {
        void queryClient.invalidateQueries({
          queryKey: pendingCommandsQueryOptions(animeId).queryKey,
        })
        void refreshSummary(null)
      }
    },
  })

  if (list.isError && !list.isFetchNextPageError) {
    return (
      <AreaError
        area={AREA}
        onRetry={() => {
          void list.refetch()
        }}
      />
    )
  }

  const summary = list.data?.pages[0]?.summary
  const count = summary?.pendingSourceCommandCount ?? 0
  const failed = summary?.failedSourceCommandCount ?? 0
  const latest = jobs.data?.items.find(
    (job) => job.jobType === FACT_APPLY_JOB_TYPE,
  )
  const blockedReason = !summary
    ? '불러오는 중'
    : pending.data?.hasActiveJob
      ? OVERVIEW_MESSAGES.launchLockedByActiveJob
      : count === 0
        ? '고치거나 지운 사실이 없습니다 — 사실 목록에서 고치거나 지운 뒤 반영합니다'
        : null

  async function handleApply() {
    setNotice(null)
    const isConfirmed = await confirm({
      title: '사실만 반영',
      description: `대기 중인 원천 사실 명령 ${count}건만 소화합니다. ${CONFIRM_DESCRIPTION}`,
      confirmLabel: '사실만 반영',
    })
    if (isConfirmed) launch.mutate()
  }

  return (
    <section
      aria-label={AREA}
      className="border-border bg-surface flex flex-col gap-2 rounded-lg border px-[18px] py-3"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-primary text-[13px]">
          {!summary
            ? '불러오는 중'
            : count === 0
              ? '대기 중인 원천 사실 명령이 없습니다'
              : `대기 중인 원천 사실 명령 ${count}건${failed > 0 ? ` · 소화 실패 ${failed}건 — 다시 고치거나 취소하세요` : ''}`}
        </p>
        <div className="flex items-center gap-2">
          {blockedReason && summary && (
            <span className="text-secondary text-[12.5px]">
              {blockedReason}
            </span>
          )}
          <Button
            variant="primary"
            label={`사실만 반영 (${count}건)`}
            isDisabled={blockedReason !== null}
            isLoading={launch.isPending}
            onClick={() => {
              void handleApply()
            }}
          />
        </div>
      </div>
      <RebuildPendingNotice animeId={animeId} onRefresh={onRefresh} />
      {latest?.status === 'failed' && (
        <p className="text-error text-[12.5px]">
          최근 사실만 반영 실패 — {latest.failureReason ?? '사유 없음'}
        </p>
      )}
      {(latest?.status === 'queued' || latest?.status === 'running') && (
        <p className="text-secondary text-[12.5px]">사실만 반영 실행 중</p>
      )}
      {notice && (
        <p role="status" className="text-primary text-[12.5px]">
          {notice.text}{' '}
          {notice.isAccepted && (
            <Link
              to="/anime/$animeId/overviews"
              params={{ animeId: String(animeId) }}
              className="text-brand-coral font-bold"
            >
              작품 개요로
            </Link>
          )}
        </p>
      )}
    </section>
  )
}
