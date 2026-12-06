import {
  SCHEDULE_CELL_MS,
  SCHEDULE_DAY_MS,
  SCHEDULE_MIN_LEAD_MS,
} from '@/lib/cowatch-schedule-time'
import type { ScheduleSlot, WeekSchedule } from '@/schemas/cowatch-schedule'

/**
 * 편성표 칸 계산 — 요일 칸(KST 하루)에 걸치는 편성 조각과, 30분 칸을 누를 수 있는지. PC 주간 표와 좁은 폭
 * 하루 표가 같은 규칙을 쓴다. 칸 판정은 서버 규칙(5분 넘게 남음·이번 주 안·다른 편성과 안 겹침)을 화면이
 * 먼저 거르는 것이고, 최종 판정은 서버가 한다.
 */

/** 1시간 = 60px — 1분은 1px이다(Figma 337v2 · 48px 번복). */
export const SCHEDULE_PX_PER_MINUTE = 1
export const SCHEDULE_CELLS_PER_DAY = SCHEDULE_DAY_MS / SCHEDULE_CELL_MS

/** 요일 칸 안에 그릴 편성 조각 — KST 자정을 넘는 편성은 두 요일 칸에 나뉜다. */
export interface DaySegment {
  slot: ScheduleSlot
  /** 그 요일 00:00부터 몇 분 뒤에 시작하는가(잘렸으면 0). */
  startMinute: number
  endMinute: number
}

function spanOf(slot: ScheduleSlot): { start: number; end: number } {
  return { start: Date.parse(slot.startsAt), end: Date.parse(slot.endsAt) }
}

/** `dayStart`(그 요일 00:00 KST)부터 하루 안에 걸치는 편성 조각 — 하루 밖으로 나간 부분은 자른다. */
export function segmentsOfDay(
  slots: readonly ScheduleSlot[],
  dayStart: number,
): DaySegment[] {
  const dayEnd = dayStart + SCHEDULE_DAY_MS
  return slots.flatMap((slot) => {
    const { start, end } = spanOf(slot)
    const from = Math.max(start, dayStart)
    const to = Math.min(end, dayEnd)
    if (Number.isNaN(from) || Number.isNaN(to) || to <= from) return []
    return [
      {
        slot,
        startMinute: (from - dayStart) / 60_000,
        endMinute: (to - dayStart) / 60_000,
      },
    ]
  })
}

/** 이번 주의 일곱 요일 00:00(KST) — 서버가 준 `weekStart`부터 하루씩. */
export function weekDayStarts(schedule: WeekSchedule): number[] {
  const weekStart = Date.parse(schedule.weekStart)
  return Array.from(
    { length: 7 },
    (_, index) => weekStart + index * SCHEDULE_DAY_MS,
  )
}

/** 지금이 이번 주 몇째 요일인가(월 = 0). 이번 주 밖이면 -1. */
export function todayIndexOf(schedule: WeekSchedule, now: number): number {
  const index = Math.floor(
    (now - Date.parse(schedule.weekStart)) / SCHEDULE_DAY_MS,
  )
  return index >= 0 && index < 7 ? index : -1
}

/**
 * 30분 칸을 누를 수 있는가 — 시작이 지금부터 5분 넘게 남았고, 이번 주 안이고, 이미 있는 편성 안이 아니다.
 * 칸 뒤쪽이 다음 편성과 겹치는지는 회차를 고른 뒤 끝 시각으로 따로 본다.
 */
export function isCellSelectable(
  cellStart: number,
  now: number,
  schedule: WeekSchedule,
): boolean {
  return (
    cellStart - now > SCHEDULE_MIN_LEAD_MS &&
    cellStart >= Date.parse(schedule.weekStart) &&
    cellStart < Date.parse(schedule.weekEnd) &&
    !schedule.slots.some((slot) => {
      const { start, end } = spanOf(slot)
      return start <= cellStart && cellStart < end
    })
  )
}

/**
 * 못 누르는 칸을 회색(막은 칸)으로 칠할지 — 시각 때문에 막힌 칸(지난 시각·5분 안·이번 주 밖)과 끝난 편성
 * 밑만 회색이다. 살아 있는 편성에 걸쳐 못 누르는 칸은 흰 채로 둔다 — 편성이 반 칸에서 끝나면(21:52) 남은
 * 자리가 회색 조각으로 보이지 않게(Figma N1).
 */
export function isCellShadedBlocked(
  cellStart: number,
  now: number,
  schedule: WeekSchedule,
): boolean {
  if (
    cellStart - now <= SCHEDULE_MIN_LEAD_MS ||
    cellStart < Date.parse(schedule.weekStart) ||
    cellStart >= Date.parse(schedule.weekEnd)
  ) {
    return true
  }
  return schedule.slots.some((slot) => {
    const { start, end } = spanOf(slot)
    return slot.status === 'ENDED' && start <= cellStart && cellStart < end
  })
}

/** `start` 뒤에 가장 먼저 시작하는 편성 — 고른 범위의 끝 시각이 이 편성을 넘으면 겹친다. */
export function nextSlotAfter(
  start: number,
  slots: readonly ScheduleSlot[],
): ScheduleSlot | undefined {
  let next: ScheduleSlot | undefined
  for (const slot of slots) {
    const startsAt = Date.parse(slot.startsAt)
    if (
      startsAt > start &&
      (next === undefined || startsAt < Date.parse(next.startsAt))
    ) {
      next = slot
    }
  }
  return next
}
