import { useId } from 'react'
import type { FormEvent } from 'react'
import { NICKNAME_AI_ATTEMPT_LIMIT_FIELDS } from '@/schemas/nickname-ai-attempt-limit'
import type {
  NicknameAiAttemptLimit,
  NicknameAiAttemptLimitField,
} from '@/schemas/nickname-ai-attempt-limit'
import { BUTTON, fieldClass } from '../-members/ui'
import { ATTEMPT_LIMIT_RANGES } from './attempt-limit-form'
import type {
  AttemptLimitDrafts,
  AttemptLimitError,
  AttemptLimitFormState,
} from './attempt-limit-form'
import {
  ATTEMPT_LIMIT_FIELD_COPY,
  ATTEMPT_LIMIT_MESSAGES,
  NICKNAME_AI_SETTINGS_MESSAGES,
  attemptLimitChip,
  attemptLimitErrorText,
  lastChangeText,
} from './messages'

interface AttemptLimitFormProps {
  limit: NicknameAiAttemptLimit
  drafts: AttemptLimitDrafts
  state: AttemptLimitFormState
  isSaving: boolean
  onDraftChange: (field: NicknameAiAttemptLimitField, value: string) => void
  /** 「저장」 — 바로 보내지 않고 확인 창을 연다. */
  onSave: () => void
}

/** 상태 칩 색 — 기준값 행 칩과 같은 두 벌이다(`ThresholdForm`). */
const CHIP_CLASSES = {
  configured: 'bg-brand-coral-tint text-flag-text',
  default: 'bg-border text-secondary',
} as const

/**
 * 거절 시도 한도 카드 — 머리(제목·설명·칩 하나), 횟수·시간 창 두 행, 저장 줄. 짜임은 `ThresholdForm`을
 * 따른다. 입력값·검사 결과는 카드가 든다 — 이 폼은 그리기만 한다. 저장 중에는 이 카드의 칸과 「저장」만
 * 잠긴다.
 *
 * 브라우저의 숫자 칸 검사(`step` 어긋남 말풍선)는 끈다(`noValidate`) — 오류 문면은 칸 아래 한 곳에서만
 * 낸다.
 */
export function AttemptLimitForm({
  limit,
  drafts,
  state,
  isSaving,
  onDraftChange,
  onSave,
}: AttemptLimitFormProps) {
  const titleId = useId()
  const chip = attemptLimitChip(limit)

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (state.body !== null && !isSaving) onSave()
  }

  return (
    <form
      noValidate
      aria-labelledby={titleId}
      onSubmit={handleSubmit}
      className="flex flex-col"
    >
      <div className="border-border flex flex-wrap items-start justify-between gap-x-6 gap-y-2 border-b px-6 py-5">
        <div className="flex min-w-[220px] flex-1 flex-col gap-1">
          <h2 id={titleId} className="text-primary text-[16px] font-bold">
            {ATTEMPT_LIMIT_MESSAGES.area}
          </h2>
          <p className="text-secondary text-[12px]">
            {ATTEMPT_LIMIT_MESSAGES.description}
          </p>
        </div>
        <span
          className={`inline-flex items-center rounded-full px-3 py-2 text-[11px] leading-none font-bold whitespace-nowrap ${
            chip.isConfigured ? CHIP_CLASSES.configured : CHIP_CLASSES.default
          }`}
        >
          {chip.text}
        </span>
      </div>
      <ul className="flex flex-col">
        {NICKNAME_AI_ATTEMPT_LIMIT_FIELDS.map((field) => (
          <AttemptLimitRow
            key={field}
            field={field}
            draft={drafts[field]}
            error={state.errors[field] ?? null}
            isSaving={isSaving}
            onChange={(value) => onDraftChange(field, value)}
          />
        ))}
      </ul>
      <div className="border-border bg-muted/40 flex flex-wrap items-center justify-between gap-4 border-t px-6 py-3">
        <p className="text-secondary text-[12px]">
          {lastChangeText(limit.updatedAt, limit.updatedBy)}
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

function AttemptLimitRow({
  field,
  draft,
  error,
  isSaving,
  onChange,
}: {
  field: NicknameAiAttemptLimitField
  draft: string
  error: AttemptLimitError | null
  isSaving: boolean
  onChange: (value: string) => void
}) {
  const ids = useId()
  const inputId = `${ids}-input`
  const descriptionId = `${ids}-description`
  const errorId = `${ids}-error`
  const copy = ATTEMPT_LIMIT_FIELD_COPY[field]
  const range = ATTEMPT_LIMIT_RANGES[field]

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
        <div className="relative">
          <input
            id={inputId}
            type="number"
            inputMode="numeric"
            min={range.min}
            max={range.max}
            step={1}
            value={draft}
            disabled={isSaving}
            aria-invalid={error !== null}
            aria-describedby={
              error === null ? descriptionId : `${descriptionId} ${errorId}`
            }
            onChange={(event) => onChange(event.target.value)}
            className={`${fieldClass(error !== null)} w-full pr-9`}
          />
          {/* 단위는 눈으로만 — 칸 이름과 설명이 뜻을 말한다. */}
          <span
            aria-hidden="true"
            className="text-secondary pointer-events-none absolute top-1/2 right-3.5 -translate-y-1/2 text-[13px]"
          >
            {copy.unit}
          </span>
        </div>
        {error !== null && (
          <p id={errorId} className="text-error text-[11px] font-medium">
            {attemptLimitErrorText(field, error)}
          </p>
        )}
      </div>
    </li>
  )
}
