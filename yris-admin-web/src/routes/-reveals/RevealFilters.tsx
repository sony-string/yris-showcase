import { useEffect, useRef, useState } from 'react'
import type { RevealPage } from '@/schemas/name-reveals'
import { TEXT_INPUT } from './controls'
import { REVEAL_MESSAGES } from './messages'
import type { RevealSearch } from './search-schema'

interface RevealFiltersProps {
  search: RevealSearch
  /** 종류 칩의 두 수 — 아직 못 받았으면 숫자 자리를 비운다. */
  kindCounts: RevealPage['kindCounts'] | undefined
  onChange: (next: Partial<Pick<RevealSearch, 'kind' | 'q'>>) => void
}

const KIND_CHIPS = [
  { value: 'person', label: REVEAL_MESSAGES.kindPerson },
  { value: 'ability-battle', label: REVEAL_MESSAGES.kindAbilityBattle },
] as const

/**
 * 종류 전환과 이름 검색 — 값의 원천은 주소다.
 *
 * 검색창만 입력 중 값을 로컬로 든다. 주소 반영이 라우터를 거쳐 비동기로 돌아오는 사이 값이 되감기면
 * 한글 조합이 끊기므로, 조합 중에는 주소로 올리지 않고 조합이 끝나면 올린다.
 */
export function RevealFilters({
  search,
  kindCounts,
  onChange,
}: RevealFiltersProps) {
  const [q, setQ] = useState(search.q)
  const composing = useRef(false)

  useEffect(() => {
    if (!composing.current) setQ(search.q)
  }, [search.q])

  function countOf(kind: RevealSearch['kind']) {
    if (!kindCounts) return null
    return kind === 'person' ? kindCounts.person : kindCounts.abilityBattle
  }

  return (
    <div className="flex flex-col gap-4">
      <div
        role="group"
        aria-label={REVEAL_MESSAGES.kindGroup}
        className="border-border flex gap-5 border-b"
      >
        {KIND_CHIPS.map((chip) => {
          const isOn = search.kind === chip.value
          const count = countOf(chip.value)
          return (
            <button
              key={chip.value}
              type="button"
              aria-pressed={isOn}
              className={`-mb-px flex items-center gap-[6px] border-b-2 px-[2px] pb-[9px] text-[14px] ${
                isOn
                  ? 'border-primary text-primary font-bold'
                  : 'text-secondary border-transparent'
              }`}
              onClick={() => onChange({ kind: chip.value })}
            >
              {chip.label}
              {count !== null && ' '}
              {count !== null && (
                <span className="text-[12px] font-normal">{count}</span>
              )}
            </button>
          )
        })}
      </div>

      <input
        type="search"
        aria-label={REVEAL_MESSAGES.searchLabel}
        placeholder={REVEAL_MESSAGES.searchLabel}
        className={`${TEXT_INPUT} w-[240px]`}
        value={q}
        onChange={(event) => {
          setQ(event.target.value)
          if (!composing.current) onChange({ q: event.target.value })
        }}
        onCompositionStart={() => {
          composing.current = true
        }}
        onCompositionEnd={(event) => {
          composing.current = false
          onChange({ q: event.currentTarget.value })
        }}
      />
    </div>
  )
}
