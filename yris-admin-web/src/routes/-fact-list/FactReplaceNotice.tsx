import { describePendingUnit } from '@/components/command-row-labels'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { FactPendingCommand } from '@/schemas/fact-list'
import { describeActor } from './PendingMarkers'

interface FactReplaceNoticeProps {
  commands: readonly FactPendingCommand[]
  accountId: string | null
}

/**
 * 대신할 명령 — 저장(삭제)하면 서버가 거두고 새 명령으로 대신할 대기 명령. 입력이 바뀔 때마다
 * 다시 계산한다. 다른 어드민의 명령은 누구 것을 대신하는지 강조한다. 대기 행에 지문이 없어
 * 경로로 본 예상이고, 저장 뒤 응답이 정답이다.
 */
export function FactReplaceNotice({
  commands,
  accountId,
}: FactReplaceNoticeProps) {
  if (commands.length === 0) return null

  return (
    <div role="status" className="flex flex-col gap-1 text-[12.5px]">
      <p className="text-secondary">대신할 명령 {commands.length}건</p>
      <ul className="flex flex-col gap-1">
        {commands.map((command) => {
          const isMine =
            command.actorName !== null && command.actorName === accountId
          const unit = describePendingUnit(
            command.scope,
            command.action,
            command.factPath,
          )
          return (
            <li key={command.commandId} className="text-primary">
              {`${unit} · ${describeActor(command.actorName, accountId)} · ${formatShortTimestamp(command.createdAt)}`}
              {!isMine && (
                <b className="text-brand-coral">
                  {' '}
                  — {command.actorName ?? '행위자 미상'}의 명령을 대신합니다
                </b>
              )}
            </li>
          )
        })}
      </ul>
    </div>
  )
}
