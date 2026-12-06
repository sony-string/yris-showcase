import { describe, expect, it } from 'vitest'
import {
  formatLastTurnTime,
  formatResetTime,
} from '@/components/chatbot/chat-time'

/** 패널의 시각 표시 (SPEC-FDH-12-fe-panel §2 「게이지와 소진」 · 대화 목록). 시각은 기기 시간대다. */

const NOW = new Date(2026, 9, 5, 14, 0).getTime()

describe('formatResetTime', () => {
  it('오늘이면 시각만 준다', () => {
    const resetAt = new Date(2026, 9, 5, 15, 12).toISOString()

    expect(formatResetTime(resetAt, NOW, 'ko')).toStrictEqual({
      time: '오후 3:12',
      day: null,
    })
  })

  it('오늘이 아니면 날짜 말을 붙인다', () => {
    const tomorrow = new Date(2026, 9, 6, 15, 12).toISOString()
    const later = new Date(2026, 9, 8, 9, 5).toISOString()

    expect(formatResetTime(tomorrow, NOW, 'ko')).toStrictEqual({
      time: '오후 3:12',
      day: '내일',
    })
    expect(formatResetTime(tomorrow, NOW, 'en')?.day).toBe('tomorrow')
    expect(formatResetTime(later, NOW, 'ko')).toStrictEqual({
      time: '오전 9:05',
      day: '10월 8일',
    })
  })

  it('읽을 수 없는 시각이면 null이다', () => {
    expect(formatResetTime('곧', NOW, 'ko')).toBeNull()
  })
})

describe('formatLastTurnTime', () => {
  const at = (...args: [number, number, number, number, number]) =>
    new Date(...args).toISOString()

  it('1분 안이면 null(「방금」)이고 오늘이면 분 · 시간 전이다', () => {
    expect(formatLastTurnTime(at(2026, 9, 5, 13, 59), NOW - 30_000, 'ko')).toBe(
      null,
    )
    expect(formatLastTurnTime(at(2026, 9, 5, 13, 40), NOW, 'ko')).toBe(
      '20분 전',
    )
    expect(formatLastTurnTime(at(2026, 9, 5, 9, 0), NOW, 'ko')).toBe('5시간 전')
  })

  it('사흘 안이면 날 수로, 그보다 오래면 날짜로 준다', () => {
    expect(formatLastTurnTime(at(2026, 9, 4, 23, 0), NOW, 'ko')).toBe('어제')
    expect(formatLastTurnTime(at(2026, 9, 2, 10, 0), NOW, 'ko')).toBe('3일 전')
    expect(formatLastTurnTime(at(2026, 8, 30, 10, 0), NOW, 'ko')).toBe(
      '9월 30일',
    )
    expect(formatLastTurnTime(at(2026, 8, 30, 10, 0), NOW, 'en')).toBe(
      'September 30',
    )
  })
})
