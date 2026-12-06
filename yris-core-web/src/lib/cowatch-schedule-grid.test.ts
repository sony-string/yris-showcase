import { describe, expect, it } from 'vitest'
import {
  isCellSelectable,
  isCellShadedBlocked,
} from '@/lib/cowatch-schedule-grid'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import type { ScheduleSlot, WeekSchedule } from '@/schemas/cowatch-schedule'

/** 수 10/28 15:00 KST. */
const NOW = Date.parse('2026-10-28T06:00:00Z')
const MINUTE = 60 * 1000
const HOUR = 60 * MINUTE

/** 목 10/29 21:00~21:52 KST 편성 하나만 있는 주. */
function weekWith(status: string): WeekSchedule {
  const base = buildMockWeekSchedule(new Date(NOW))
  const [first] = base.slots
  if (first === undefined) throw new Error('목 편성표가 비었다')
  const slot: ScheduleSlot = {
    ...first,
    startsAt: '2026-10-29T12:00:00Z',
    endsAt: '2026-10-29T12:52:00Z',
    status,
    roomId: null,
  }
  return { ...base, slots: [slot] }
}

describe('isCellSelectable', () => {
  it('시작까지 정확히 5분 남은 칸은 막히고 5분 넘게 남은 칸은 누를 수 있다', () => {
    const week = weekWith('SCHEDULED')
    expect(isCellSelectable(NOW + 5 * MINUTE, NOW, week)).toBe(false)
    expect(isCellSelectable(NOW + 5 * MINUTE + 1, NOW, week)).toBe(true)
    expect(isCellSelectable(NOW + 6 * MINUTE, NOW, week)).toBe(true)
  })
})

describe('isCellShadedBlocked', () => {
  it('지난 시각과 지금부터 5분 안의 칸은 회색이다', () => {
    const week = weekWith('SCHEDULED')
    expect(isCellShadedBlocked(NOW - HOUR, NOW, week)).toBe(true)
    expect(isCellShadedBlocked(NOW + 5 * MINUTE, NOW, week)).toBe(true)
    expect(isCellShadedBlocked(NOW + 6 * MINUTE, NOW, week)).toBe(false)
    expect(isCellShadedBlocked(NOW + HOUR, NOW, week)).toBe(false)
  })

  it('살아 있는 편성에 걸린 칸은 누를 수 없어도 흰 채로 둔다(21:30 칸에서 21:52에 끝나도)', () => {
    const cell2130 = Date.parse('2026-10-29T12:30:00Z')
    expect(isCellShadedBlocked(cell2130, NOW, weekWith('SCHEDULED'))).toBe(
      false,
    )
  })

  it('끝난 편성 밑의 칸은 회색이다', () => {
    const cell2100 = Date.parse('2026-10-29T12:00:00Z')
    expect(isCellShadedBlocked(cell2100, NOW, weekWith('ENDED'))).toBe(true)
  })
})
