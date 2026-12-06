import { useState } from 'react'
import type { FormEvent } from 'react'
import { Button, Dialog, DialogHeader, TextArea } from '@astryxdesign/core'

/** 계약이 사유를 트림 후 1~1,000자로 받는다 — 화면이 먼저 같은 규칙으로 막는다. */
const REASON_MAX_LENGTH = 1000

interface CancelReasonModalProps {
  title: string
  description: string
  /** 명령 취소는 필수, 잡 취소는 선택 — 판정을 되돌리는 조작만 이유를 남긴다. */
  isReasonRequired: boolean
  isSubmitting: boolean
  onSubmit: (reason: string) => void
  onClose: () => void
}

/** 취소 사유 입력 모달. 잡 취소·명령 취소가 함께 쓴다. */
export function CancelReasonModal({
  title,
  description,
  isReasonRequired,
  isSubmitting,
  onSubmit,
  onClose,
}: CancelReasonModalProps) {
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmed = reason.trim()

    if (isReasonRequired && trimmed.length === 0) {
      setError('취소 사유를 입력해야 합니다')
      return
    }
    if (trimmed.length > REASON_MAX_LENGTH) {
      setError(`취소 사유는 ${REASON_MAX_LENGTH}자까지 입력할 수 있습니다`)
      return
    }

    onSubmit(trimmed)
  }

  return (
    <Dialog
      isOpen
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 어느 쪽이든 취소다.
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader title={title} />

      <form onSubmit={handleSubmit} className="flex flex-col gap-4">
        <p className="text-secondary text-[13px]">{description}</p>

        <TextArea
          label="취소 사유"
          isLabelHidden
          placeholder={`취소 사유 (${isReasonRequired ? '필수' : '선택'})`}
          value={reason}
          onChange={(value) => {
            setReason(value)
            setError(null)
          }}
          rows={4}
          isRequired={isReasonRequired}
          status={error ? { type: 'error', message: error } : undefined}
        />

        <div className="flex justify-end gap-2">
          {/* Astryx Button은 `label`이 필수다 — 접근 가능 이름을 children에 맡기지 않는다. */}
          <Button variant="secondary" label="닫기" onClick={onClose} />
          <Button
            type="submit"
            variant="primary"
            label="취소 요청"
            isLoading={isSubmitting}
          />
        </div>
      </form>
    </Dialog>
  )
}
