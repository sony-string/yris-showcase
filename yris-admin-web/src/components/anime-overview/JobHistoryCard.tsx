import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  animeProgressQueryOptions,
  cancelJob,
  jobListQueryOptions,
} from '@/api/anime-overview'
import { describeLaunchFailure, launchJob } from '@/api/job-launch'
import { pendingCommandsQueryOptions } from '@/api/pending-commands'
import { AreaError } from '@/components/AreaError'
import type { JobCancelResponse, JobRow } from '@/schemas/anime-overview'
import { CancelReasonModal } from './CancelReasonModal'
import { JobHistoryRow } from './JobHistoryRow'
import { OverviewCard } from './OverviewCard'
import { FACT_APPLY_JOB_TYPE, isActiveJobStatus } from './job-display'
import {
  assembleRetryRequest,
  hasLaterSuccess,
  isReflectionJob,
  isRetryRangeConsumed,
} from './job-launch'
import {
  OVERVIEW_MESSAGES,
  describeFactApplyFailure,
  describeJobCancelFailure,
  describeReflectionFailure,
} from './messages'

const CARD_TITLE = '실행 이력'
const CARD_DESCRIPTION =
  'onboarding·incremental·사실만 반영(fact_apply) 잡을 최근 실행부터 시간 역순으로 확인합니다. 펼침 상태는 폴링에도 유지됩니다.'

interface JobHistoryCardProps {
  animeId: string
  /** 펼친 잡 id 집합 — 폴링이 행을 다시 그려도 펼침이 풀리지 않도록 화면이 들고 있다. */
  expandedJobIds: Set<string>
  onJobToggle: (jobId: string) => void
}

/** 실행 이력 카드 — 전량 아코디언·잡 취소·실패 잡 재시도. */
export function JobHistoryCard({
  animeId,
  expandedJobIds,
  onJobToggle,
}: JobHistoryCardProps) {
  const queryClient = useQueryClient()
  const { data, isPending, isError, refetch } = useQuery(
    jobListQueryOptions(animeId),
  )
  // 재시도 시작 회차의 근거는 히어로 조회가 싣는 진행 총합이다 — 같은 쿼리라 요청은 겹치지 않는다.
  const progressQuery = useQuery(animeProgressQueryOptions(animeId))
  const [cancelTarget, setCancelTarget] = useState<JobRow | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [acceptedStamps, setAcceptedStamps] = useState<
    Record<string, JobCancelResponse>
  >({})

  const jobsQueryKey = jobListQueryOptions(animeId).queryKey
  const commandsQueryKey = pendingCommandsQueryOptions(animeId).queryKey

  const cancelMutation = useMutation({
    mutationFn: (variables: { jobId: string; reason: string }) =>
      cancelJob(variables.jobId, variables.reason),
    onSuccess: (stamp, variables) => {
      // 응답의 접수 스탬프를 즉시 그린다. 멱등이라 다음 폴링도 같은 값을 싣는다.
      setAcceptedStamps((previous) => ({
        ...previous,
        [variables.jobId]: stamp,
      }))
      setCancelTarget(null)
      setNotice(null)
      void queryClient.invalidateQueries({ queryKey: jobsQueryKey })
    },
    onError: (error) => {
      setCancelTarget(null)
      setNotice(describeJobCancelFailure(error))
      void queryClient.invalidateQueries({ queryKey: jobsQueryKey })
    },
  })

  const retryMutation = useMutation({
    mutationFn: (job: JobRow) =>
      launchJob(
        animeId,
        assembleRetryRequest(
          job,
          progressQuery.data?.progressedThrough ?? null,
        ),
      ),
    onSuccess: () => {
      setNotice('재시도를 접수했습니다 — 실행 이력에 곧 나타납니다')
      void queryClient.invalidateQueries({ queryKey: jobsQueryKey })
      void queryClient.invalidateQueries({ queryKey: commandsQueryKey })
    },
    // 재시도는 원래 잡과 같은 발주라 거절 사유도 그 유형의 문구로 읽는다.
    onError: (error, job) =>
      setNotice(
        job.jobType === FACT_APPLY_JOB_TYPE
          ? describeFactApplyFailure(error)
          : isReflectionJob(job)
            ? describeReflectionFailure(error)
            : describeLaunchFailure(error),
      ),
  })

  if (isPending) {
    return (
      <OverviewCard title={CARD_TITLE} description={CARD_DESCRIPTION}>
        <p className="text-secondary text-[13px]">
          {OVERVIEW_MESSAGES.loading}
        </p>
      </OverviewCard>
    )
  }

  if (isError) {
    return (
      <OverviewCard title={CARD_TITLE} description={CARD_DESCRIPTION}>
        <AreaError
          area={CARD_TITLE}
          onRetry={() => {
            void refetch()
          }}
        />
      </OverviewCard>
    )
  }

  // 잠금 판정의 사실은 하나다 — 이 영역은 자기 응답의 잡 상태에서 활성 여부를 도출한다.
  const jobs = data.items
  const hasActiveJob = jobs.some((job) => isActiveJobStatus(job.status))
  const progressedThrough = progressQuery.data?.progressedThrough ?? null

  function retryLockReason(job: JobRow) {
    if (hasActiveJob) return OVERVIEW_MESSAGES.launchLockedByActiveJob
    if (job.jobType === FACT_APPLY_JOB_TYPE) {
      return hasLaterSuccess(job, jobs)
        ? OVERVIEW_MESSAGES.factApplyRetryLockedByLaterSuccess
        : null
    }
    // 반영 잡은 완료 구간으로 잠그지 않는 대신, 뒤에 성공한 실행이 있으면 잠근다.
    if (isReflectionJob(job) && hasLaterSuccess(job, jobs)) {
      return OVERVIEW_MESSAGES.retryLockedByLaterSuccess
    }
    if (isRetryRangeConsumed(job, progressedThrough)) {
      return OVERVIEW_MESSAGES.retryLockedByProgress
    }
    return null
  }

  function retryOf(job: JobRow) {
    if (job.status !== 'failed') return null
    const lockReason = retryLockReason(job)
    return {
      lockReason,
      onRetry: () => {
        setNotice(null)
        retryMutation.mutate(job)
      },
    }
  }

  return (
    <OverviewCard
      title={CARD_TITLE}
      description={CARD_DESCRIPTION}
      countLabel={`${data.items.length}건`}
    >
      {notice && (
        <p role="status" className="text-primary text-[13px]">
          {notice}
        </p>
      )}

      {data.items.length === 0 ? (
        <p className="text-secondary text-[13px]">
          {OVERVIEW_MESSAGES.emptyJobs}
        </p>
      ) : (
        <ul className="flex flex-col gap-2">
          {data.items.map((job) => (
            <JobHistoryRow
              key={job.jobId}
              animeId={animeId}
              job={job}
              isExpanded={expandedJobIds.has(job.jobId)}
              onToggle={() => onJobToggle(job.jobId)}
              onCancel={
                isActiveJobStatus(job.status)
                  ? () => {
                      setNotice(null)
                      setCancelTarget(job)
                    }
                  : null
              }
              retry={retryOf(job)}
              acceptedStamp={
                acceptedStamps[job.jobId]
                  ? {
                      requestedAt: acceptedStamps[job.jobId].cancelRequestedAt,
                      requestedBy: acceptedStamps[job.jobId].cancelRequestedBy,
                    }
                  : null
              }
            />
          ))}
        </ul>
      )}

      {cancelTarget && (
        <CancelReasonModal
          title="잡 취소"
          description="실행 중인 잡의 취소를 요청합니다 — 사유는 선택 입력입니다. 접수되면 행에 요청자·시각이 표시됩니다."
          isReasonRequired={false}
          isSubmitting={cancelMutation.isPending}
          onSubmit={(reason) =>
            cancelMutation.mutate({ jobId: cancelTarget.jobId, reason })
          }
          onClose={() => setCancelTarget(null)}
        />
      )}
    </OverviewCard>
  )
}
