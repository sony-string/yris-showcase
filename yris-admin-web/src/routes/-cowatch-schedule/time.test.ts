import { describe, expect, it } from 'vitest'
import {
  durationText,
  kstClock,
  kstDay,
  kstMinuteOfDay,
  kstWeekStartOf,
  spanText,
  weekRangeText,
} from './time'

/**
 * 편성표 시각 — 기기 시간대와 상관없이 늘 KST(UTC+9 고정)로 읽는다. 입력은 UTC로 적어 둔다.
 */

const utc = (iso: string) => Date.parse(iso)

describe('KST 읽기', () => {
  it('UTC 11:10은 KST 수요일 20:10이다', () => {
    const ms = utc('2026-10-28T11:10:00Z')
    expect(kstClock(ms)).toBe('20:10')
    expect(kstDay(ms)).toBe('수 10/28')
    expect(kstMinuteOfDay(ms)).toBe(20 * 60 + 10)
  })

  it('UTC로는 전날이어도 KST 날짜로 읽는다', () => {
    const ms = utc('2026-10-28T15:30:00Z') // 목 00:30 KST
    expect(kstDay(ms)).toBe('목 10/29')
    expect(kstClock(ms)).toBe('00:30')
  })
})

describe('한 주', () => {
  const monday = utc('2026-10-25T15:00:00Z') // 10/26(월) 00:00 KST

  it('그 주 월요일 00:00(KST)을 찾는다 — 월요일 아침은 UTC로 일요일이어도 그 주다', () => {
    expect(kstWeekStartOf(utc('2026-10-28T11:10:00Z'))).toBe(monday)
    expect(kstWeekStartOf(monday)).toBe(monday)
    expect(kstWeekStartOf(utc('2026-10-25T23:00:00Z'))).toBe(monday)
    expect(kstWeekStartOf(utc('2026-11-01T14:59:59Z'))).toBe(monday)
    expect(kstWeekStartOf(monday - 1)).toBe(monday - 7 * 86_400_000)
  })

  it('머리 칩은 월요일부터 일요일까지다', () => {
    expect(weekRangeText(monday, monday + 7 * 86_400_000)).toBe(
      '10/26 월 – 11/1 일',
    )
  })
})

describe('길이·구간', () => {
  it.each([
    [3120, '52분'],
    [1700, '28분'],
    [6240, '1시간 44분'],
    [7200, '2시간'],
  ])('%i초 → %s', (sec, text) => {
    expect(durationText(sec)).toBe(text)
  })

  it('같은 날이면 끝은 시각만, 자정을 넘으면(정각 포함) 끝에 요일·날짜를 붙인다', () => {
    expect(
      spanText(utc('2026-10-28T12:00:00Z'), utc('2026-10-28T12:52:00Z')),
    ).toBe('수 10/28 21:00 ~ 21:52')
    expect(
      spanText(utc('2026-10-30T14:30:00Z'), utc('2026-10-30T15:26:00Z')),
    ).toBe('금 10/30 23:30 ~ 토 10/31 00:26')
    expect(
      spanText(utc('2026-10-28T14:30:00Z'), utc('2026-10-28T15:00:00Z')),
    ).toBe('수 10/28 23:30 ~ 목 10/29 00:00')
  })

  it('TVING 길이처럼 끝이 초 단위여도 같은 날이면 시각만 붙인다(1,446 + 1,440초 → 22:48:06)', () => {
    expect(
      spanText(utc('2026-10-28T13:00:00Z'), utc('2026-10-28T13:48:06Z')),
    ).toBe('수 10/28 22:00 ~ 22:48')
    expect(
      spanText(utc('2026-10-28T14:30:00Z'), utc('2026-10-28T15:00:06Z')),
    ).toBe('수 10/28 23:30 ~ 목 10/29 00:00')
  })
})
