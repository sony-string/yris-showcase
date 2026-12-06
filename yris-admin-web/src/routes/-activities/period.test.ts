import { describe, expect, it } from 'vitest'
import { PERIOD_ORDER_ERROR, toDateRange } from './period'

/**
 * 기간 선택 → `from`/`to` 변환 (SPEC-FDH-144-commands §3 기간 변환 표 · 케이스 21).
 *
 * 기준 시각을 고정해 돌린다 — 로컬 자정을 잡는 규칙이라 실행 시간대에 따라 문자열이 달라지지만,
 * 같은 규칙으로 만든 기대값과 비교하므로 어느 시간대에서도 같은 결과다.
 */

const NOW = new Date(2026, 8, 2, 15, 30)

function localMidnight(year: number, month: number, day: number) {
  return new Date(year, month, day).toISOString()
}

describe('toDateRange', () => {
  it('전체는 아무것도 보내지 않는다', () => {
    expect(toDateRange({ preset: 'all', start: '', end: '' }, NOW)).toEqual({
      from: null,
      to: null,
      error: null,
    })
  })

  it('오늘은 오늘 00:00부터 내일 00:00 전까지다', () => {
    expect(toDateRange({ preset: 'today', start: '', end: '' }, NOW)).toEqual({
      from: localMidnight(2026, 8, 2),
      to: localMidnight(2026, 8, 3),
      error: null,
    })
  })

  it('7일·30일은 오늘을 포함해 N일 전 00:00부터다', () => {
    expect(toDateRange({ preset: '7d', start: '', end: '' }, NOW)).toEqual({
      from: localMidnight(2026, 7, 27),
      to: localMidnight(2026, 8, 3),
      error: null,
    })
    expect(toDateRange({ preset: '30d', start: '', end: '' }, NOW)).toEqual({
      from: localMidnight(2026, 7, 4),
      to: localMidnight(2026, 8, 3),
      error: null,
    })
  })

  it('직접 구간은 시작일 00:00부터 종료일 다음 날 00:00 전까지 — 종료일이 포함된다', () => {
    expect(
      toDateRange(
        { preset: 'custom', start: '2026-08-01', end: '2026-08-15' },
        NOW,
      ),
    ).toEqual({
      from: localMidnight(2026, 7, 1),
      to: localMidnight(2026, 7, 16),
      error: null,
    })
  })

  it('직접 구간에서 한쪽만 채우면 그 쪽만 보낸다', () => {
    expect(
      toDateRange({ preset: 'custom', start: '2026-08-01', end: '' }, NOW),
    ).toEqual({ from: localMidnight(2026, 7, 1), to: null, error: null })
    expect(
      toDateRange({ preset: 'custom', start: '', end: '2026-08-15' }, NOW),
    ).toEqual({ from: null, to: localMidnight(2026, 7, 16), error: null })
  })

  it('시작일이 종료일보다 뒤면 보내지 않고 사유를 돌려준다', () => {
    expect(
      toDateRange(
        { preset: 'custom', start: '2026-08-20', end: '2026-08-15' },
        NOW,
      ),
    ).toEqual({ from: null, to: null, error: PERIOD_ORDER_ERROR })
  })

  it('형식이 어긋난 날짜는 비어 있는 것으로 본다', () => {
    expect(
      toDateRange({ preset: 'custom', start: '2026-13-40', end: '' }, NOW),
    ).toEqual({ from: null, to: null, error: null })
  })
})
