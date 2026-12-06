import { useEffect, useRef, useState } from 'react'
import { FAILED_CONDITIONS } from '@/api/enrichment'
import { blockLabel } from '@/lib/block-labels'
import { BLOCK_TYPES } from '@/schemas/block-layout'
import { CONTROL_INPUT } from './controls'
import { CONDITION_BADGES, ENRICHMENT_MESSAGES } from './messages'

/** 마지막 입력 뒤 이만큼 조용하면 회차 구간을 한 번 반영한다. */
export const EPISODE_RANGE_DEBOUNCE_MS = 400

export interface EnrichmentFilterValue {
  episodeFrom: number | null
  episodeTo: number | null
  blockType: string | null
  failedCondition: string | null
}

interface EnrichmentFiltersProps {
  /** 좁히기 값의 유일한 원천은 주소다 — 이 컴포넌트는 타자 중인 회차만 들고 변경을 위로 올린다. */
  value: EnrichmentFilterValue
  onChange: (next: Partial<EnrichmentFilterValue>) => void
}

const ALL = ''

function toInput(episode: number | null) {
  return episode === null ? '' : String(episode)
}

/** 생략은 `null`, 형식 위반은 `undefined` — 위반은 반영하지 않고 그대로 둔다. */
function parseEpisode(draft: string): number | null | undefined {
  const trimmed = draft.trim()
  if (trimmed === '') return null
  if (!/^\d+$/.test(trimmed)) return undefined
  const parsed = Number(trimmed)
  return parsed >= 1 ? parsed : undefined
}

/**
 * 좁히기 줄 — 블록 종류·미통과 조건 드롭다운 둘과 회차 구간 입력 두 칸.
 *
 * **서버가 좁히므로 필터 변경이 곧 왕복이다**(ARCH §6 D-1). 드롭다운은 고르는 즉시 반영하고,
 * 숫자 두 칸만 400ms 지연을 둔다 — 타이핑 한 글자마다 왕복이 나고 그 중간 값(`1→12`를 치는
 * 중의 `1`)으로 조회한 결과가 잠깐 보이기 때문이다(SPEC §3).
 */
export function EnrichmentFilters({ value, onChange }: EnrichmentFiltersProps) {
  const [range, setRange] = useState({
    from: toInput(value.episodeFrom),
    to: toInput(value.episodeTo),
  })
  // 주소가 밖에서 바뀌면(오류로 좁히기가 접힘) 타자 중인 값도 그 값으로 따라간다.
  const [synced, setSynced] = useState({
    from: value.episodeFrom,
    to: value.episodeTo,
  })
  if (synced.from !== value.episodeFrom || synced.to !== value.episodeTo) {
    setSynced({ from: value.episodeFrom, to: value.episodeTo })
    setRange({ from: toInput(value.episodeFrom), to: toInput(value.episodeTo) })
  }

  const from = parseEpisode(range.from)
  const to = parseEpisode(range.to)
  const isReversed = from != null && to != null && from > to

  // 반영 함수는 지연 시계의 입력이 아니다 — 의존성에 넣으면 부모가 다시 그릴 때마다 타이머가
  // 처음부터 다시 흘러 「멈춘 뒤 한 번」이 성립하지 않는다.
  const onChangeRef = useRef(onChange)
  useEffect(() => {
    onChangeRef.current = onChange
  })

  useEffect(() => {
    const timer = setTimeout(() => {
      if (from === undefined || to === undefined) return
      // 역순이면 조회를 보내지 않는다 — 사유는 입력칸 옆에 이미 서 있다(FR-10·FR-8).
      if (from !== null && to !== null && from > to) return
      if (from === value.episodeFrom && to === value.episodeTo) return
      onChangeRef.current({ episodeFrom: from, episodeTo: to })
    }, EPISODE_RANGE_DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [from, to, value.episodeFrom, value.episodeTo])

  /** 미지 블록 종류가 주소에 실려 있으면 그 값도 선택지로 세운다 — 계약값 원문 그대로다. */
  const blockOptions =
    value.blockType !== null &&
    !(BLOCK_TYPES as readonly string[]).includes(value.blockType)
      ? [value.blockType, ...BLOCK_TYPES]
      : BLOCK_TYPES

  return (
    <div
      className="flex flex-wrap items-end gap-4"
      role="group"
      aria-label={ENRICHMENT_MESSAGES.filterLabel}
    >
      <label className="flex items-center gap-2 text-[12px]">
        <span className="text-secondary">
          {ENRICHMENT_MESSAGES.blockTypeFilterLabel}
        </span>
        <select
          className={CONTROL_INPUT}
          value={value.blockType ?? ALL}
          onChange={(event) =>
            onChange({
              blockType: event.target.value === ALL ? null : event.target.value,
            })
          }
        >
          <option value={ALL}>{ENRICHMENT_MESSAGES.allOption}</option>
          {blockOptions.map((blockType) => (
            <option key={blockType} value={blockType}>
              {blockLabel(blockType)}
            </option>
          ))}
        </select>
      </label>

      <label className="flex items-center gap-2 text-[12px]">
        <span className="text-secondary">
          {ENRICHMENT_MESSAGES.failedConditionFilterLabel}
        </span>
        <select
          className={CONTROL_INPUT}
          value={value.failedCondition ?? ALL}
          onChange={(event) =>
            onChange({
              failedCondition:
                event.target.value === ALL ? null : event.target.value,
            })
          }
        >
          <option value={ALL}>{ENRICHMENT_MESSAGES.allOption}</option>
          {FAILED_CONDITIONS.map((condition) => (
            <option key={condition} value={condition}>
              {
                CONDITION_BADGES.find((badge) => badge.condition === condition)
                  ?.label
              }
            </option>
          ))}
        </select>
      </label>

      <div className="flex flex-wrap items-center gap-2 text-[12px]">
        <label className="flex items-center gap-2">
          <span className="text-secondary">
            {ENRICHMENT_MESSAGES.episodeFromLabel}
          </span>
          <input
            type="number"
            min={1}
            className={`${CONTROL_INPUT} w-[92px]`}
            value={range.from}
            aria-describedby={isReversed ? 'enrichment-range-error' : undefined}
            onChange={(event) =>
              setRange((prev) => ({ ...prev, from: event.target.value }))
            }
          />
        </label>
        <label className="flex items-center gap-2">
          <span className="text-secondary">
            {ENRICHMENT_MESSAGES.episodeToLabel}
          </span>
          <input
            type="number"
            min={1}
            className={`${CONTROL_INPUT} w-[92px]`}
            value={range.to}
            aria-describedby={isReversed ? 'enrichment-range-error' : undefined}
            onChange={(event) =>
              setRange((prev) => ({ ...prev, to: event.target.value }))
            }
          />
        </label>
        {isReversed && (
          <p id="enrichment-range-error" className="text-error text-[12px]">
            {ENRICHMENT_MESSAGES.reversedRange}
          </p>
        )}
      </div>
    </div>
  )
}
