import { useState } from 'react'
import {
  RANGE_GROUPS,
  RANGE_LABELS,
  customPeriod,
  periodInputs,
  periodSummary,
  presetPeriod,
} from './period'
import type { ChatbotRange, PeriodSearch } from './period'
import { FIELD, MONO } from './ui'

/**
 * 기간 칸(`FDH356/Filter Bar` 「기간 펼침」 변형). 접힌 채로는 요약 한 줄만 보이고, 펼치면 프리셋
 * 단추와 시작·끝 시각 칸이 나온다(SPEC §2 기간).
 *
 * 프리셋은 누른 순간 기준으로 다시 계산한다 — 같은 프리셋을 다시 눌러도 최신 턴까지 본다. 시각 칸은
 * KST 벽시계 값이라 `datetime-local`이 시간대 변환 없이 그대로 맞는다.
 */
export function PeriodFilter({
  search,
  onChange,
}: {
  search: PeriodSearch
  onChange: (period: PeriodSearch) => void
}) {
  const [isOpen, setIsOpen] = useState(false)
  const inputs = periodInputs(search)
  const [draft, setDraft] = useState(inputs)
  // 주소의 기간이 바뀌면 칸도 따라간다(렌더 중 조정 — `-members/MemberSearch` 선례).
  const [applied, setApplied] = useState(inputs)
  if (applied.start !== inputs.start || applied.end !== inputs.end) {
    setApplied(inputs)
    setDraft(inputs)
  }
  const isReversed = customPeriod(draft.start, draft.end) === 'reversed'

  function choosePreset(range: ChatbotRange) {
    if (range === 'all') {
      onChange({ range: 'all', from: undefined, to: undefined })
      return
    }
    if (range === 'custom') return
    onChange({ range, ...presetPeriod(range) })
  }

  function changeInput(next: { start: string; end: string }) {
    setDraft(next)
    const period = customPeriod(next.start, next.end)
    if (period !== null && period !== 'reversed') {
      onChange({ range: 'custom', ...period })
    }
  }

  return (
    <div className="flex flex-col gap-3">
      <button
        type="button"
        aria-expanded={isOpen}
        aria-controls="chatbot-period-panel"
        aria-label={`기간 ${periodSummary(search)}`}
        onClick={() => setIsOpen((open) => !open)}
        className="flex items-center gap-2 self-start text-[13px]"
      >
        <span aria-hidden className="text-secondary text-[9px]">
          {isOpen ? '▾' : '▸'}
        </span>
        <span className="text-secondary">기간</span>
        <span className={`${MONO} text-primary text-[13px]`}>
          {periodSummary(search)}
        </span>
      </button>

      {isOpen && (
        <div id="chatbot-period-panel" className="flex flex-col gap-3">
          <div
            role="group"
            aria-label="기간 프리셋"
            className="flex flex-wrap items-center gap-1.5"
          >
            {RANGE_GROUPS.map((group, index) => (
              <span key={index} className="contents">
                {index > 0 && (
                  <span aria-hidden className="bg-border mx-1 h-5 w-px" />
                )}
                {group.map((range) => {
                  const isActive = search.range === range
                  return (
                    <button
                      key={range}
                      type="button"
                      aria-pressed={isActive}
                      onClick={() => choosePreset(range)}
                      className={`rounded-full border px-3 py-1 text-[13px] whitespace-nowrap ${
                        isActive
                          ? 'border-accent bg-accent text-on-accent font-bold'
                          : 'border-border bg-surface text-primary hover:bg-muted/60'
                      }`}
                    >
                      {RANGE_LABELS[range]}
                    </button>
                  )
                })}
              </span>
            ))}
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <input
              type="datetime-local"
              aria-label="시작 시각"
              step={60}
              value={draft.start}
              onChange={(event) =>
                changeInput({ ...draft, start: event.target.value })
              }
              className={`${FIELD} w-[230px]`}
            />
            <span aria-hidden className="text-secondary">
              ~
            </span>
            <input
              type="datetime-local"
              aria-label="끝 시각"
              step={60}
              value={draft.end}
              onChange={(event) =>
                changeInput({ ...draft, end: event.target.value })
              }
              className={`${FIELD} w-[230px]`}
            />
            <span className="text-secondary text-[12px]">
              KST · 분 단위 · 시각을 고치면 직접 지정으로 바뀜
            </span>
          </div>
          {isReversed && (
            <p role="alert" className="text-error text-[12px]">
              시작이 끝보다 늦어요
            </p>
          )}
        </div>
      )}
    </div>
  )
}
