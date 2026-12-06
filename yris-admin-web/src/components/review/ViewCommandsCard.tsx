import { useState } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import { Badge, Button } from '@astryxdesign/core'
import { cancelCommand, viewCommandsQueryOptions } from '@/api/review'
import { AreaError } from '@/components/AreaError'
import { CommandRowMeta } from '@/components/CommandRowMeta'
import type { ViewCommand } from '@/schemas/review'
import { CancelReasonModal } from './CancelReasonModal'
import { ReviewCard } from './ReviewCard'
import { describeCommandType } from './command-display'
import { formatTimestamp } from './timestamp'
import {
  REVIEW_MESSAGES,
  describeCommandCancelFailure,
  formatPendingCommandBlock,
} from './messages'

const CARD_TITLE = '이 뷰의 미소화 명령'

interface ViewCommandsCardProps {
  animeId: string
  viewKey: string
  /** 취소가 끝나면 재조회 지도를 태운다 — 명령 목록과 상세(승인 가드)가 함께 갱신된다. */
  onCommandsChanged: () => void
}

/**
 * 그 뷰 대상 미소화 명령 카드 — 행 나열과 행별 취소.
 *
 * 이미 소화된 명령의 취소는 409로 거절되는데, 그때도 목록은 최신화한다 — 화면이 사라진 명령을
 * 계속 들고 있지 않게 한다.
 */
export function ViewCommandsCard({
  animeId,
  viewKey,
  onCommandsChanged,
}: ViewCommandsCardProps) {
  const { data, isPending, isError, refetch } = useQuery(
    viewCommandsQueryOptions(animeId, viewKey),
  )
  const [cancelTarget, setCancelTarget] = useState<ViewCommand | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const cancelMutation = useMutation({
    mutationFn: (variables: { commandId: string; reason: string }) =>
      cancelCommand(variables.commandId, variables.reason),
    // 성공이든 409(이미 소화)든 목록·상세는 최신화한다.
    onSettled: onCommandsChanged,
    onSuccess: () => {
      setCancelTarget(null)
      setNotice(null)
    },
    onError: (error) => {
      setCancelTarget(null)
      setNotice(describeCommandCancelFailure(error))
    },
  })

  if (isPending) {
    return (
      <ReviewCard title={CARD_TITLE}>
        <p className="text-secondary text-[13px]">{REVIEW_MESSAGES.loading}</p>
      </ReviewCard>
    )
  }

  if (isError) {
    return (
      <ReviewCard title={CARD_TITLE}>
        <AreaError
          area={CARD_TITLE}
          onRetry={() => {
            void refetch()
          }}
        />
      </ReviewCard>
    )
  }

  return (
    <ReviewCard title={CARD_TITLE} countLabel={`${data.items.length}건`}>
      {data.items.length === 0 ? (
        <p className="text-secondary text-[13px]">
          {REVIEW_MESSAGES.emptyCommands}
        </p>
      ) : (
        <ul className="flex flex-col gap-2">
          {data.items.map((command) => {
            const label = `${describeCommandType(command.commandType)} · ${command.targetLabel}`
            return (
              <li
                key={command.commandId}
                className="border-border flex items-center gap-2 rounded-[12px] border px-3 py-2"
              >
                <Badge variant="warning" label="소화 대기" />
                <span
                  className="text-primary min-w-0 flex-1 truncate text-[13px]"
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
                  onClick={() => {
                    setNotice(null)
                    setCancelTarget(command)
                  }}
                />
              </li>
            )
          })}
        </ul>
      )}

      {notice && (
        <p role="status" className="text-primary text-[12px]">
          {notice}
        </p>
      )}

      {data.items.length > 0 && (
        <p className="text-brand-coral text-[12px]">
          {formatPendingCommandBlock(data.items.length)}
        </p>
      )}

      {cancelTarget && (
        <CancelReasonModal
          title="명령 취소"
          description="적재된 검수 명령을 회수합니다 — 사유는 필수 입력이며 활동 기록에 남습니다."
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
    </ReviewCard>
  )
}
