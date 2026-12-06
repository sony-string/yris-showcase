import { describe, expect, it } from 'vitest'
import { MOCK_SCHEDULED_ROOMS } from '@/mocks/cowatch-rooms'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import {
  isScheduleSlotStatus,
  scheduleSlotSchema,
  weekScheduleSchema,
} from '@/schemas/cowatch-schedule'

/** 수요일 15:00 KST — 이번 주는 10-26(월) 00:00 KST부터다. */
const WEDNESDAY_AFTERNOON = new Date('2026-10-28T15:00:00+09:00')

describe('weekScheduleSchema', () => {
  it('편성표 목을 파싱한다 — 주 경계는 월요일 00:00 KST를 UTC로 쓴다', () => {
    const parsed = weekScheduleSchema.parse(
      buildMockWeekSchedule(WEDNESDAY_AFTERNOON),
    )

    expect(parsed.weekStart).toBe('2026-10-25T15:00:00Z')
    expect(parsed.weekEnd).toBe('2026-11-01T15:00:00Z')
    expect(parsed.slots.map((slot) => slot.status)).toStrictEqual([
      'ENDED',
      'ENDED',
      'LIVE',
      'OPEN',
      'SCHEDULED',
      'SCHEDULED',
      'SCHEDULED',
      'SCHEDULED',
      'SCHEDULED',
    ])
    expect(
      parsed.slots
        .filter((slot) => slot.roomId !== null)
        .map((slot) => slot.roomId),
    ).toStrictEqual([
      MOCK_SCHEDULED_ROOMS.live.roomId,
      MOCK_SCHEDULED_ROOMS.open.roomId,
    ])
    expect(parsed.slots.some((slot) => slot.scheduledBy === null)).toBe(true)
  })

  it('모르는 상태 값도 파싱하고, 알려진 상태만 가려낸다', () => {
    const [slot] = buildMockWeekSchedule(WEDNESDAY_AFTERNOON).slots
    const parsed = scheduleSlotSchema.parse({ ...slot, status: 'PAUSED' })

    expect(parsed.status).toBe('PAUSED')
    expect(isScheduleSlotStatus(parsed.status)).toBe(false)
    expect(isScheduleSlotStatus('LIVE')).toBe(true)
  })

  it('디스코드 이벤트 ID 키가 없는 응답도 null로 파싱한다', () => {
    const [slot] = buildMockWeekSchedule(WEDNESDAY_AFTERNOON).slots
    const withoutKey: Record<string, unknown> = { ...slot }
    delete withoutKey.discordEventId

    expect(scheduleSlotSchema.parse(withoutKey).discordEventId).toBeNull()
  })

  it('시각 형식이 ISO-8601이 아니면 파싱이 실패한다', () => {
    const [slot] = buildMockWeekSchedule(WEDNESDAY_AFTERNOON).slots

    expect(
      scheduleSlotSchema.safeParse({ ...slot, startsAt: '2026-10-28 21:00' })
        .success,
    ).toBe(false)
  })
})
