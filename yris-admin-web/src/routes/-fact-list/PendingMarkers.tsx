import { Badge } from '@astryxdesign/core/Badge'
import { Button } from '@astryxdesign/core/Button'
import {
  describeDigestFailure,
  describePendingUnit,
} from '@/components/command-row-labels'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { FactPendingCommand } from '@/schemas/fact-list'
import { FACT_LIST_MESSAGES } from './messages'

interface PendingMarkersProps {
  commands: readonly FactPendingCommand[]
  /** 세션 계정 — 행위자가 같으면 「내 명령」. */
  accountId: string | null
  /** 취소 단추 이름 — 단위 이름표 뒤에 붙일 「{회차}화 {대상} · {항목 제목}」. */
  targetOf: (command: FactPendingCommand) => string
  onCancel: (command: FactPendingCommand, label: string) => void
}

/** 행위자 — 세션 계정과 같으면 「내 명령」. */
export function describeActor(
  actorName: string | null,
  accountId: string | null,
) {
  if (actorName !== null && actorName === accountId) {
    return FACT_LIST_MESSAGES.mine
  }
  return actorName ?? '행위자 미상'
}

/**
 * 대기 원천 사실 명령 표시 — 단위·행위자·시각과 취소. 소화 실패 기록이 있으면 취소가 필요하다고
 * 알린다(그 명령은 다음 실행에서도 다시 실패한다).
 */
export function PendingMarkers({
  commands,
  accountId,
  targetOf,
  onCancel,
}: PendingMarkersProps) {
  if (commands.length === 0) return null

  return (
    <ul aria-label="대기 명령" className="flex flex-col gap-1.5">
      {commands.map((command) => {
        const unit = describePendingUnit(
          command.scope,
          command.action,
          command.factPath,
        )
        const label = `${unit} ${targetOf(command)}`
        return (
          <li
            key={command.commandId}
            className="bg-muted flex flex-wrap items-center gap-2 rounded-[8px] px-3 py-1.5 text-[12.5px]"
          >
            <Badge variant="warning" label={unit} />
            <span className="text-primary">
              {describeActor(command.actorName, accountId)}
            </span>
            <span className="text-secondary">
              {formatShortTimestamp(command.createdAt)}
            </span>
            {command.digestFailure && (
              <>
                <Badge
                  variant="error"
                  label={FACT_LIST_MESSAGES.digestFailed}
                />
                <span className="text-error">
                  {describeDigestFailure(command.digestFailure.kind)}
                  {command.digestFailure.failedAt &&
                    ` · ${formatShortTimestamp(command.digestFailure.failedAt)}`}
                </span>
              </>
            )}
            <Button
              variant="secondary"
              size="sm"
              label="취소"
              aria-label={`${label} 명령 취소`}
              onClick={() => onCancel(command, label)}
            />
          </li>
        )
      })}
    </ul>
  )
}
