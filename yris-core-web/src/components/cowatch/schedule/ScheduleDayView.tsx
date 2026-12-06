import { useState } from 'react'
import { useLanguage } from '@/hooks/use-language'
import { todayIndexOf, weekDayStarts } from '@/lib/cowatch-schedule-grid'
import {
  formatScheduleDay,
  formatScheduleDayOfMonth,
  formatScheduleWeekday,
  kstMinuteOfDay,
} from '@/lib/cowatch-schedule-time'
import { ScheduleDayColumn } from './ScheduleDayColumn'
import {
  SCHEDULE_DAY_SCROLL_HEIGHT,
  ScheduleDayHeader,
  ScheduleScrollArea,
  ScheduleTimeAxis,
  ScheduleTimetableFrame,
} from './ScheduleTimetable'
import type { ScheduleGridProps } from './ScheduleWeekGrid'

/**
 * 좁은 폭 편성표 — 요일 탭(기본 오늘, 폼에서 돌아오면 고른 칸의 요일)과 그 하루의 세로 시간표. 7칸 주간 표는 휴대폰 폭에서 칸이 너무 좁아
 * 하루씩 본다. 칸·블록 규칙은 PC와 같고, 바닥 안내는 앞 문장만 둔다.
 */
export function ScheduleDayView({
  schedule,
  now,
  focusAt,
  onPickCell,
  onOpenRoom,
  onOpenSlot,
}: ScheduleGridProps) {
  const days = weekDayStarts(schedule)
  const todayIndex = todayIndexOf(schedule, now)
  const [dayIndex, setDayIndex] = useState(() =>
    Math.max(todayIndexOf(schedule, focusAt), 0),
  )
  const dayStart = days[dayIndex] ?? days[0] ?? 0

  return (
    <div className="flex flex-col gap-5">
      <ScheduleDayTabs
        days={days}
        dayIndex={dayIndex}
        todayIndex={todayIndex}
        onSelect={setDayIndex}
      />
      <ScheduleTimetableFrame isShortHint>
        <div className="border-border bg-surface flex justify-center border-b">
          <ScheduleDayHeader
            dayStart={dayStart}
            isToday={dayIndex === todayIndex}
          />
        </div>
        <ScheduleScrollArea
          heightClass={SCHEDULE_DAY_SCROLL_HEIGHT}
          focusMinute={kstMinuteOfDay(focusAt)}
        >
          <div className="grid grid-cols-[2.25rem_minmax(0,1fr)]">
            <ScheduleTimeAxis />
            <ScheduleDayColumn
              key={dayStart}
              dayStart={dayStart}
              schedule={schedule}
              now={now}
              onPickCell={onPickCell}
              onOpenRoom={onOpenRoom}
              onOpenSlot={onOpenSlot}
            />
          </div>
        </ScheduleScrollArea>
      </ScheduleTimetableFrame>
    </div>
  )
}

interface ScheduleDayTabsProps {
  days: readonly number[]
  dayIndex: number
  todayIndex: number
  onSelect: (index: number) => void
}

/**
 * 요일 탭 7개 — 탭마다 요일(굵게)과 날짜 숫자 두 줄이다(일요일이 11/1이면 「1」). 고른 탭은 진한 둥근
 * 네모(r10)에 흰 글자, 나머지는 바탕 없이 둔다. 고르지 않은 오늘 탭은 요일만 코랄이다(표 머리와 같은
 * 표시). 이름은 「목 10/29」처럼 날짜를 다 담는다.
 */
function ScheduleDayTabs({
  days,
  dayIndex,
  todayIndex,
  onSelect,
}: ScheduleDayTabsProps) {
  const language = useLanguage()

  return (
    <div className="grid grid-cols-7">
      {days.map((start, index) => {
        const isSelected = index === dayIndex
        const weekdayTone =
          index === todayIndex ? 'text-brand-coral' : 'text-primary'
        return (
          <button
            key={start}
            type="button"
            aria-pressed={isSelected}
            aria-label={formatScheduleDay(start, language)}
            className={`focus-visible:outline-accent flex h-[46px] cursor-pointer flex-col items-center justify-center gap-0.5 rounded-[10px] focus-visible:outline-2 focus-visible:outline-offset-2 ${
              isSelected ? 'bg-accent text-on-accent' : 'hover:bg-overlay-hover'
            }`}
            onClick={() => onSelect(index)}
          >
            <span
              className={`text-[13px] leading-[18px] font-bold ${isSelected ? '' : weekdayTone}`}
            >
              {formatScheduleWeekday(start, language)}
            </span>
            <span
              className={`text-[11px] leading-[14px] font-medium ${isSelected ? '' : 'text-secondary'}`}
            >
              {formatScheduleDayOfMonth(start)}
            </span>
          </button>
        )
      })}
    </div>
  )
}
