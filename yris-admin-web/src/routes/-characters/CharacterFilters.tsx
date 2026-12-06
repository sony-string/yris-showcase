import { useEffect, useRef, useState } from 'react'
import { CHIP_OFF, CHIP_ON, TEXT_INPUT } from '../-glossary/controls'
import {
  CHARACTER_MESSAGES,
  SIGNAL_DEFINITIONS,
  SIGNAL_FILTER_LABELS,
  SIGNAL_NAMES,
} from './messages'
import { CHARACTER_SIGNALS } from './rules'
import type { CharacterFilterState, CharacterSignalFilter } from './rules'

interface CharacterFiltersProps {
  filter: CharacterFilterState
  /** 칩마다 그 칩을 눌렀을 때 남는 행 수 — 좁히기와 같은 함수로 셌다. */
  counts: Record<CharacterSignalFilter, number>
  onChange: (next: Partial<CharacterFilterState>, replace: boolean) => void
}

/**
 * 좁히기 줄 — 이름 검색 · 「반영 대기 결정만」 · 신호 칩(하나만)과 칩 아래 뜻 풀이.
 *
 * 값의 원천은 주소다. 예외는 검색창의 **입력 중** 값 하나다 — 주소 반영이 라우터를 거쳐 비동기로 돌아오는
 * 사이 값이 되감기면 한글 조합이 끊기므로, 조합 중에는 주소로 올리지 않고 조합이 끝나면 올린다.
 */
export function CharacterFilters({
  filter,
  counts,
  onChange,
}: CharacterFiltersProps) {
  const [q, setQ] = useState(filter.q)
  const composing = useRef(false)

  useEffect(() => {
    if (!composing.current) setQ(filter.q)
  }, [filter.q])

  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center gap-3">
        <label className="flex items-center gap-2 text-[13px]">
          <span className="text-primary font-bold">
            {CHARACTER_MESSAGES.searchLabel}
          </span>
          <input
            type="search"
            className={`${TEXT_INPUT} w-[260px]`}
            placeholder={CHARACTER_MESSAGES.searchPlaceholder}
            value={q}
            onChange={(event) => {
              setQ(event.target.value)
              if (!composing.current) onChange({ q: event.target.value }, true)
            }}
            onCompositionStart={() => {
              composing.current = true
            }}
            onCompositionEnd={(event) => {
              composing.current = false
              onChange({ q: event.currentTarget.value }, true)
            }}
          />
        </label>
        <label className="text-primary flex items-center gap-2 text-[13px]">
          <input
            type="checkbox"
            checked={filter.pending}
            onChange={(event) =>
              onChange({ pending: event.target.checked }, false)
            }
          />
          {CHARACTER_MESSAGES.pendingOnly}
        </label>
      </div>

      <div
        role="group"
        aria-label={CHARACTER_MESSAGES.signalGroup}
        className="flex flex-wrap items-center gap-2"
      >
        {CHARACTER_SIGNALS.map((signal) => (
          <button
            key={signal}
            type="button"
            aria-pressed={filter.signal === signal}
            className={filter.signal === signal ? CHIP_ON : CHIP_OFF}
            onClick={() => onChange({ signal }, false)}
          >
            {`${SIGNAL_FILTER_LABELS[signal]} ${counts[signal]}`}
          </button>
        ))}
      </div>

      <dl className="grid grid-cols-4 gap-x-4 gap-y-2 text-[12px]">
        {SIGNAL_DEFINITIONS.map((definition) => (
          <div key={definition.kind}>
            <dt className="text-primary font-bold">
              {SIGNAL_NAMES[definition.kind]}
            </dt>
            <dd className="text-secondary">{definition.text}</dd>
          </div>
        ))}
      </dl>
    </div>
  )
}
