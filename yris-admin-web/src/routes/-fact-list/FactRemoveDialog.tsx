import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Button } from '@astryxdesign/core/Button'
import { Dialog, DialogHeader } from '@astryxdesign/core/Dialog'
import { RadioList, RadioListItem } from '@astryxdesign/core/RadioList'
import { TextArea } from '@astryxdesign/core/TextArea'
import { factSubjectAllQueryOptions } from '@/api/fact-list'
import {
  DIALOG_SCROLL_BODY_CLASS,
  DIALOG_SCROLL_FRAME_CLASS,
} from '@/components/dialog-scroll-body'
import { describeBlockType } from '@/components/review/block-types'
import { RADIO_HIT_AREA_CLASS } from '@/components/radio-hit-area'
import type {
  Fact,
  FactPage,
  FactRemovalRequest,
  FactRemovalUnit,
  FactSubject,
} from '@/schemas/fact-list'
import { FactRemoveConfirm } from './FactRemoveConfirm'
import { overlappingCommands } from './fact-command-overlap'
import {
  REMOVAL_UNITS,
  UNIT_LABELS,
  battleRenumberNotice,
  removalRange,
  requiredBlockWarnings,
  unitBlockers,
  unitDescription,
} from './fact-remove-model'
import type { FactCommandFailure } from './messages'
import type { FactSearch } from './search-schema'

const REASON_MAX_LENGTH = 1_000

interface FactRemoveDialogProps {
  animeId: number
  search: FactSearch
  subject: FactSubject
  fact: Fact
  item: { path: string; title: string } | null
  arrayLabel: string | null
  requiredBlockFacts: FactPage['requiredBlockFacts']
  accountId: string | null
  isSubmitting: boolean
  /** 보낸 뒤 실패면 그 실패, 성공이면 null — 창은 실패의 할 일(머물기·1단계로)만 직접 한다. */
  onSubmit: (request: FactRemovalRequest) => Promise<FactCommandFailure | null>
  onClose: () => void
}

/**
 * 지우기 창 — 1단계에서 단위와 사유(필수)를 받고, 2단계에서 경고를 보인 뒤 지운다. 막힌 단위는
 * 끄고 어느 단위로 지우면 되는지 사유로 보인다.
 */
export function FactRemoveDialog({
  animeId,
  search,
  subject,
  fact,
  item,
  arrayLabel,
  requiredBlockFacts,
  accountId,
  isSubmitting,
  onSubmit,
  onClose,
}: FactRemoveDialogProps) {
  const [isBoundBlocked, setIsBoundBlocked] = useState(false)
  const blockers = unitBlockers({ fact, item, arrayLabel })
  if (isBoundBlocked) {
    blockers.item =
      '이 항목을 지우면 사실이 비게 됩니다 — 「이 회차 사실 전체」나 「이 대상 전체」로 지우세요'
  }
  const preferred: FactRemovalUnit = item ? 'item' : 'fact'
  const [unit, setUnit] = useState<FactRemovalUnit>(
    () =>
      [preferred, ...REMOVAL_UNITS].find(
        (candidate) => blockers[candidate] === null,
      ) ?? 'subject',
  )
  const [reason, setReason] = useState('')
  const [reasonError, setReasonError] = useState<string | null>(null)
  const [stage, setStage] = useState<'pick' | 'confirm'>('pick')
  const [failure, setFailure] = useState<string | null>(null)

  // 필터로 일부 회차만 받았으면 대상 전체 삭제의 경고·대신할 명령은 전 회차로 다시 계산한다.
  const needsAllEpisodes =
    stage === 'confirm' &&
    unit === 'subject' &&
    (search.episode !== undefined || search.risk !== undefined)
  const subjectAll = useQuery({
    ...factSubjectAllQueryOptions(animeId, subject.block, subject.subjectKey),
    enabled: needsAllEpisodes,
  })
  const allPage = needsAllEpisodes ? subjectAll.data : undefined
  const allSubject = allPage?.subjects.find(
    (candidate) => candidate.block === subject.block,
  )
  const coveredFacts =
    unit === 'subject' ? (allSubject ?? subject).facts : [fact]
  const blockName = describeBlockType(subject.block)
  const targetLabel = [
    blockName,
    subject.labelEn,
    `${fact.episode}화`,
    item?.title,
  ]
    .filter(Boolean)
    .join(' · ')
  const warnings = [
    ...requiredBlockWarnings(
      unit,
      subject.block,
      coveredFacts,
      allPage?.requiredBlockFacts ?? requiredBlockFacts,
    ),
    ...[battleRenumberNotice(subject.block, unit)].filter(
      (notice) => notice !== null,
    ),
  ]
  const replaced = overlappingCommands(
    coveredFacts.flatMap((covered) =>
      covered.pendingCommands.map((command) => ({ command, fact: covered })),
    ),
    [removalRange(unit, fact, item?.path ?? null)],
  )
  function handleNext() {
    const trimmed = reason.trim()
    if (trimmed.length === 0 || trimmed.length > REASON_MAX_LENGTH) {
      setReasonError(
        trimmed.length === 0
          ? '지우는 사유를 입력해야 합니다'
          : `사유는 ${REASON_MAX_LENGTH.toLocaleString()}자까지 입력할 수 있습니다`,
      )
      return
    }
    setFailure(null)
    setStage('confirm')
  }

  async function handleConfirm() {
    const request: FactRemovalRequest = {
      unit,
      fact: {
        episode: fact.episode,
        block: subject.block,
        foldKey: fact.foldKey,
        ordinal: fact.ordinal,
      },
      ...(unit === 'item' && item
        ? { itemPath: item.path, itemDigest: fact.itemDigests[item.path] }
        : {}),
      reason: reason.trim(),
    }
    const result = await onSubmit(request)
    if (result === null) return
    setFailure(result.message)
    if (result.effect === 'back') {
      setIsBoundBlocked(true)
      setUnit('fact')
      setStage('pick')
    }
  }

  return (
    <Dialog
      isOpen
      width={560}
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader title={`사실 지우기 · ${targetLabel}`} />
      {stage === 'confirm' ? (
        <FactRemoveConfirm
          unitLabel={UNIT_LABELS[unit]}
          targetLabel={targetLabel}
          reason={reason.trim()}
          warnings={warnings}
          replaced={replaced}
          accountId={accountId}
          isPreparing={needsAllEpisodes && subjectAll.isPending}
          prepareFailed={needsAllEpisodes && subjectAll.isError}
          failure={failure}
          isSubmitting={isSubmitting}
          onBack={() => setStage('pick')}
          onConfirm={() => {
            void handleConfirm()
          }}
        />
      ) : (
        <FactRemovePick
          targetLabel={targetLabel}
          episode={fact.episode}
          unit={unit}
          blockers={blockers}
          reason={reason}
          reasonError={reasonError}
          failure={failure}
          onUnitChange={setUnit}
          onReasonChange={(next) => {
            setReason(next)
            setReasonError(null)
          }}
          onNext={handleNext}
          onClose={onClose}
        />
      )}
    </Dialog>
  )
}

interface FactRemovePickProps {
  targetLabel: string
  episode: number
  unit: FactRemovalUnit
  blockers: Record<FactRemovalUnit, string | null>
  reason: string
  reasonError: string | null
  failure: string | null
  onUnitChange: (unit: FactRemovalUnit) => void
  onReasonChange: (reason: string) => void
  onNext: () => void
  onClose: () => void
}

/** 지우기 1단계 — 단위 고르기(막힌 단위는 끄고 사유를 적는다)와 사유(필수). */
function FactRemovePick({
  targetLabel,
  episode,
  unit,
  blockers,
  reason,
  reasonError,
  failure,
  onUnitChange,
  onReasonChange,
  onNext,
  onClose,
}: FactRemovePickProps) {
  const blockedNotes = REMOVAL_UNITS.flatMap((candidate) =>
    blockers[candidate] === null
      ? []
      : [`${UNIT_LABELS[candidate]} — ${blockers[candidate]}`],
  )

  return (
    <div className={DIALOG_SCROLL_FRAME_CLASS}>
      <div className={DIALOG_SCROLL_BODY_CLASS}>
        <p className="bg-muted text-primary rounded-[8px] px-3 py-2 text-[12.5px]">
          {targetLabel}
        </p>
        <RadioList
          label="지울 단위"
          value={unit}
          onChange={(next) => onUnitChange(next as FactRemovalUnit)}
        >
          {REMOVAL_UNITS.map((candidate) => (
            <RadioListItem
              key={candidate}
              value={candidate}
              label={UNIT_LABELS[candidate]}
              description={unitDescription(candidate, episode)}
              isDisabled={blockers[candidate] !== null}
              className={RADIO_HIT_AREA_CLASS}
            />
          ))}
        </RadioList>
        {blockedNotes.map((note) => (
          <p key={note} className="text-secondary text-[12px]">
            {note}
          </p>
        ))}
        {failure && (
          <p role="alert" className="text-error text-[12.5px] font-bold">
            {failure}
          </p>
        )}
        <TextArea
          label="사유 (필수)"
          value={reason}
          rows={2}
          status={
            reasonError ? { type: 'error', message: reasonError } : undefined
          }
          onChange={onReasonChange}
        />
      </div>
      <div className="flex justify-end gap-2">
        <Button variant="secondary" label="닫기" onClick={onClose} />
        <Button
          variant="primary"
          label="삭제 확인"
          isDisabled={blockers[unit] !== null}
          onClick={onNext}
        />
      </div>
    </div>
  )
}
