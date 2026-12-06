import { useState } from 'react'
import { REVEAL_MESSAGES } from './messages'

interface EpisodeInputProps {
  /** 접근 이름의 머리 — 줄마다 입력이 있어 이름이 겹치면 안 된다. */
  label: string
  /** null = 끝까지 가림. */
  value: number | null
  max: number
  /** 끝까지 가림을 풀 때 돌아갈 회차. */
  fallback: number
  disabled: boolean
  onChange: (value: number | null) => void
}

const STEP_BUTTON =
  'text-primary flex h-[30px] w-[30px] items-center justify-center text-[14px] disabled:opacity-40'

function clamp(value: number, max: number) {
  return Math.min(Math.max(value, 1), max)
}

/**
 * 공개 회차 입력 — 「− n + 화부터」와 「끝까지 가림(미정)」 확인란. 회차는 1~상한으로 묶는다. 끝까지
 * 가림을 고르면 숫자 입력을 끈다.
 *
 * 숫자 칸은 치는 동안의 글자를 로컬로 든다 — 지운 직후의 빈 칸이 곧장 1로 되감기면 두 자리 회차를
 * 칠 수 없다. 숫자로 읽히는 글자만 값으로 올린다.
 */
export function EpisodeInput({
  label,
  value,
  max,
  fallback,
  disabled,
  onChange,
}: EpisodeInputProps) {
  const [editing, setEditing] = useState<string | null>(null)
  const isUntilEnd = value === null
  const numberDisabled = disabled || isUntilEnd
  const shown = editing ?? (value === null ? '' : String(value))

  function handleText(text: string) {
    setEditing(text)
    if (!/^\d+$/.test(text)) return
    const next = clamp(Number(text), max)
    if (String(next) !== text) setEditing(String(next))
    onChange(next)
  }

  return (
    <div className="flex flex-wrap items-center gap-2 text-[13px]">
      <div className="border-border bg-surface flex items-center rounded-[8px] border">
        <button
          type="button"
          className={STEP_BUTTON}
          aria-label={`${label} 한 화 앞당기기`}
          disabled={numberDisabled || (value ?? 1) <= 1}
          onClick={() => onChange(clamp((value ?? fallback) - 1, max))}
        >
          −
        </button>
        <input
          type="text"
          inputMode="numeric"
          aria-label={`${label} 공개 회차`}
          className="text-primary border-border h-[30px] w-[44px] border-x text-center font-bold disabled:opacity-40"
          value={shown}
          placeholder={REVEAL_MESSAGES.none}
          disabled={numberDisabled}
          onChange={(event) => handleText(event.target.value)}
          onBlur={() => setEditing(null)}
        />
        <button
          type="button"
          className={STEP_BUTTON}
          aria-label={`${label} 한 화 늦추기`}
          disabled={numberDisabled || (value ?? max) >= max}
          onClick={() => onChange(clamp((value ?? fallback) + 1, max))}
        >
          +
        </button>
      </div>
      <span
        className={
          numberDisabled ? 'text-secondary opacity-60' : 'text-primary'
        }
      >
        {REVEAL_MESSAGES.episodeSuffix}
      </span>
      <label className="text-primary flex items-center gap-[6px]">
        <input
          type="checkbox"
          aria-label={`${label} ${REVEAL_MESSAGES.untilEnd}`}
          checked={isUntilEnd}
          disabled={disabled}
          onChange={(event) =>
            onChange(event.target.checked ? null : clamp(fallback, max))
          }
        />
        {REVEAL_MESSAGES.untilEnd}
      </label>
    </div>
  )
}
