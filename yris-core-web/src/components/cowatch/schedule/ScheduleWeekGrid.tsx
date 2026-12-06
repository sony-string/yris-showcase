import { todayIndexOf, weekDayStarts } from '@/lib/cowatch-schedule-grid'
import { kstMinuteOfDay } from '@/lib/cowatch-schedule-time'
import type { ScheduleDayColumnProps } from './ScheduleDayColumn'
import { ScheduleDayColumn } from './ScheduleDayColumn'
import {
  SCHEDULE_WEEK_SCROLL_HEIGHT,
  ScheduleDayHeader,
  ScheduleScrollArea,
  ScheduleTimeAxis,
  ScheduleTimetableFrame,
} from './ScheduleTimetable'

/** 눈금 칸 36 + 요일 7칸 — 머리 줄과 본문이 같은 열을 쓴다. */
const COLUMNS = 'grid grid-cols-[2.25rem_repeat(7,minmax(0,1fr))]'

export interface ScheduleGridProps extends Omit<
  ScheduleDayColumnProps,
  'dayStart'
> {
  /** 처음 열 때 보일 시각(밀리초) — 보통 지금, 폼에서 돌아오면 고른 칸. */
  focusAt: number
}

/**
 * PC 주간 편성표 — 월~일 7칸 × 0~24시. 요일 머리는 스크롤해도 위에 붙어 있고, 맨 아래에 두 문장 안내가 있다.
 */
export function ScheduleWeekGrid({
  schedule,
  now,
  focusAt,
  onPickCell,
  onOpenRoom,
  onOpenSlot,
}: ScheduleGridProps) {
  const days = weekDayStarts(schedule)
  const todayIndex = todayIndexOf(schedule, now)

  return (
    <ScheduleTimetableFrame isShortHint={false}>
      <ScheduleScrollArea
        heightClass={SCHEDULE_WEEK_SCROLL_HEIGHT}
        focusMinute={kstMinuteOfDay(focusAt)}
      >
        <div
          className={`${COLUMNS} border-border bg-surface sticky top-0 z-10 border-b`}
        >
          <span />
          {days.map((dayStart, index) => (
            <ScheduleDayHeader
              key={dayStart}
              dayStart={dayStart}
              isToday={index === todayIndex}
            />
          ))}
        </div>
        <div className={COLUMNS}>
          <ScheduleTimeAxis />
          {days.map((dayStart) => (
            <ScheduleDayColumn
              key={dayStart}
              dayStart={dayStart}
              schedule={schedule}
              now={now}
              onPickCell={onPickCell}
              onOpenRoom={onOpenRoom}
              onOpenSlot={onOpenSlot}
            />
          ))}
        </div>
      </ScheduleScrollArea>
    </ScheduleTimetableFrame>
  )
}
