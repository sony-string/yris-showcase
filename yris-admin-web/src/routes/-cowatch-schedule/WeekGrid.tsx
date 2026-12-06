import { useEffect, useRef, useState } from 'react'
import { isProvider, providerLabel } from '@/lib/cowatch-links'
import type {
  CowatchScheduleSlot,
  CowatchScheduleWeek,
} from '@/schemas/cowatch-schedule'
import { Pill } from '../-cowatch-titles/ui'
import {
  SLOT_TONE,
  episodesText,
  scheduledByText,
  slotTitle,
  statusPill,
} from './display'
import {
  CELLS_PER_DAY,
  PX_PER_MINUTE,
  cellStateOf,
  segmentsOfDay,
  todayIndexOf,
  weekDayStarts,
} from './grid'
import type { DaySegment } from './grid'
import { SCHEDULE_MESSAGES, cellLabel, slotLabel } from './messages'
import { SCHEDULE_CELL_MS } from './rules'
import type { ScheduleWeekSpan } from './rules'
import { kstClock, kstDay, kstMinuteOfDay } from './time'

interface WeekGridProps {
  week: CowatchScheduleWeek
  now: number
  onSelectSlot: (slot: CowatchScheduleSlot) => void
  onSelectCell: (cellStart: number) => void
}

const CELL_PX = (SCHEDULE_CELL_MS / 60_000) * PX_PER_MINUTE
const DAY_PX = CELLS_PER_DAY * CELL_PX
const HOURS = Array.from({ length: 24 }, (_, hour) => hour)
const CELLS = Array.from({ length: CELLS_PER_DAY }, (_, index) => index)
/**
 * 이보다 낮은 블록(36분)은 편성 OTT 칩을 그리지 않는다 — 사용자 웹 편성표 블록과 같은 기준(SD-26·SD-35). 칩은
 * 첫 줄에 자리가 없으면 아래 줄로 내려가는데, 짧은 블록은 그 줄이 블록 밑에 반쯤 걸려 잘린 칩이 보인다(실측).
 */
const SHORT_BELOW_PX = 36

/**
 * 이번 주 주간 표 — 월~일 일곱 칸과 왼쪽 시 눈금(00~23). 1분 = 1px, 고정 높이 스크롤 칸 안에서 요일 머리가
 * 붙어 있고, 처음 그릴 때 지금보다 1시간 앞으로 스크롤한다.
 *
 * - 30분 칸은 넣을 수 있으면 버튼(누르면 넣기 창), 시각 때문에 막혔으면 회색이다. 편성 안의 칸은 블록이 덮는다.
 * - 편성 블록은 요일마다 KST 자정에서 잘라 그린다. 짧은 블록은 글이 잘리고, 전부는 상세 창에 있다.
 * - 블록 첫 줄 작품명 오른쪽에 편성 OTT 칩(「넷플릭스」·「TVING」, SPEC-FDH-409-admin §3.11, SD-35)을 둔다.
 *   36분보다 짧은 블록(조각)에는 칩을 그리지 않는다 — OTT는 상세 창에 있다.
 */
export function WeekGrid({
  week,
  now,
  onSelectSlot,
  onSelectCell,
}: WeekGridProps) {
  const scrollRef = useRef<HTMLDivElement>(null)
  // 처음 그릴 때의 지금만 쓴다 — 시계가 갈 때마다 스크롤을 빼앗지 않는다.
  const [firstMinute] = useState(() => kstMinuteOfDay(now))
  useEffect(() => {
    if (scrollRef.current === null) return
    scrollRef.current.scrollTop = Math.max(0, firstMinute - 60) * PX_PER_MINUTE
  }, [firstMinute])

  const span: ScheduleWeekSpan = {
    weekStart: Date.parse(week.weekStart),
    weekEnd: Date.parse(week.weekEnd),
  }
  const days = weekDayStarts(span.weekStart)
  const todayIndex = todayIndexOf(span.weekStart, now)

  return (
    <div
      ref={scrollRef}
      role="group"
      aria-label={SCHEDULE_MESSAGES.gridLabel}
      className="border-border bg-surface relative h-[640px] overflow-auto rounded-[14px] border"
    >
      <div className="grid min-w-[880px] grid-cols-[44px_repeat(7,minmax(112px,1fr))]">
        <div className="bg-surface border-border sticky top-0 z-20 border-b" />
        {days.map((dayStart, index) => (
          <div
            key={dayStart}
            aria-current={index === todayIndex ? 'date' : undefined}
            className={`border-border sticky top-0 z-20 border-b border-l px-2 py-2.5 text-center text-[11px] font-bold ${
              index === todayIndex
                ? 'bg-brand-coral-tint text-brand-coral'
                : 'bg-surface text-primary'
            }`}
          >
            {kstDay(dayStart)}
          </div>
        ))}

        <div aria-hidden className="relative" style={{ height: DAY_PX }}>
          {HOURS.map((hour) => (
            <span
              key={hour}
              className="text-secondary/70 absolute right-1.5 text-[10px] leading-none"
              style={{ top: hour * 60 * PX_PER_MINUTE + 3 }}
            >
              {String(hour).padStart(2, '0')}
            </span>
          ))}
        </div>

        {days.map((dayStart, index) => (
          <DayColumn
            key={dayStart}
            dayStart={dayStart}
            isToday={index === todayIndex}
            now={now}
            span={span}
            slots={week.slots}
            onSelectSlot={onSelectSlot}
            onSelectCell={onSelectCell}
          />
        ))}
      </div>
    </div>
  )
}

function DayColumn({
  dayStart,
  isToday,
  now,
  span,
  slots,
  onSelectSlot,
  onSelectCell,
}: {
  dayStart: number
  isToday: boolean
  now: number
  span: ScheduleWeekSpan
  slots: CowatchScheduleSlot[]
  onSelectSlot: (slot: CowatchScheduleSlot) => void
  onSelectCell: (cellStart: number) => void
}) {
  return (
    <div className="border-border relative border-l" style={{ height: DAY_PX }}>
      {CELLS.map((index) => {
        const cellStart = dayStart + index * SCHEDULE_CELL_MS
        const state = cellStateOf(cellStart, now, span, slots)
        // 정시 줄은 진하게, 30분 줄은 옅은 점선이다.
        const line =
          index % 2 === 0 ? 'border-border' : 'border-border/60 border-dashed'
        const style = { top: index * CELL_PX, height: CELL_PX }
        return state === 'open' ? (
          <button
            key={index}
            type="button"
            aria-label={cellLabel(cellStart)}
            onClick={() => onSelectCell(cellStart)}
            className={`hover:bg-brand-coral-tint absolute inset-x-0 border-t ${line}`}
            style={style}
          />
        ) : (
          <div
            key={index}
            aria-hidden
            className={`absolute inset-x-0 border-t ${line} ${
              state === 'blocked' ? 'bg-muted' : ''
            }`}
            style={style}
          />
        )
      })}

      {isToday && (
        <div
          aria-hidden
          className="bg-brand-coral pointer-events-none absolute inset-x-0 z-10 h-[2px]"
          style={{ top: kstMinuteOfDay(now) * PX_PER_MINUTE }}
        />
      )}

      {segmentsOfDay(slots, dayStart).map((segment) => (
        <SlotBlock
          key={segment.slot.slotId}
          segment={segment}
          onSelect={onSelectSlot}
        />
      ))}
    </div>
  )
}

function SlotBlock({
  segment,
  onSelect,
}: {
  segment: DaySegment
  onSelect: (slot: CowatchScheduleSlot) => void
}) {
  const { slot } = segment
  const start = Date.parse(slot.startsAt)
  const end = Date.parse(slot.endsAt)
  const title = slotTitle(slot)
  const pill = statusPill(slot.status)
  const tone = slot.scheduledBy === null ? SLOT_TONE.operator : SLOT_TONE.member
  const height = (segment.endMinute - segment.startMinute) * PX_PER_MINUTE
  const isShort = height < SHORT_BELOW_PX
  const meta = [
    episodesText(slot.episodeRange),
    `${kstClock(start)}~${kstClock(end)}`,
  ]
    .filter((part) => part !== null)
    .join(' · ')
  return (
    <button
      type="button"
      aria-label={slotLabel(title, start, end)}
      onClick={() => onSelect(slot)}
      // 줄은 줄어들지 않게 둔다 — 줄어들면 짧은 블록에서 글자가 서로 겹친다(실측). 넘치는 줄은 아래부터
      // 잘리고, 28분 블록에도 첫 줄(작품·상태)은 남는다.
      className={`absolute inset-x-1 z-[5] flex flex-col items-start gap-0.5 overflow-hidden rounded-[6px] border-l-[3px] px-1.5 py-0.5 text-left ${tone} ${
        slot.status === 'ENDED' ? 'opacity-60' : ''
      }`}
      style={{
        top: segment.startMinute * PX_PER_MINUTE,
        height,
      }}
    >
      <span className="flex w-full shrink-0 items-start gap-1">
        {/* 작품명과 편성 OTT 칩(SD-35) — 첫 줄에 칩 자리가 없으면 칩만 작품명 아래 줄로 내려간다. 상태 알약은
            이 묶음 밖이라 늘 첫 줄 오른쪽이고, 묶음이 줄을 바꿔 블록 밖으로 넘치지 않는다. */}
        <span className="flex min-w-0 flex-1 flex-wrap items-center gap-x-1 gap-y-0.5">
          <span className="min-w-0 grow basis-9 truncate text-[11px] leading-[14px] font-bold">
            {title}
          </span>
          {/* 짧은 블록은 내려간 칩이 블록 밑에 반쯤 걸리지 않게 칩을 그리지 않는다. */}
          {!isShort && <SlotOttChip provider={slot.provider} />}
        </span>
        <Pill tone={pill.tone}>{pill.label}</Pill>
      </span>
      <span className="w-full shrink-0 truncate text-[10px] leading-[13px]">
        {meta}
      </span>
      <span className="w-full shrink-0 truncate text-[10px] leading-[13px]">
        {scheduledByText(slot.scheduledBy)}
      </span>
    </button>
  )
}

/**
 * 편성 OTT 칩(SD-35) — 사용자 웹 편성표 블록 칩(SD-26)과 같은 글(「넷플릭스」·「TVING」). 모르는 OTT 값이면
 * 그리지 않는다. 블록 이름(`aria-label`)은 그대로라 읽기 도구는 상세 창에서 OTT를 읽는다.
 */
function SlotOttChip({ provider }: { provider: string }) {
  if (!isProvider(provider)) return null
  return <Pill tone="gray">{providerLabel(provider)}</Pill>
}
