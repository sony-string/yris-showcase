import { useState } from 'react'
import type { ChangeEvent, KeyboardEvent } from 'react'
import { CHIP_OFF, CHIP_ON, TEXT_INPUT } from './controls'
import { ACTIVITY_MESSAGES } from './messages'
import { EMPTY_PERIOD, PERIOD_PRESETS } from './period'
import type { PeriodPreset, PeriodSelection } from './period'

export interface ActivityFilterValue {
  /** 갈래 슬러그. `'all'`이면 걸지 않는다. */
  group: string
  /** 확정된 적재자 검색어. 타자 중인 값이 아니다. */
  actor: string
  period: PeriodSelection
}

export const EMPTY_ACTIVITY_FILTER: ActivityFilterValue = {
  group: 'all',
  actor: '',
  period: EMPTY_PERIOD,
}

interface ActivityFiltersProps {
  /** 갈래 칩 목록 — 「전체」를 포함해 부르는 쪽이 준다. 상태 전이 슬라이스가 다른 목록으로 재사용한다. */
  chips: readonly { value: string; label: string }[]
  value: ActivityFilterValue
  onChange: (next: ActivityFilterValue) => void
  /** 기간 입력칸 옆에 적을 사유 — 시작일이 종료일보다 뒤일 때. */
  periodError: string | null
  /** 이름 입력칸의 도움말. 상태 전이 슬라이스가 「파이프라인 전이는 칩으로」를 넣는 자리다. */
  actorHint?: string
}

/**
 * 필터 줄 — 갈래 칩 · 어드민 이름 · 기간(프리셋 + 직접 구간). 세 축이 **함께** 걸린다(SD-4).
 *
 * 이름은 타자마다 조회하지 않는다 — Enter나 포커스 이탈에서 확정한다. 칩과 기간은 즉시 확정이다.
 * 필터 값의 원천은 부르는 쪽 상태다 — 이 컴포넌트는 타자 중인 이름만 들고 변경을 위로 올린다.
 */
export function ActivityFilters({
  chips,
  value,
  onChange,
  periodError,
  actorHint,
}: ActivityFiltersProps) {
  const [actorDraft, setActorDraft] = useState(value.actor)

  const isCustomPeriod = value.period.preset === 'custom'

  function commitActor() {
    const next = actorDraft.trim()
    if (next === value.actor) return
    onChange({ ...value, actor: next })
  }

  function handleActorKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === 'Enter') {
      event.preventDefault()
      commitActor()
    }
  }

  function handlePresetChange(event: ChangeEvent<HTMLSelectElement>) {
    const preset = event.target.value as PeriodPreset
    onChange({ ...value, period: { ...value.period, preset } })
  }

  function handleDateChange(field: 'start' | 'end', next: string) {
    onChange({ ...value, period: { ...value.period, [field]: next } })
  }

  return (
    <div className="flex flex-col gap-3">
      <div
        className="flex flex-wrap items-center gap-2"
        role="group"
        aria-label={ACTIVITY_MESSAGES.groupFilterLabel}
      >
        {chips.map((chip) => (
          <button
            key={chip.value}
            type="button"
            aria-pressed={value.group === chip.value}
            className={value.group === chip.value ? CHIP_ON : CHIP_OFF}
            onClick={() => onChange({ ...value, group: chip.value })}
          >
            {chip.label}
          </button>
        ))}
      </div>

      <div className="flex flex-wrap items-end gap-4">
        <label className="flex items-center gap-2 text-[12px]">
          <span className="text-secondary">
            {ACTIVITY_MESSAGES.actorFilterLabel}
          </span>
          <input
            type="search"
            className={TEXT_INPUT}
            value={actorDraft}
            placeholder={actorHint}
            onChange={(event) => setActorDraft(event.target.value)}
            onKeyDown={handleActorKeyDown}
            onBlur={commitActor}
          />
        </label>

        <label className="flex items-center gap-2 text-[12px]">
          <span className="text-secondary">
            {ACTIVITY_MESSAGES.periodFilterLabel}
          </span>
          <select
            className={TEXT_INPUT}
            value={value.period.preset}
            onChange={handlePresetChange}
          >
            {PERIOD_PRESETS.map((preset) => (
              <option key={preset.value} value={preset.value}>
                {preset.label}
              </option>
            ))}
          </select>
        </label>

        {isCustomPeriod && (
          <div className="flex flex-wrap items-center gap-2 text-[12px]">
            <label className="flex items-center gap-2">
              <span className="text-secondary">
                {ACTIVITY_MESSAGES.periodStartLabel}
              </span>
              <input
                type="date"
                className={TEXT_INPUT}
                value={value.period.start}
                aria-describedby={
                  periodError ? 'activity-period-error' : undefined
                }
                onChange={(event) =>
                  handleDateChange('start', event.target.value)
                }
              />
            </label>
            <label className="flex items-center gap-2">
              <span className="text-secondary">
                {ACTIVITY_MESSAGES.periodEndLabel}
              </span>
              <input
                type="date"
                className={TEXT_INPUT}
                value={value.period.end}
                onChange={(event) =>
                  handleDateChange('end', event.target.value)
                }
              />
            </label>
            {periodError && (
              <p id="activity-period-error" className="text-error text-[12px]">
                {periodError}
              </p>
            )}
          </div>
        )}
      </div>
    </div>
  )
}
