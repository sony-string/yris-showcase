import { describe, expect, it } from 'vitest'
import { maxScoreQuestion, scoreText, scoreTier } from './score'

/**
 * 점수 표시·단계·최고 점수 질문 — 화면 테스트가 지나가지 않는 경계(반올림·부동소수)를 여기서 못 박는다
 * (SPEC-FDH-327-admin-web 케이스 29·30).
 */

describe('점수 표시', () => {
  it.each([
    [0.6587, '0.66'],
    [0.4931, '0.49'],
    [0.1844, '0.18'],
    [0.006, '0.01'],
    // 넷째 자리 반올림 경계가 부동소수로 흔들리지 않는다(0.345 × 100 = 34.4999…).
    [0.345, '0.35'],
    [0, '0.00'],
    [1, '1.00'],
    // 기준값도 같은 표기다(NUMERIC(4,3)).
    [0.2, '0.20'],
    [0.7, '0.70'],
  ])('%d → 「%s」', (score, text) => {
    expect(scoreText(score)).toBe(text)
  })
})

describe('단계 — 그 질문 기준값의 50%·80%', () => {
  it.each([
    // 기준값 0.70 — 주의 35 · 높음 56
    [0.34, 0.7, 'low'],
    [0.3449, 0.7, 'low'],
    [0.35, 0.7, 'caution'],
    [0.55, 0.7, 'caution'],
    [0.5549, 0.7, 'caution'],
    // 화면에 「0.56」으로 보이면 높음이다.
    [0.5599, 0.7, 'high'],
    [0.56, 0.7, 'high'],
    [0.6587, 0.7, 'high'],
    // 기준값 이상은 여기 오지 않는 것이 정상이지만 와도 높음이다.
    [0.71, 0.7, 'high'],
    // 기준값 0.65 — 주의 round(32.5)=33 · 높음 52
    [0.32, 0.65, 'low'],
    [0.33, 0.65, 'caution'],
    [0.52, 0.65, 'high'],
    // 기준값 0.20 — 높음 16. 0.1844는 18이라 높음.
    [0.1844, 0.2, 'high'],
    [0.15, 0.2, 'caution'],
    [0.09, 0.2, 'low'],
    // 기준값 0.57 — 0.57 × 100 = 56.99…여도 주의 경계는 round(28.5)=29다.
    [0.28, 0.57, 'low'],
    [0.29, 0.57, 'caution'],
    // NUMERIC(4,3) 그대로 오는 값.
    [0.35, 0.7, 'caution'],
  ] as const)('점수 %d · 기준값 %d → %s', (score, threshold, tier) => {
    expect(scoreTier(score, threshold)).toBe(tier)
  })

  it('기준값이 0 이하이면 칠하지 않는다', () => {
    expect(scoreTier(0.9, 0)).toBe('low')
    expect(scoreTier(0.9, -0.1)).toBe('low')
  })
})

describe('최고 점수 질문', () => {
  const THRESHOLDS = { inappropriate: 0.7, political: 0.7, impersonation: 0.7 }

  it('점수가 최고 점수와 같은 질문이다', () => {
    expect(
      maxScoreQuestion({
        inappropriate: 0.4127,
        political: 0.0031,
        impersonation: 0.1844,
        maxScore: 0.4127,
        thresholds: { ...THRESHOLDS, impersonation: 0.2 },
      }),
    ).toBe('inappropriate')
  })

  it('같은 점수가 둘이면 기준값이 낮은 쪽이다', () => {
    expect(
      maxScoreQuestion({
        inappropriate: 0.31,
        political: 0.31,
        impersonation: 0.01,
        maxScore: 0.31,
        thresholds: { ...THRESHOLDS, political: 0.4 },
      }),
    ).toBe('political')
    expect(
      maxScoreQuestion({
        inappropriate: 0.31,
        political: 0.01,
        impersonation: 0.31,
        maxScore: 0.31,
        thresholds: { ...THRESHOLDS, inappropriate: 0.4 },
      }),
    ).toBe('inappropriate')
  })

  it('최고 점수와 같은 질문이 없으면 null — 칠하지 않는다', () => {
    expect(
      maxScoreQuestion({
        inappropriate: 0.3,
        political: 0.2,
        impersonation: 0.1,
        maxScore: 0.5,
        thresholds: THRESHOLDS,
      }),
    ).toBeNull()
  })
})
