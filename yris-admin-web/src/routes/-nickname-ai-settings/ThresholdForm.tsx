import { useId } from 'react'
import type { FormEvent } from 'react'
import { NICKNAME_AI_QUESTIONS } from '@/schemas/nickname-ai-thresholds'
import type {
  NicknameAiQuestion,
  NicknameAiThresholds,
} from '@/schemas/nickname-ai-thresholds'
import { BUTTON, fieldClass } from '../-members/ui'
import type {
  ThresholdDrafts,
  ThresholdError,
  ThresholdFormState,
} from './form'
import {
  NICKNAME_AI_SETTINGS_MESSAGES,
  QUESTION_COPY,
  THRESHOLD_ERROR_MESSAGES,
  THRESHOLD_MESSAGES,
  lastChangeText,
  stateChipText,
} from './messages'

interface ThresholdFormProps {
  settings: NicknameAiThresholds
  drafts: ThresholdDrafts
  state: ThresholdFormState
  isSaving: boolean
  onDraftChange: (question: NicknameAiQuestion, value: string) => void
  /** 「저장」 — 바로 보내지 않고 확인 창을 연다. */
  onSave: () => void
}

/**
 * 기준값 세 행과 저장 줄. 입력값·검사 결과는 카드가 든다 — 이 폼은 그리기만 한다. 저장 중에는 칸과
 * 「저장」이 잠긴다(이 카드만 — 거절 시도 한도 카드는 잠그지 않는다).
 *
 * 브라우저의 숫자 칸 검사(`step` 어긋남 말풍선)는 끈다(`noValidate`) — 오류 문면은 칸 아래 한 곳에서만
 * 낸다.
 */
export function ThresholdForm({
  settings,
  drafts,
  state,
  isSaving,
  onDraftChange,
  onSave,
}: ThresholdFormProps) {
  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (state.body !== null && !isSaving) onSave()
  }

  return (
    <form
      noValidate
      aria-label={THRESHOLD_MESSAGES.area}
      onSubmit={handleSubmit}
      className="flex flex-col"
    >
      <ul className="flex flex-col">
        {NICKNAME_AI_QUESTIONS.map((question) => (
          <ThresholdRow
            key={question}
            question={question}
            draft={drafts[question]}
            configured={settings[question].configured}
            defaultValue={settings.defaultValue}
            error={state.errors[question] ?? null}
            isSaving={isSaving}
            onChange={(value) => onDraftChange(question, value)}
          />
        ))}
      </ul>
      <div className="border-border bg-muted/40 flex flex-wrap items-center justify-between gap-4 border-t px-6 py-3">
        <p className="text-secondary text-[12px]">
          {lastChangeText(settings.updatedAt, settings.updatedBy)}
        </p>
        <button
          type="submit"
          className={BUTTON.dark}
          disabled={state.body === null || isSaving}
        >
          {NICKNAME_AI_SETTINGS_MESSAGES.save}
        </button>
      </div>
    </form>
  )
}

function ThresholdRow({
  question,
  draft,
  configured,
  defaultValue,
  error,
  isSaving,
  onChange,
}: {
  question: NicknameAiQuestion
  draft: string
  configured: boolean
  defaultValue: number
  error: ThresholdError | null
  isSaving: boolean
  onChange: (value: string) => void
}) {
  const ids = useId()
  const inputId = `${ids}-input`
  const descriptionId = `${ids}-description`
  const errorId = `${ids}-error`
  const copy = QUESTION_COPY[question]

  return (
    <li className="border-border flex flex-wrap items-start gap-x-6 gap-y-2 border-b px-6 py-5 last:border-b-0">
      <div className="flex min-w-[220px] flex-1 flex-col gap-1">
        <label htmlFor={inputId} className="text-primary text-[14px] font-bold">
          {copy.label}
        </label>
        <p id={descriptionId} className="text-secondary text-[12px]">
          {copy.description}
        </p>
      </div>
      <div className="flex w-[160px] flex-col gap-1.5">
        <input
          id={inputId}
          type="number"
          inputMode="decimal"
          min={0}
          max={1}
          step={0.01}
          value={draft}
          disabled={isSaving}
          aria-invalid={error !== null}
          aria-describedby={
            error === null ? descriptionId : `${descriptionId} ${errorId}`
          }
          onChange={(event) => onChange(event.target.value)}
          className={`${fieldClass(error !== null)} w-full`}
        />
        {error !== null && (
          <p id={errorId} className="text-error text-[11px] font-medium">
            {THRESHOLD_ERROR_MESSAGES[error]}
          </p>
        )}
      </div>
      <span
        className={`mt-2.5 inline-flex items-center rounded-full px-3 py-2 text-[11px] leading-none font-bold whitespace-nowrap ${
          configured
            ? 'bg-brand-coral-tint text-flag-text'
            : 'bg-border text-secondary'
        }`}
      >
        {stateChipText(configured, defaultValue)}
      </span>
    </li>
  )
}
