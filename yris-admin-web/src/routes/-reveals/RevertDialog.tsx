import { useState } from 'react'
import { Button } from '@astryxdesign/core/Button'
import { Dialog, DialogHeader } from '@astryxdesign/core/Dialog'
import { useQueryClient } from '@tanstack/react-query'
import { revealGroupQueryOptions } from '@/api/name-reveals'
import type { RevealGroupSummary } from '@/schemas/name-reveals'
import { groupTitle } from './RevealRow'
import type { RowNotice } from './RevealTable'
import { TEXT_INPUT } from './controls'
import { buildRevertRows, reasonProblem } from './editor-model'
import { REVEAL_MESSAGES } from './messages'
import {
  classifyWriteFailure,
  useRevealRefresh,
  useRevealRevert,
} from './use-reveal-commands'

interface RevertDialogProps {
  animeId: number
  group: RevealGroupSummary
  onClose: () => void
  /** 이미 자동값이거나 그사이 바뀌었다 — 대화상자를 닫고 그 줄 자리에 안내를 남긴다. */
  onRejected: (notice: RowNotice) => void
}

/**
 * 자동값으로 되돌리기 — 사유를 받는 전용 대화상자다(확인 창은 입력을 받지 못한다).
 *
 * 확인하면 상세를 지금 읽어 고정 줄 전부를 되돌린다. 고정 줄이 이미 없으면 보내지 않고 「이미
 * 자동값입니다」로 끝낸다.
 */
export function RevertDialog({
  animeId,
  group,
  onClose,
  onRejected,
}: RevertDialogProps) {
  const queryClient = useQueryClient()
  const revert = useRevealRevert(animeId)
  const refresh = useRevealRefresh(animeId)
  const [reason, setReason] = useState('')
  const [isReading, setIsReading] = useState(false)
  const [failed, setFailed] = useState(false)
  const problem = reasonProblem(reason)
  const isBusy = isReading || revert.isPending

  function reject(message: string) {
    refresh()
    onRejected({ groupRef: group.groupRef, message })
  }

  async function handleConfirm() {
    setFailed(false)
    setIsReading(true)
    let detail
    try {
      detail = await queryClient.fetchQuery(
        revealGroupQueryOptions(animeId, group.groupRef),
      )
    } catch (error) {
      if (classifyWriteFailure(error).kind === 'gone') {
        reject(REVEAL_MESSAGES.groupGone)
      } else {
        setFailed(true)
      }
      return
    } finally {
      setIsReading(false)
    }
    const rows = buildRevertRows(detail.rows)
    if (!rows.some((row) => row.revert)) {
      reject(REVEAL_MESSAGES.alreadyAuto)
      return
    }
    revert.mutate(
      { groupRef: group.groupRef, rows, reason },
      {
        onSuccess: () => {
          refresh()
          onClose()
        },
        onError: (error) => {
          const failure = classifyWriteFailure(error)
          if (failure.kind === 'notPinned') reject(REVEAL_MESSAGES.alreadyAuto)
          else if (failure.kind === 'conflict')
            reject(REVEAL_MESSAGES.revertConflict)
          else if (failure.kind === 'gone') reject(REVEAL_MESSAGES.groupGone)
          else setFailed(true)
        },
      },
    )
  }

  return (
    <Dialog
      isOpen
      width={480}
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen && !isBusy) onClose()
      }}
    >
      <DialogHeader title={REVEAL_MESSAGES.revertTitle} />
      <div className="flex flex-col gap-3 px-6 pb-6">
        <p className="text-primary text-[13px] font-bold">
          {groupTitle(group)}
        </p>
        <p className="text-secondary text-[13px]">
          {REVEAL_MESSAGES.revertBody}
        </p>
        <label className="flex flex-col gap-1 text-[13px]">
          <span className="text-primary font-bold">
            {REVEAL_MESSAGES.reasonLabel}
          </span>
          <input
            type="text"
            className={TEXT_INPUT}
            placeholder={REVEAL_MESSAGES.reasonPlaceholder}
            value={reason}
            disabled={isBusy}
            onChange={(event) => setReason(event.target.value)}
          />
        </label>
        {problem === 'tooLong' && (
          <p className="text-brand-coral text-[12px]">
            {REVEAL_MESSAGES.reasonTooLong}
          </p>
        )}
        {failed && (
          <p role="alert" className="text-error text-[12.5px] font-bold">
            {REVEAL_MESSAGES.revertFailed}
          </p>
        )}
        <div className="flex justify-end gap-2">
          <Button
            variant="secondary"
            label={REVEAL_MESSAGES.cancel}
            isDisabled={isBusy}
            onClick={onClose}
          />
          <Button
            variant="primary"
            label={REVEAL_MESSAGES.revertConfirm}
            isDisabled={problem !== null}
            isLoading={isBusy}
            onClick={() => {
              void handleConfirm()
            }}
          />
        </div>
      </div>
    </Dialog>
  )
}
