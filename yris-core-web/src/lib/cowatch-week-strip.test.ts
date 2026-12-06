import { describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import { formatStripWhen, pickStripSlots } from './cowatch-week-strip'

const t = i18n.getFixedT('ko')
const base = buildMockWeekSchedule(new Date('2026-10-28T12:11:30Z')).slots[0]

function slotAt(startsAt: string, status: string, roomId: string | null) {
  return { ...base, startsAt, status, roomId } satisfies ScheduleSlot
}

describe('로비 편성 띠 편성 고르기', () => {
  it('방이 끝나 예정으로 돌아간 방송 시각 안 편성과 이어진 방 없는 방송 중 편성은 빠진다', () => {
    const now = Date.parse('2026-10-28T12:11:00Z')
    const slots = [
      slotAt('2026-10-28T12:00:00Z', 'SCHEDULED', null),
      slotAt('2026-10-28T12:00:00Z', 'LIVE', null),
      slotAt('2026-10-28T12:00:00Z', 'LIVE', 'r1'),
      slotAt('2026-10-28T12:30:00Z', 'OPEN', 'r2'),
      slotAt('2026-10-28T13:00:00Z', 'SCHEDULED', null),
      slotAt('2026-10-28T11:00:00Z', 'ENDED', null),
    ]

    expect(pickStripSlots(slots, now).map((slot) => slot.roomId)).toEqual([
      'r1',
      'r2',
      null,
    ])
  })

  it('오늘·내일은 KST 날짜로 가른다 — KST 23:50에 본 00:10 편성은 「내일」이다', () => {
    const now = Date.parse('2026-10-28T14:50:00Z')
    const after = slotAt('2026-10-28T15:10:00Z', 'SCHEDULED', null)
    const later = slotAt('2026-10-30T15:10:00Z', 'SCHEDULED', null)

    expect(formatStripWhen(after, now, 'ko', t)).toBe('내일 00:10')
    expect(formatStripWhen(later, now, 'ko', t)).toBe('토 00:10')
  })
})
