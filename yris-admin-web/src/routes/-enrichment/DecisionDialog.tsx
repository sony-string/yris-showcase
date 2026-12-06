import { useState } from 'react'
import type { FormEvent } from 'react'
import { Button, Dialog, DialogHeader, TextArea } from '@astryxdesign/core'
import { blockLabel } from '@/lib/block-labels'
import type { EnrichmentCandidate } from '@/schemas/enrichment'
import { ENRICHMENT_MESSAGES } from './messages'

/** 판정 다이얼로그 셋 — 승격·반려는 적재, 회수는 취소다. */
export type DecisionKind = 'promote' | 'reject' | 'withdraw'

interface DecisionDialogProps {
  kind: DecisionKind
  candidate: EnrichmentCandidate
  /** 앞선 시도의 사유 — 거부된 뒤 다시 열어도 입력을 지우지 않는다(FR-8 · US-2.4). */
  initialReason: string
  isSubmitting: boolean
  /** 본문 검증이 거부한 사유 — 다이얼로그를 닫지 않고 입력칸 옆에 붙는다(SPEC §3). */
  submitError: string | null
  onSubmit: (reason: string) => void
  onClose: () => void
}

const DIALOG_TEXT: Record<
  DecisionKind,
  { title: string; submit: string; reasonLabel: string; isRequired: boolean }
> = {
  promote: {
    title: ENRICHMENT_MESSAGES.promoteDialogTitle,
    submit: ENRICHMENT_MESSAGES.promoteSubmit,
    reasonLabel: ENRICHMENT_MESSAGES.promoteReasonLabel,
    isRequired: false,
  },
  reject: {
    title: ENRICHMENT_MESSAGES.rejectDialogTitle,
    submit: ENRICHMENT_MESSAGES.rejectSubmit,
    reasonLabel: ENRICHMENT_MESSAGES.rejectReasonLabel,
    isRequired: true,
  },
  withdraw: {
    title: ENRICHMENT_MESSAGES.withdrawDialogTitle,
    submit: ENRICHMENT_MESSAGES.withdrawSubmit,
    reasonLabel: ENRICHMENT_MESSAGES.withdrawReasonLabel,
    isRequired: false,
  },
}

/** 후보 요약 — 어느 후보를 판정하는지가 창 안에서도 읽혀야 한다. */
function summarize(candidate: EnrichmentCandidate) {
  const firstLine =
    candidate.candidateContent === ''
      ? ENRICHMENT_MESSAGES.brokenContent
      : candidate.candidateContent.split('\n')[0]
  return `${candidate.episodeN}화 · ${blockLabel(candidate.blockType)} · ${firstLine}`
}

/**
 * 판정 관문 — 승격·반려·회수 셋 다 이 창을 거친다(SPEC §3).
 *
 * **사유 칸이 셋 다 같은 모양인데 반려만 관문이다**(SD-8의 대가). 그래서 라벨 옆 「선택」/「필수」
 * 표시와 안내 문구로 그 차이를 눈에 보이게 한다 — 표시가 없으면 어드민이 반려에서도 비우고 눌러 본다.
 *
 * 사유는 보내기 전에 앞뒤 공백을 걷는다 — 서버도 같은 규칙이지만 화면이 먼저 접어야 「공백만 넣고
 * 반려」가 400을 왕복하지 않는다.
 */
export function DecisionDialog({
  kind,
  candidate,
  initialReason,
  isSubmitting,
  submitError,
  onSubmit,
  onClose,
}: DecisionDialogProps) {
  const [reason, setReason] = useState(initialReason)
  const [gateError, setGateError] = useState<string | null>(null)
  const text = DIALOG_TEXT[kind]

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmed = reason.trim()

    // 반려만 관문이다 — 비었거나 공백뿐이면 요청을 보내지 않는다(SD-3 · 케이스 16).
    if (text.isRequired && trimmed === '') {
      setGateError(ENRICHMENT_MESSAGES.invalidRequest)
      return
    }
    setGateError(null)
    onSubmit(trimmed)
  }

  const error = gateError ?? submitError

  return (
    <Dialog
      isOpen
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 어느 쪽이든 취소다.
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader title={text.title} />

      <form onSubmit={handleSubmit} className="flex flex-col gap-4">
        <p className="text-secondary text-[13px]">{summarize(candidate)}</p>
        {kind === 'withdraw' && (
          <p className="text-secondary text-[12.5px]">
            {ENRICHMENT_MESSAGES.withdrawNotice}
          </p>
        )}

        <TextArea
          label={`${text.reasonLabel} (${
            text.isRequired
              ? ENRICHMENT_MESSAGES.requiredReason
              : ENRICHMENT_MESSAGES.optionalReason
          })`}
          description={
            text.isRequired
              ? ENRICHMENT_MESSAGES.requiredReasonHint
              : ENRICHMENT_MESSAGES.optionalReasonHint
          }
          value={reason}
          onChange={(value) => {
            setReason(value)
            setGateError(null)
          }}
          rows={4}
          isRequired={text.isRequired}
          isOptional={!text.isRequired}
          status={error ? { type: 'error', message: error } : undefined}
        />

        <div className="flex justify-end gap-2">
          {/* Astryx Button은 `label`이 필수다 — 접근 가능 이름을 children에 맡기지 않는다. */}
          <Button
            variant="secondary"
            label={ENRICHMENT_MESSAGES.dialogClose}
            onClick={onClose}
          />
          <Button
            type="submit"
            variant="primary"
            label={text.submit}
            isLoading={isSubmitting}
          />
        </div>
      </form>
    </Dialog>
  )
}
