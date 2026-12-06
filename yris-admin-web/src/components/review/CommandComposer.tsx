import { useState } from 'react'
import type { FormEvent } from 'react'
import {
  Button,
  Dialog,
  DialogHeader,
  RadioList,
  RadioListItem,
  TextArea,
  TextInput,
} from '@astryxdesign/core'
import type { CommandEnqueueRequest } from '@/api/review'
import {
  DIALOG_SCROLL_BODY_CLASS,
  DIALOG_SCROLL_FRAME_CLASS,
} from '@/components/dialog-scroll-body'
import { REVIEW_MESSAGES } from './messages'
import { RADIO_HIT_AREA_CLASS } from '@/components/radio-hit-area'

/** 이 화면이 적재하는 명령 3종. 나머지 유형은 각자의 탭이 적재한다. */
const COMMAND_TYPES = [
  {
    value: 'block_regen',
    label: '블록 재생성',
    description:
      '블록을 다시 만든다 — 무엇이 틀렸고 어떻게 바뀌어야 하는지 수리 지침이 필요하다',
  },
  {
    value: 'retranslate',
    label: '재번역',
    description:
      '번역만 다시 한다 — 표기·어투·오역 중 무엇을 어떻게 고칠지 수리 지침이 필요하다',
  },
  {
    value: 'delta_correct',
    label: '값 교정',
    description: '프리뷰에서 고칠 카드를 먼저 지목한다',
  },
]

const TYPES_WITH_INSTRUCTION = ['block_regen', 'retranslate']

interface CommandComposerProps {
  viewKey: string
  initialCommandType: string
  isSubmitting: boolean
  onSubmit: (request: CommandEnqueueRequest) => void
  /** 값 교정을 고르면 폼을 닫고 프리뷰 지목 모드로 넘긴다 — 카드 지목이 선행한다. */
  onRequestCardPick: () => void
  /** 값 교정을 열 수 없는 이유 — 있으면 유형 선택지에서 값 교정을 빼고 그 문면을 안내한다. */
  correctionDisabledReason?: string | null
  /** 재번역을 열 수 없는 이유 — 있으면 유형 선택지에서 재번역을 뺀다(원어 뷰). */
  retranslateDisabledReason?: string | null
  onClose: () => void
}

/**
 * 명령 적재 폼 — 블록 재생성·재번역의 유형 택일·사유 필수·수리 지침.
 *
 * 값 교정은 여기서 끝나지 않는다. 유형으로 고르는 순간 폼이 닫히고 프리뷰가 지목 모드로 서서,
 * 고칠 카드를 고른 뒤에 값 교정 전용 폼이 열린다.
 */
export function CommandComposer({
  viewKey,
  initialCommandType,
  isSubmitting,
  onSubmit,
  onRequestCardPick,
  correctionDisabledReason = null,
  retranslateDisabledReason = null,
  onClose,
}: CommandComposerProps) {
  const commandTypes = COMMAND_TYPES.filter(
    (type) =>
      !(correctionDisabledReason !== null && type.value === 'delta_correct') &&
      !(retranslateDisabledReason !== null && type.value === 'retranslate'),
  )
  const [commandType, setCommandType] = useState(initialCommandType)
  const [reason, setReason] = useState('')
  const [instruction, setInstruction] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [instructionError, setInstructionError] = useState<string | null>(null)
  const needsInstruction = TYPES_WITH_INSTRUCTION.includes(commandType)

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmedReason = reason.trim()
    const trimmedInstruction = instruction.trim()

    // 지침 없는 재생성은 개선 신호 없는 재추첨이라 대개 같은 산출을 새 판으로 쌓을 뿐이다 — 재생성형은 지침이 필수다.
    if (needsInstruction && trimmedInstruction.length === 0) {
      setInstructionError('수리 지침을 입력해야 합니다')
    }
    if (trimmedReason.length === 0) {
      setError('사유를 입력해야 합니다')
    }
    if (
      (needsInstruction && trimmedInstruction.length === 0) ||
      trimmedReason.length === 0
    ) {
      return
    }

    onSubmit({
      commandType,
      targetKey: { viewKey },
      reason: trimmedReason,
      ...(needsInstruction ? { instruction: trimmedInstruction } : {}),
    })
  }

  return (
    <Dialog
      isOpen
      width={560}
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 어느 쪽이든 취소다.
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader title="명령 적재" />

      <form onSubmit={handleSubmit} className={DIALOG_SCROLL_FRAME_CLASS}>
        <div
          role="group"
          aria-label="명령 입력"
          className={DIALOG_SCROLL_BODY_CLASS}
        >
          <RadioList
            label="명령 유형"
            value={commandType}
            onChange={(next) =>
              next === 'delta_correct'
                ? onRequestCardPick()
                : setCommandType(next)
            }
          >
            {commandTypes.map((type) => (
              <RadioListItem
                key={type.value}
                value={type.value}
                label={type.label}
                description={type.description}
                className={RADIO_HIT_AREA_CLASS}
              />
            ))}
          </RadioList>
          {retranslateDisabledReason && (
            <p className="text-secondary text-[12px]">
              {retranslateDisabledReason}
            </p>
          )}
          {correctionDisabledReason && (
            <p className="text-secondary text-[12px]">
              {correctionDisabledReason}
            </p>
          )}

          {commandType === 'block_regen' && (
            <p className="bg-muted text-secondary rounded-[8px] px-3 py-2 text-[12px]">
              {REVIEW_MESSAGES.regenCannotRemoveCards}
            </p>
          )}
          {needsInstruction && (
            <>
              {/* Astryx의 isRequired는 영문 "Required"를 라벨에 붙인다 — 라벨 문구로 필수를 밝힌다. */}
              <TextArea
                label="수리 지침 (필수)"
                placeholder="무엇이 틀렸고 어떻게 바뀌어야 하는지"
                value={instruction}
                rows={3}
                onChange={(next) => {
                  setInstruction(next)
                  setInstructionError(null)
                }}
              />
              {instructionError && (
                <p role="alert" className="text-brand-coral text-[12px]">
                  {instructionError}
                </p>
              )}
            </>
          )}

          {/* Astryx의 isRequired는 영문 "Required"를 라벨에 붙인다 — 라벨 문구로 필수를 밝힌다. */}
          <TextInput
            label="사유 (필수)"
            value={reason}
            onChange={(value) => {
              setReason(value)
              setError(null)
            }}
            status={error ? { type: 'error', message: error } : undefined}
          />
        </div>

        <div className="flex justify-end gap-2">
          {/* Astryx Button은 `label`이 필수다 — 접근 가능 이름을 children에 맡기지 않는다. */}
          <Button variant="secondary" label="닫기" onClick={onClose} />
          <Button
            type="submit"
            variant="primary"
            label="명령 적재"
            isLoading={isSubmitting}
          />
        </div>
      </form>
    </Dialog>
  )
}
