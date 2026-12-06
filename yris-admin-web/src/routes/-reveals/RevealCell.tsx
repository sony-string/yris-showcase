import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { RevealGroupSummary } from '@/schemas/name-reveals'
import { CORAL_CHIP, TEXT_BUTTON } from './controls'
import {
  REVEAL_MESSAGES,
  formatEpisode,
  formatHumanEdit,
  formatRecheck,
} from './messages'

/** 공개 회차 칸 — 대표값과 표기마다 다름·직접 고침·다시 확인 표시. */
export function RevealCell({
  group,
  title,
  onRevert,
}: {
  group: RevealGroupSummary
  title: string
  onRevert: (group: RevealGroupSummary) => void
}) {
  return (
    <div className="flex flex-col items-start gap-1">
      {group.revealStart === null ? (
        <span className={CORAL_CHIP}>{REVEAL_MESSAGES.untilEnd}</span>
      ) : (
        <span className="text-brand-coral text-[14px] font-bold">
          {formatEpisode(group.revealStart)}
        </span>
      )}
      {!group.revealUniform && (
        <span className="border-brand-coral text-brand-coral rounded-full border px-[8px] text-[11px] font-bold">
          {REVEAL_MESSAGES.notUniform}
        </span>
      )}
      {group.pinned && (
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-secondary text-[11.5px]">
            {formatHumanEdit(
              group.lastHumanActor,
              group.lastHumanAt === null
                ? ''
                : formatShortTimestamp(group.lastHumanAt),
            )}
          </span>
          <button
            type="button"
            className={TEXT_BUTTON}
            aria-label={`${title} 자동값으로 되돌리기`}
            onClick={() => onRevert(group)}
          >
            {REVEAL_MESSAGES.revertAuto}
          </button>
        </div>
      )}
      {group.recheckNote && (
        <p className="text-warning text-[11.5px] font-bold">
          {formatRecheck(
            group.recheckNote.surfaces,
            group.recheckNote.releasedRevealStart,
          )}
        </p>
      )}
    </div>
  )
}
