import { useEffect, useRef, useState } from 'react'
import { Link } from '@tanstack/react-router'
import type { GlossaryFilterState, GlossaryStatus } from './filters'
import type { GlossaryPerson } from './filters'
import { CHIP_OFF, CHIP_ON, TEXT_INPUT } from './controls'

interface GlossaryFiltersProps {
  animeId: string
  /** 잔량 3축 — 칩에 적히는 숫자이자 그 칩이 거는 필터의 모수다. */
  counts: { review: number; missing: number; pending: number }
  filter: GlossaryFilterState
  onFilterChange: (next: Partial<GlossaryFilterState>) => void
}

/** 상태 축 — 잔량 칩 셋이 곧 필터다(PRD FR-2). 철회분도 같은 축의 값이다. */
const STATUS_CHIPS: { value: GlossaryStatus; label: string }[] = [
  { value: 'all', label: '전체' },
  { value: 'review', label: '검수 필요' },
  { value: 'missing', label: '표기 미확보' },
  { value: 'pending', label: '소화 대기' },
  { value: 'withdrawn', label: '철회분' },
]

const PERSON_CHIPS: { value: GlossaryPerson; label: string }[] = [
  { value: 'all', label: '전체' },
  { value: 'person', label: '인물' },
  { value: 'term', label: '비인물 용어' },
]

/**
 * 좁히기 줄 — 세 축이 **함께** 걸린다.
 *
 * 잔량을 표시만 하고 필터를 따로 두지 않는다. 어드민이 숫자를 보고 곧바로 하는 일이 「그 행들만
 * 보기」라, 두 수단을 나누면 같은 뜻의 조작이 화면에 둘 생긴다.
 *
 * 좁히기 값은 주소가 유일한 원천이다 — 이 컴포넌트는 상태를 들지 않고 변경만 위로 올린다.
 * 예외는 검색창의 **입력 중** 값 하나다. 주소 반영이 라우터 트랜지션을 거쳐 비동기로 돌아오는데,
 * 그 사이 controlled value가 되감기면 IME 조합(한글 모아쓰기)이 끊긴다. 그래서 입력값은 로컬로
 * 들고 조합 중이 아닐 때만 주소로 올린다. 주소가 바깥에서 바뀌면(뒤로가기·직접 수정) 로컬도 따라간다.
 */
export function GlossaryFilters({
  animeId,
  counts,
  filter,
  onFilterChange,
}: GlossaryFiltersProps) {
  const [q, setQ] = useState(filter.q)
  const composing = useRef(false)

  useEffect(() => {
    if (!composing.current) setQ(filter.q)
  }, [filter.q])

  function countOf(status: GlossaryStatus) {
    if (status === 'review') return counts.review
    if (status === 'missing') return counts.missing
    if (status === 'pending') return counts.pending
    return null
  }

  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div
          className="flex flex-wrap items-center gap-2"
          role="group"
          aria-label="상태 좁히기"
        >
          {STATUS_CHIPS.map((chip) => {
            const count = countOf(chip.value)
            return (
              <button
                key={chip.value}
                type="button"
                aria-pressed={filter.status === chip.value}
                className={filter.status === chip.value ? CHIP_ON : CHIP_OFF}
                onClick={() => onFilterChange({ status: chip.value })}
              >
                {count === null ? chip.label : `${chip.label} ${count}`}
              </button>
            )
          })}
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <label className="flex items-center gap-2 text-[12px]">
            <span className="text-secondary">표면 · 표기 검색</span>
            <input
              type="search"
              className={TEXT_INPUT}
              value={q}
              onChange={(event) => {
                setQ(event.target.value)
                if (!composing.current)
                  onFilterChange({ q: event.target.value })
              }}
              onCompositionStart={() => {
                composing.current = true
              }}
              onCompositionEnd={(event) => {
                composing.current = false
                onFilterChange({ q: event.currentTarget.value })
              }}
            />
          </label>
          <div
            className="flex items-center gap-2"
            role="group"
            aria-label="인물 여부 좁히기"
          >
            {PERSON_CHIPS.map((chip) => (
              <button
                key={chip.value}
                type="button"
                aria-pressed={filter.person === chip.value}
                className={filter.person === chip.value ? CHIP_ON : CHIP_OFF}
                onClick={() => onFilterChange({ person: chip.value })}
              >
                {chip.label}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* 시안은 이 칩을 작품 개요 탭 이동으로 그렸지만 PRD FR-2가 세 축 전부로 좁히기를
       * 요구한다 — 칩은 필터로 두고 이동 자리는 이 안내가 진다(SPEC §1). */}
      {filter.status === 'pending' && (
        <p className="text-secondary text-[12.5px]">
          소화 대기 행은 다음 증분 잡이 처리합니다 —{' '}
          <Link
            to="/anime/$animeId/overviews"
            params={{ animeId }}
            className="text-brand-coral font-bold"
          >
            작품 개요 탭에서 반영 실행
          </Link>
        </p>
      )}
    </div>
  )
}
