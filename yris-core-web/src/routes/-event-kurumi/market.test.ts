import { describe, expect, it } from 'vitest'
import {
  formatMarketNumber,
  formatMarketTime,
  marketDirection,
  marketMood,
  pickMarketIndices,
} from './market'

describe('오늘의 시장 계산', () => {
  it.each([
    [-2.31, 'bigDown'],
    [-1.5, 'bigDown'],
    [-1.49, 'down'],
    [-0.31, 'down'],
    [-0.3, 'flat'],
    [0, 'flat'],
    [0.3, 'flat'],
    [0.31, 'up'],
    [1.2, 'up'],
    [1.5, 'bigUp'],
  ])('등락률 %s%%의 헤드라인 구간은 %s다', (rate, mood) => {
    expect(marketMood(rate)).toBe(mood)
  })

  it('등락 방향은 전일 대비 값의 부호로 정한다', () => {
    expect(marketDirection(3.1)).toBe('up')
    expect(marketDirection(-47.3)).toBe('down')
    expect(marketDirection(0)).toBe('flat')
  })

  it('지수는 코스피·코스닥 순서로 아는 것만 고르고 모르는 지수는 버린다', () => {
    const picked = pickMarketIndices({
      indices: [
        { code: 'KOSDAQ', value: 742.55, change: 3.1, changeRate: 0.42 },
        { code: 'KOSPI200', value: 340, change: 1, changeRate: 0.3 },
        { code: 'KOSPI', value: 2580.12, change: -47.3, changeRate: -1.8 },
      ],
      marketStatus: 'OPEN',
      asOf: '2026-10-29T05:20:00Z',
    })

    expect(picked.map((index) => index.code)).toStrictEqual(['KOSPI', 'KOSDAQ'])
  })

  it('숫자는 부호 없이 소수 둘째 자리까지, 기준 시각은 기기 시간대와 상관없이 한국 시각으로 쓴다', () => {
    expect(formatMarketNumber(-1.8, 'ko')).toBe('1.80')
    expect(formatMarketNumber(2580.123, 'ko')).toBe('2,580.12')
    expect(formatMarketTime('2026-10-29T05:20:00Z', 'ko')).toBe(
      '10월 29일 14:20',
    )
    // 한국 자정을 넘긴 시각은 날짜도 한국 기준이다.
    expect(formatMarketTime('2026-10-29T15:30:00Z', 'ko')).toBe(
      '10월 30일 00:30',
    )
  })
})
