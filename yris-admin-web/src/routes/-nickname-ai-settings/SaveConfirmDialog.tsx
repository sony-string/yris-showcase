import { Button, Dialog, DialogHeader } from '@astryxdesign/core'
import { NICKNAME_AI_SETTINGS_MESSAGES } from './messages'

interface SaveConfirmDialogProps {
  title: string
  description: string
  /** 목록의 접근 이름 — 「바뀌는 기준값」처럼 무엇이 바뀌는지. */
  listLabel: string
  /** 「전 → 후」 줄 — 바뀐 것만. */
  lines: string[]
  isSubmitting: boolean
  onConfirm: () => void
  onClose: () => void
}

/**
 * 저장 확인 — 기준값 카드와 거절 시도 한도 카드가 같이 쓴다. 제목·설명·「전 → 후」 줄은 부르는 카드가
 * 정한다. 바뀐 것만 세운다 — 바꾸지 않은 칸까지 늘어놓으면 무엇이 바뀌는지 묻힌다.
 *
 * 공용 확인 모달(`useConfirm`)은 설명이 문장 하나라 목록을 담지 못해 전용 대화상자로 둔다
 * (`ApplyConfirmDialog` 선례). 화면이 열린 창을 하나만 들고 있어 대화상자가 한 번에 하나만 열린다 —
 * 둘이 겹치면 닫힌 뒤 `body`가 `position: fixed`로 남는다.
 *
 * 보내는 동안은 닫히지 않는다 — 닫히면 결과가 어느 값에 대한 것인지 화면에서 사라진다.
 */
export function SaveConfirmDialog({
  title,
  description,
  listLabel,
  lines,
  isSubmitting,
  onConfirm,
  onClose,
}: SaveConfirmDialogProps) {
  return (
    <Dialog
      isOpen
      width={480}
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 어느 쪽이든 취소다.
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen && !isSubmitting) onClose()
      }}
    >
      <DialogHeader title={title} />

      <div className="flex flex-col gap-4">
        <p className="text-secondary text-[13px]">{description}</p>
        <ul
          aria-label={listLabel}
          className="bg-muted/50 text-primary flex flex-col gap-2 rounded-[10px] p-[14px] text-[13px]"
        >
          {lines.map((line) => (
            <li key={line}>{line}</li>
          ))}
        </ul>

        <div className="flex justify-end gap-2">
          {/* Astryx Button은 `label`이 필수다 — 접근 가능 이름을 children에 맡기지 않는다. */}
          <Button
            variant="secondary"
            label={NICKNAME_AI_SETTINGS_MESSAGES.cancel}
            isDisabled={isSubmitting}
            onClick={onClose}
          />
          <Button
            variant="primary"
            label={NICKNAME_AI_SETTINGS_MESSAGES.confirmAction}
            isLoading={isSubmitting}
            onClick={onConfirm}
          />
        </div>
      </div>
    </Dialog>
  )
}
