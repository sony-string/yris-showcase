import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Badge, Button } from '@astryxdesign/core'
import { cancelCommand, jobListQueryOptions } from '@/api/anime-overview'
import { REFLECTION_REQUEST, launchJob } from '@/api/job-launch'
import { pendingCommandsQueryOptions } from '@/api/pending-commands'
import { DASHBOARD_POLL_INTERVAL_MS } from '@/api/polling'
import { AreaError } from '@/components/AreaError'
import { CommandRowMeta } from '@/components/CommandRowMeta'
import { RebuildPendingNotice } from '@/components/RebuildPendingNotice'
import type { PendingCommand } from '@/schemas/anime-overview'
import { CancelReasonModal } from './CancelReasonModal'
import { OverviewCard } from './OverviewCard'
import { describeCommandType } from './command-display'
import { formatTimestamp } from './job-display'
import {
  OVERVIEW_MESSAGES,
  describeCommandCancelFailure,
  describeReflectionFailure,
} from './messages'

const CARD_TITLE = '미소화 검수 명령'
const CARD_DESCRIPTION =
  '판정은 즉시 데이터에 반영되지 않습니다 — incremental 잡이 명령을 소화합니다. 원천 사실 명령은 사실 목록의 「사실만 반영」으로도 소화됩니다.'

/**
 * 미소화 검수 명령 카드 — 행 나열·행별 취소·「반영 실행」 트리거.
 *
 * 발주 잠금은 목록이 아니라 `hasActiveJob` 하나로 판정한다. 명령이 0건이어도 활성 잡이 있으면
 * 잠금은 그대로다 — 두 값은 서로를 대신하지 않는다.
 */
export function PendingCommandsCard({ animeId }: { animeId: string }) {
  const queryClient = useQueryClient()
  const { data, isPending, isError, refetch } = useQuery({
    ...pendingCommandsQueryOptions(animeId),
    refetchInterval: DASHBOARD_POLL_INTERVAL_MS,
  })
  const [cancelTarget, setCancelTarget] = useState<PendingCommand | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const commandsQueryKey = pendingCommandsQueryOptions(animeId).queryKey
  const jobsQueryKey = jobListQueryOptions(animeId).queryKey

  const cancelMutation = useMutation({
    mutationFn: (variables: { commandId: string; reason: string }) =>
      cancelCommand(variables.commandId, variables.reason),
    // 성공이든 409(이미 소화)든 목록은 최신화한다 — 화면이 사라진 명령을 계속 들고 있지 않게.
    onSettled: () =>
      queryClient.invalidateQueries({ queryKey: commandsQueryKey }),
    onSuccess: () => {
      setCancelTarget(null)
      setNotice(null)
    },
    onError: (error) => {
      setCancelTarget(null)
      setNotice(describeCommandCancelFailure(error))
    },
  })

  const launchMutation = useMutation({
    mutationFn: () => launchJob(animeId, REFLECTION_REQUEST),
    onSuccess: () => {
      // 접수와 이력 행 생성 사이에 공백이 있어 재조회가 비어 있을 수 있다 — 접수 사실만 알린다.
      setNotice('발주를 접수했습니다 — 실행 이력에 곧 나타납니다')
      void queryClient.invalidateQueries({ queryKey: jobsQueryKey })
      void queryClient.invalidateQueries({ queryKey: commandsQueryKey })
    },
    onError: (error) => setNotice(describeReflectionFailure(error)),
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

  return (
    <OverviewCard
      title={CARD_TITLE}
      description={CARD_DESCRIPTION}
      countLabel={`${data.items.length}건`}
    >
      {data.items.length === 0 ? (
        <p className="text-secondary text-[13px]">
          {OVERVIEW_MESSAGES.emptyCommands}
        </p>
      ) : (
        <PendingCommandList
          animeId={animeId}
          items={data.items}
          onCancel={(command) => {
            setNotice(null)
            setCancelTarget(command)
          }}
        />
      )}

      {notice && (
        <p role="status" className="text-primary text-[13px]">
          {notice}
        </p>
      )}

      <RebuildPendingNotice animeId={animeId} polling />

      <div className="flex items-center justify-between gap-4">
        <p className="text-secondary text-[13px]">
          {data.hasActiveJob
            ? OVERVIEW_MESSAGES.launchLockedByActiveJob
            : OVERVIEW_MESSAGES.reflectionHint}
        </p>
        <Button
          variant="primary"
          label={`반영 실행 (${data.items.length}건)`}
          isDisabled={data.hasActiveJob}
          isLoading={launchMutation.isPending}
          onClick={() => launchMutation.mutate()}
        />
      </div>

      {cancelTarget && (
        <CancelReasonModal
          title="명령 취소"
          description="적재된 검수 명령을 회수합니다 — 사유는 필수 입력이며 활동 기록에 남습니다."
          isReasonRequired
          isSubmitting={cancelMutation.isPending}
          onSubmit={(reason) =>
            cancelMutation.mutate({
              commandId: cancelTarget.commandId,
              reason,
            })
          }
          onClose={() => setCancelTarget(null)}
        />
      )}
    </OverviewCard>
  )
}

interface PendingCommandListProps {
  animeId: string
  items: PendingCommand[]
  onCancel: (command: PendingCommand) => void
}

/** 명령 행 목록 — 이름표·시각·행 보조 표시·취소. */
function PendingCommandList({
  animeId,
  items,
  onCancel,
}: PendingCommandListProps) {
  return (
    // 명령은 소화 전까지 쌓이기만 해서 수십 건이면 카드가 화면을 통째로 차지한다 — 대여섯 행에서
    // 멈추고 안에서 스크롤한다. 반쯤 걸친 다음 행이 «더 있다»의 표지이고, 「반영 실행」은 목록
    // 밖이라 늘 보인다.
    <ul
      aria-label="미소화 명령 목록"
      className="flex max-h-80 flex-col gap-2 overflow-y-auto pr-1"
    >
      {items.map((command) => {
        const label = `${describeCommandType(command.commandType)} · ${command.targetLabel}`
        return (
          <li
            key={command.commandId}
            className="border-border flex items-center gap-3 rounded-[12px] border px-4 py-3"
          >
            <Badge variant="warning" label="소화 대기" />
            {/* 라벨이 길면 잘리므로 전체 값을 툴팁으로 남긴다. */}
            <span
              className="text-primary min-w-0 flex-1 truncate text-[14px]"
              title={label}
            >
              {label}
            </span>
            <span className="text-secondary shrink-0 text-[13px]">
              {formatTimestamp(command.createdAt)}
            </span>
            <CommandRowMeta
              animeId={animeId}
              label={label}
              actorName={command.actorName}
              sourceFact={command.sourceFact}
              digestFailure={command.digestFailure}
            />
            <Button
              variant="secondary"
              size="sm"
              label="취소"
              aria-label={`${label} 취소`}
              onClick={() => onCancel(command)}
            />
          </li>
        )
      })}
    </ul>
  )
}
