import { describe, expect, it } from 'vitest'
import type { CowatchScheduleSlot } from '@/schemas/cowatch-schedule'
import { cellStateOf, segmentsOfDay, todayIndexOf, weekDayStarts } from './grid'

/**
 * 주간 표 칸 계산 — 자정에서 자르기, 오늘 요일, 30분 칸 상태.
 */

const at = (kst: string) => Date.parse(`${kst}+09:00`)
const DAY = 86_400_000

const WEEK = {
  weekStart: at('2026-10-26T00:00:00'),
  weekEnd: at('2026-11-02T00:00:00'),
}

function slot(startsAt: string, endsAt: string): CowatchScheduleSlot {
  return {
    slotId: `${startsAt}-slot`,
    startsAt: new Date(at(startsAt)).toISOString(),
    endsAt: new Date(at(endsAt)).toISOString(),
    opensAt: new Date(at(startsAt) - 3_600_000).toISOString(),
    anime: { cowatchTitleId: 12, title: '장송의 프리렌', coverAssetUrl: null },
    episodeRange: {
      start: { cowatchEpisodeId: 528, season: 1, episode: 28 },
      end: { cowatchEpisodeId: 529, season: 2, episode: 1 },
    },
    provider: 'NETFLIX',
    scheduledBy: null,
    status: 'SCHEDULED',
    roomId: null,
    deletable: true,
  }
}

describe('요일', () => {
  it('월요일부터 하루씩 일곱 날', () => {
    const days = weekDayStarts(WEEK.weekStart)
    expect(days).toHaveLength(7)
    expect(days[6]).toBe(at('2026-11-01T00:00:00'))
  })

  it('오늘 요일(월 = 0) — 이번 주 밖이면 -1', () => {
    expect(todayIndexOf(WEEK.weekStart, at('2026-10-28T20:10:00'))).toBe(2)
    expect(todayIndexOf(WEEK.weekStart, WEEK.weekStart - 1)).toBe(-1)
    expect(todayIndexOf(WEEK.weekStart, WEEK.weekEnd)).toBe(-1)
  })
})

describe('자정에서 자르기', () => {
  it('금 23:30 ~ 토 00:26 편성은 금요일 끝 30분과 토요일 앞 26분 두 조각이다', () => {
    const crossing = slot('2026-10-30T23:30:00', '2026-10-31T00:26:00')
    const friday = WEEK.weekStart + 4 * DAY
    expect(segmentsOfDay([crossing], friday)).toEqual([
      { slot: crossing, startMinute: 1410, endMinute: 1440 },
    ])
    expect(segmentsOfDay([crossing], friday + DAY)).toEqual([
      { slot: crossing, startMinute: 0, endMinute: 26 },
    ])
    expect(segmentsOfDay([crossing], friday - DAY)).toEqual([])
  })
})

describe('30분 칸', () => {
  const now = at('2026-10-28T20:10:00')
  const taken = slot('2026-10-28T22:00:00', '2026-10-28T22:52:00')

  it('지난 칸·5분 안 칸·이번 주 밖 칸은 막힘이다', () => {
    expect(cellStateOf(at('2026-10-28T20:00:00'), now, WEEK, [])).toBe(
      'blocked',
    )
    expect(
      cellStateOf(
        at('2026-10-28T20:30:00'),
        at('2026-10-28T20:25:00'),
        WEEK,
        [],
      ),
    ).toBe('blocked')
    expect(cellStateOf(WEEK.weekEnd, now, WEEK, [])).toBe('blocked')
  })

  it('편성 안의 칸은 차 있고, 편성 끝 뒤의 칸은 넣을 수 있다', () => {
    expect(cellStateOf(at('2026-10-28T22:00:00'), now, WEEK, [taken])).toBe(
      'taken',
    )
    expect(cellStateOf(at('2026-10-28T22:30:00'), now, WEEK, [taken])).toBe(
      'taken',
    )
    expect(cellStateOf(at('2026-10-28T23:00:00'), now, WEEK, [taken])).toBe(
      'open',
    )
    expect(cellStateOf(at('2026-10-28T21:30:00'), now, WEEK, [taken])).toBe(
      'open',
    )
  })
})
