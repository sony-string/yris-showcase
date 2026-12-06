import type { CowatchScheduleSlot } from '@/schemas/cowatch-schedule'
import { SCHEDULE_CELL_MS, isStartAllowed, overlappingSlot } from './rules'
import type { ScheduleWeekSpan } from './rules'
import { DAY_MS } from './time'

/**
 * 주간 표 칸 계산 — 요일 칸(KST 하루)에 걸치는 편성 조각과 30분 칸의 상태. 1분 = 1px(1시간 60px)이다.
 * 칸 판정은 서버 규칙을 화면이 먼저 거르는 것이고, 칸 뒤쪽이 다음 편성과 겹치는지는 회차를 고른 뒤 본다.
 */

export const PX_PER_MINUTE = 1
export const CELLS_PER_DAY = DAY_MS / SCHEDULE_CELL_MS

/** 이번 주 일곱 요일의 00:00(KST) — `weekStart`부터 하루씩. */
export function weekDayStarts(weekStart: number): number[] {
  return Array.from({ length: 7 }, (_, index) => weekStart + index * DAY_MS)
}

/** 지금이 이번 주 몇째 요일인가(월 = 0). 이번 주 밖이면 -1. */
export function todayIndexOf(weekStart: number, now: number): number {
  const index = Math.floor((now - weekStart) / DAY_MS)
  return index >= 0 && index < 7 ? index : -1
}

/** 요일 칸 안에 그릴 편성 조각 — KST 자정을 넘는 편성은 두 요일 칸에 나뉜다. */
export interface DaySegment {
  slot: CowatchScheduleSlot
  /** 그 요일 00:00부터 몇 분 뒤에 시작하는가(앞이 잘렸으면 0). */
  startMinute: number
  endMinute: number
}

/** `dayStart`부터 하루 안에 걸치는 편성 조각 — 하루 밖으로 나간 부분은 자른다. */
export function segmentsOfDay(
  slots: readonly CowatchScheduleSlot[],
  dayStart: number,
): DaySegment[] {
  const dayEnd = dayStart + DAY_MS
  return slots.flatMap((slot) => {
    const from = Math.max(Date.parse(slot.startsAt), dayStart)
    const to = Math.min(Date.parse(slot.endsAt), dayEnd)
    if (to <= from) return []
    return [
      {
        slot,
        startMinute: (from - dayStart) / 60_000,
        endMinute: (to - dayStart) / 60_000,
      },
    ]
  })
}

/**
 * 30분 칸 상태 — `open`(눌러 넣기) · `blocked`(지난 시각·5분 안·이번 주 밖, 회색) · `taken`(넣을 수 있는
 * 시각이지만 이미 편성 안, 편성 블록이 덮는다).
 */
export type CellState = 'open' | 'blocked' | 'taken'

export function cellStateOf(
  cellStart: number,
  now: number,
  week: ScheduleWeekSpan,
  slots: readonly Pick<CowatchScheduleSlot, 'startsAt' | 'endsAt'>[],
): CellState {
  if (!isStartAllowed(cellStart, now, week)) return 'blocked'
  return overlappingSlot(cellStart, null, slots) === undefined
    ? 'open'
    : 'taken'
}
