import { useMutation } from '@tanstack/react-query'
import { cancelGlossaryCorrection } from '@/api/glossary'
import type { GlossaryEntry } from '@/schemas/glossary'
import { CorrectionPanel } from './CorrectionPanel'
import { OUTLINE_BUTTON } from './controls'
import { isReviewRequired } from './filters'
import {
  GLOSSARY_MESSAGES,
  describeProvenance,
  describeReviewReasons,
  describeWriteFailure,
  formatFirstAppearance,
  formatPendingCorrection,
  formatWithdrawStamp,
} from './messages'
import { useGlossaryRefresh } from './use-glossary-refresh'

interface GlossaryRowProps {
  animeId: string
  entry: GlossaryEntry
  isOpen: boolean
  onToggle: (entityId: string | null) => void
}

/**
 * 등재 한 줄 — 상태 칸이 이 행에서 할 일을 말한다.
 *
 * 소화 대기 행에서는 교정 입력을 잠근다. 같은 등재에 명령을 두 번 쌓으면 앞서 적재한 값이 어느
 * 것인지 어드민이 알 수 없게 되고, 서버도 그 재적재를 거절한다(SC-2).
 *
 * 철회분은 목록에서 사라지지 않는다 — 되살리는 수단이 재등재(표기 교정)뿐이라는 것을 그 행에
 * 적는다.
 */
export function GlossaryRow({
  animeId,
  entry,
  isOpen,
  onToggle,
}: GlossaryRowProps) {
  const refresh = useGlossaryRefresh(animeId)
  const cancel = useMutation({
    mutationFn: () => cancelGlossaryCorrection(animeId, entry.entityId),
    onSuccess: refresh,
    onError: (error) => {
      if (describeWriteFailure(error).stale) refresh()
    },
  })
  const cancelFailure = cancel.error ? describeWriteFailure(cancel.error) : null

  return (
    <>
      <tr className="border-border border-t align-top">
        <td className="text-primary py-[13px] pr-[14px] pl-[22px] text-[13px] font-bold">
          {entry.surfaceEn}
        </td>
        <td className="py-[13px] pr-[14px] text-[13px]">
          {entry.displayKo === null || entry.displayKo.trim() === '' ? (
            <span className="text-secondary">
              {GLOSSARY_MESSAGES.displayMissing}
            </span>
          ) : (
            <span className="text-primary">{entry.displayKo}</span>
          )}
        </td>
        <td className="text-secondary py-[13px] pr-[14px] text-[12px]">
          {entry.isPerson ? '인물' : '용어'}
        </td>
        <td className="text-secondary py-[13px] pr-[14px] text-[12px]">
          {describeProvenance(entry)}
        </td>
        <td className="text-primary py-[13px] pr-[14px] text-[13px] font-bold">
          {entry.exposureCount}
        </td>
        <td className="text-secondary py-[13px] pr-[14px] text-[12px]">
          {formatFirstAppearance(entry.firstAppearanceOrdinal)}
        </td>
        <td className="py-[13px] pr-[14px] text-[12px]">
          <RowState entry={entry} />
        </td>
        <td className="py-[13px] pr-[22px] text-right">
          <div className="flex flex-col items-end gap-2">
            <button
              type="button"
              className={OUTLINE_BUTTON}
              disabled={entry.correctionPending}
              onClick={() => onToggle(isOpen ? null : entry.entityId)}
            >
              {entry.isWithdrawn ? '재등재(표기 교정)' : '교정'}
            </button>
            {entry.correctionPending && (
              <button
                type="button"
                className={OUTLINE_BUTTON}
                disabled={cancel.isPending}
                onClick={() => cancel.mutate()}
              >
                명령 회수
              </button>
            )}
            {cancelFailure && (
              <p role="alert" className="text-brand-coral text-[11.5px]">
                {cancelFailure.message}
              </p>
            )}
          </div>
        </td>
      </tr>

      {isOpen && (
        <tr className="border-border bg-muted border-t">
          <td colSpan={8} className="px-[22px] py-4">
            <CorrectionPanel
              animeId={animeId}
              entry={entry}
              onClose={() => onToggle(null)}
            />
          </td>
        </tr>
      )}
    </>
  )
}

/** 상태 칸 — 검수 필요는 **사유를 갈라** 보이고 두 사유가 공존하면 둘 다 보인다(SD-8). */
function RowState({ entry }: { entry: GlossaryEntry }) {
  const reasons = describeReviewReasons(entry)

  return (
    <div className="flex flex-col gap-1">
      {entry.isWithdrawn && (
        <>
          <span className="text-brand-coral font-bold">철회됨</span>
          <span className="text-secondary text-[11.5px]">
            {formatWithdrawStamp(entry)}
          </span>
          <span className="text-secondary text-[11.5px]">
            되살리는 수단은 재등재(표기 교정)뿐입니다
          </span>
        </>
      )}
      {entry.correctionPending && (
        <>
          <span className="text-primary font-bold">소화 대기</span>
          <span className="text-secondary text-[11.5px]">
            {formatPendingCorrection(entry)}
          </span>
        </>
      )}
      {isReviewRequired(entry) && (
        <>
          <span className="text-brand-coral font-bold">검수 필요</span>
          {reasons.map((reason) => (
            <span key={reason} className="text-secondary text-[11.5px]">
              사유 — {reason}
            </span>
          ))}
          {entry.canonConflict !== null && (
            <span className="text-secondary text-[11.5px]">
              {GLOSSARY_MESSAGES.canonConflictHint}
            </span>
          )}
        </>
      )}
      {!entry.isWithdrawn &&
        !entry.correctionPending &&
        !isReviewRequired(entry) && (
          <span className="text-secondary">확인 불요</span>
        )}
    </div>
  )
}
