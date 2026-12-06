import { useId } from 'react'
import { BODY_FONT, INPUT } from './kurumi-theme'

interface KurumiFieldProps {
  label: string
  description?: string
  placeholder?: string
  value: string
  onChange: (value: string) => void
  /** 오류 문구 — 있으면 칸이 위험색으로 바뀌고 아래 상자에 문구가 뜬다. */
  error?: string
  /** 여러 줄 칸 — 글자 수 상한과 「n/상한」 표시를 함께 단다. */
  multiline?: { rows: number; maxLength: number }
}

/**
 * 시안 A/Input·TextArea — 이름표 · 안내 · 칸 · 오류 상자. Astryx `TextInput`·`TextArea`는 테두리 상자와 오류
 * 문구 모양이 내부에 묶여 있어 이 페이지만 기본 `<input>`·`<textarea>`와 `<label>`로 그린다. 안내와 오류는
 * `aria-describedby`로, 오류 여부는 `aria-invalid`로 읽힌다.
 */
export function KurumiField({
  label,
  description,
  placeholder,
  value,
  onChange,
  error,
  multiline,
}: KurumiFieldProps) {
  const id = useId()
  const descriptionId = `${id}-description`
  const errorId = `${id}-error`
  const describedBy =
    [
      description === undefined ? null : descriptionId,
      error === undefined ? null : errorId,
    ]
      .filter((value) => value !== null)
      .join(' ') || undefined
  const shared = {
    id,
    value,
    placeholder,
    'aria-describedby': describedBy,
    'aria-invalid': error === undefined ? undefined : true,
  }

  return (
    <div className={`flex min-w-0 flex-col ${BODY_FONT}`}>
      <label
        htmlFor={id}
        className="mb-1.5 text-[13px] leading-[1.4] font-extrabold text-(--ku-ink)"
      >
        {label}
      </label>
      {description !== undefined && (
        <p
          id={descriptionId}
          className="mb-2 text-xs leading-normal font-medium text-(--ku-ink-soft)"
        >
          {description}
        </p>
      )}
      {multiline === undefined ? (
        <div className="relative">
          <input
            type="text"
            {...shared}
            onChange={(event) => onChange(event.target.value)}
            className={`${INPUT} h-11 w-full font-bold ${error === undefined ? '' : 'pr-9'}`}
          />
          {error !== undefined && (
            <ErrorIcon className="pointer-events-none absolute top-1/2 right-3 size-4.5 -translate-y-1/2 text-(--ku-danger)" />
          )}
        </div>
      ) : (
        <>
          <textarea
            {...shared}
            rows={multiline.rows}
            maxLength={multiline.maxLength}
            onChange={(event) => onChange(event.target.value)}
            className={`${INPUT} min-h-22 w-full resize-y py-3 font-medium`}
          />
          <p
            aria-hidden="true"
            className="mt-1 self-end text-[11px] font-bold text-(--ku-ink-soft) tabular-nums"
          >
            {value.length}/{multiline.maxLength}
          </p>
        </>
      )}
      {error !== undefined && <KurumiFieldError id={errorId} message={error} />}
    </div>
  )
}

/** 오류 상자 — 칸 아래 6px, 줄무늬 바탕 반경 10에 위험색 글자. 칸이 `aria-describedby`로 읽는다. */
function KurumiFieldError({ id, message }: { id: string; message: string }) {
  return (
    <p
      id={id}
      className={`mt-1.5 rounded-[10px] bg-(--ku-stripe) px-2.5 py-1.5 text-xs leading-[1.4] font-bold text-(--ku-danger) ${BODY_FONT}`}
    >
      {message}
    </p>
  )
}

/** 원 안의 느낌표(18) — 그림은 장식이고 오류는 문구가 읽힌다. */
function ErrorIcon({ className }: { className: string }) {
  return (
    <svg
      viewBox="0 0 18 18"
      fill="none"
      aria-hidden="true"
      className={className}
    >
      <circle cx="9" cy="9" r="8" fill="currentColor" />
      <path
        d="M9 4.75v5"
        stroke="var(--ku-surface)"
        strokeWidth="2"
        strokeLinecap="round"
      />
      <circle cx="9" cy="13" r="1.1" fill="var(--ku-surface)" />
    </svg>
  )
}
