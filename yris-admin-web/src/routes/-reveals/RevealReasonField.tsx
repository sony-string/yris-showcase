import { OUTLINE_BUTTON, TEXT_INPUT } from './controls'
import { REVEAL_MESSAGES } from './messages'

/** 사유 칸 — 필수다. 바뀐 줄이 있는데 비었거나 너무 길면 그 까닭을 아래에 적는다. */
export function RevealReasonField({
  id,
  reason,
  problem,
  disabled,
  onChange,
}: {
  id: string
  reason: string
  problem: 'empty' | 'tooLong' | null
  disabled: boolean
  onChange: (reason: string) => void
}) {
  return (
    <div className="flex flex-col gap-1">
      <div className="flex items-center gap-3">
        <label
          htmlFor={id}
          className="text-primary shrink-0 text-[13px] font-bold"
        >
          {REVEAL_MESSAGES.reasonLabel}
        </label>
        <input
          id={id}
          type="text"
          className={`${TEXT_INPUT} min-w-0 flex-1`}
          placeholder={REVEAL_MESSAGES.reasonPlaceholder}
          value={reason}
          disabled={disabled}
          aria-invalid={problem !== null}
          onChange={(event) => onChange(event.target.value)}
        />
      </div>
      {problem && (
        <p className="text-brand-coral pl-[38px] text-[12px]">
          {problem === 'empty'
            ? REVEAL_MESSAGES.reasonRequired
            : REVEAL_MESSAGES.reasonTooLong}
        </p>
      )}
    </div>
  )
}

export type SaveAlert = 'conflict' | 'failed'

/** 저장 실패 안내 — 충돌은 지금 값을 확인하라는 글줄, 그 밖의 실패는 「다시 시도」와 함께다. */
export function RevealSaveAlert({
  alert,
  disabled,
  onRetry,
}: {
  alert: SaveAlert | null
  disabled: boolean
  onRetry: () => void
}) {
  if (alert === 'conflict') {
    return (
      <p role="alert" className="text-brand-coral text-[13px] font-bold">
        {REVEAL_MESSAGES.conflict}
      </p>
    )
  }
  if (alert === 'failed') {
    return (
      <div role="alert" className="flex items-center gap-3">
        <p className="text-brand-coral text-[13px] font-bold">
          {REVEAL_MESSAGES.saveFailed}
        </p>
        <button
          type="button"
          className={OUTLINE_BUTTON}
          disabled={disabled}
          onClick={onRetry}
        >
          {REVEAL_MESSAGES.retry}
        </button>
      </div>
    )
  }
  return null
}
