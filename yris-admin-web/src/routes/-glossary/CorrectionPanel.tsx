import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { correctGlossaryDisplay, withdrawGlossaryEntry } from '@/api/glossary'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { GlossaryEntry } from '@/schemas/glossary'
import {
  DANGER_BUTTON,
  OUTLINE_BUTTON,
  SOLID_BUTTON,
  TEXT_INPUT,
} from './controls'
import {
  GLOSSARY_MESSAGES,
  describeMatchStage,
  describeWriteFailure,
  formatSupersededList,
} from './messages'
import { useGlossaryRefresh } from './use-glossary-refresh'

interface CorrectionPanelProps {
  animeId: string
  entry: GlossaryEntry
  onClose: () => void
}

/**
 * 교정 패널 — 한 행의 교정과 철회를 함께 연다.
 *
 * **교정 재료를 위한 조회가 따로 없다.** 현재 표기·매칭 단계·이전 표기 목록이 목록 응답에 이미
 * 실려 있어(FR-6), 패널을 열 때 네트워크가 돌지 않는다.
 *
 * 철회를 같은 자리에 두되 갈래는 나눈다 — 표기가 틀렸으면 교정이고 등재 자체가 잘못이면
 * 철회다. 되돌리기 어려운 조작이라 확인을 한 번 거친다.
 */
export function CorrectionPanel({
  animeId,
  entry,
  onClose,
}: CorrectionPanelProps) {
  const confirm = useConfirm()
  const refresh = useGlossaryRefresh(animeId)
  const [displayKo, setDisplayKo] = useState(entry.displayKo ?? '')
  const [reason, setReason] = useState('')
  const [notice, setNotice] = useState<string | null>(null)

  const correct = useMutation({
    mutationFn: (value: string) =>
      correctGlossaryDisplay(animeId, entry.entityId, value),
    onSuccess: () => {
      setNotice(GLOSSARY_MESSAGES.correctionQueued)
      refresh()
    },
    onError: (error) => {
      if (describeWriteFailure(error).stale) refresh()
    },
  })

  const withdraw = useMutation({
    mutationFn: (value: string) =>
      withdrawGlossaryEntry(animeId, entry.entityId, value),
    onSuccess: () => {
      setNotice(GLOSSARY_MESSAGES.entryWithdrawn)
      refresh()
    },
    onError: (error) => {
      if (describeWriteFailure(error).stale) refresh()
    },
  })

  const failure = correct.error
    ? describeWriteFailure(correct.error)
    : withdraw.error
      ? describeWriteFailure(withdraw.error)
      : null
  const isBlank = displayKo.trim() === ''

  async function handleWithdraw() {
    const answer = await confirm({
      title: `「${entry.surfaceEn}」 등재를 철회할까요?`,
      description:
        '목록에서 사라지지 않고 철회 표시가 붙습니다. 되살리는 수단은 재등재(표기 교정)뿐입니다.',
      destructive: true,
    })
    if (answer) withdraw.mutate(reason)
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-end gap-3">
        <label className="flex flex-col gap-1 text-[12px]">
          <span className="text-secondary">한국어 표기</span>
          <input
            className={`${TEXT_INPUT} w-[240px]`}
            value={displayKo}
            onChange={(event) => setDisplayKo(event.target.value)}
          />
        </label>
        <button
          type="button"
          className={SOLID_BUTTON}
          disabled={isBlank || correct.isPending}
          onClick={() => correct.mutate(displayKo)}
        >
          저장
        </button>
        <button type="button" className={OUTLINE_BUTTON} onClick={onClose}>
          취소
        </button>
      </div>

      {/* 교정 재료 셋 — 무엇을 무엇으로 바꾸는지 보면서 값을 넣는다(US-2.2). */}
      <p className="text-secondary text-[12px]">
        현재 표기 「{entry.displayKo ?? '미확보'}」 · 매칭 단계{' '}
        {describeMatchStage(entry.matchStage)} ·{' '}
        {formatSupersededList(entry.supersededDisplayKo)}
      </p>

      {isBlank && (
        <p className="text-secondary text-[11.5px]">
          {GLOSSARY_MESSAGES.blankDisplay}
        </p>
      )}

      {!entry.isWithdrawn && (
        <div className="border-border flex flex-wrap items-end gap-3 border-t pt-4">
          <label className="flex flex-col gap-1 text-[12px]">
            <span className="text-secondary">철회 사유</span>
            <input
              className={`${TEXT_INPUT} w-[300px]`}
              value={reason}
              onChange={(event) => setReason(event.target.value)}
            />
          </label>
          <button
            type="button"
            className={DANGER_BUTTON}
            disabled={reason.trim() === '' || withdraw.isPending}
            onClick={() => void handleWithdraw()}
          >
            등재 철회
          </button>
          {reason.trim() === '' && (
            <p className="text-secondary text-[11.5px]">
              {GLOSSARY_MESSAGES.reasonRequired}
            </p>
          )}
        </div>
      )}

      {notice && (
        <p role="status" className="text-primary text-[12px] font-bold">
          {notice}
        </p>
      )}

      {failure && (
        <p
          role="alert"
          className="text-brand-coral flex items-center gap-3 text-[12px]"
        >
          {failure.message}
          {failure.retryable && (
            <button
              type="button"
              className={OUTLINE_BUTTON}
              onClick={() =>
                correct.error
                  ? correct.mutate(displayKo)
                  : withdraw.mutate(reason)
              }
            >
              {GLOSSARY_MESSAGES.retry}
            </button>
          )}
        </p>
      )}
    </div>
  )
}
