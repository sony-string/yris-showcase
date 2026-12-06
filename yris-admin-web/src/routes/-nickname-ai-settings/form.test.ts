import { describe, expect, it } from 'vitest'
import type { NicknameAiThresholds } from '@/schemas/nickname-ai-thresholds'
import {
  draftsFrom,
  evaluateThresholdForm,
  parseThreshold,
  thresholdText,
} from './form'

/** 기준값 입력 칸 — 검사 · 표기 · 바뀐 칸 계산 (SPEC-FDH-327-admin-web 케이스 6). */

const DEFAULTS: NicknameAiThresholds = {
  inappropriate: { value: 0.7, configured: false },
  political: { value: 0.7, configured: false },
  impersonation: { value: 0.7, configured: false },
  defaultValue: 0.7,
  updatedAt: null,
  updatedBy: null,
}

describe('칸 검사', () => {
  it.each([
    ['0', 0],
    ['1', 1],
    ['0.65', 0.65],
    ['0.7', 0.7],
    ['.5', 0.5],
    [' 0.30 ', 0.3],
    // 끝의 0은 자리로 세지 않는다.
    ['0.700', 0.7],
    ['1.00', 1],
  ])('「%s」는 %s로 통과한다', (draft, value) => {
    expect(parseThreshold(draft)).toEqual({ ok: true, value })
  })

  it.each([
    ['', 'not-number'],
    ['   ', 'not-number'],
    ['abc', 'not-number'],
    ['1e-2', 'not-number'],
    ['0.6.5', 'not-number'],
    ['-0.1', 'out-of-range'],
    ['1.2', 'out-of-range'],
    ['1.01', 'out-of-range'],
    ['2', 'out-of-range'],
    ['0.555', 'too-precise'],
    ['0.655', 'too-precise'],
    ['0.001', 'too-precise'],
  ])('「%s」는 %s 오류다', (draft, error) => {
    expect(parseThreshold(draft)).toEqual({ ok: false, error })
  })
})

describe('표기', () => {
  it('소수 둘째 자리까지 채우고, 더 잘게 저장된 값은 반올림하지 않는다', () => {
    expect(thresholdText(0.7)).toBe('0.70')
    expect(thresholdText(0)).toBe('0.00')
    expect(thresholdText(1)).toBe('1.00')
    expect(thresholdText(0.65)).toBe('0.65')
    expect(thresholdText(0.655)).toBe('0.655')
  })

  it('서버 값으로 칸을 채운다', () => {
    expect(
      draftsFrom({
        ...DEFAULTS,
        political: { value: 0.55, configured: true },
      }),
    ).toEqual({
      inappropriate: '0.70',
      political: '0.55',
      impersonation: '0.70',
    })
  })
})

describe('바뀐 칸', () => {
  it('손대지 않았으면 바뀐 칸이 없고 본문도 없다', () => {
    expect(evaluateThresholdForm(DEFAULTS, draftsFrom(DEFAULTS))).toEqual({
      errors: {},
      changes: [],
      body: null,
    })
  })

  it('바뀐 칸만 질문 순서대로 「전 → 후」를 들고, 본문은 세 값을 모두 싣는다', () => {
    const state = evaluateThresholdForm(DEFAULTS, {
      inappropriate: '0.65',
      political: '0.7',
      impersonation: '0.80',
    })
    expect(state.changes).toEqual([
      { question: 'inappropriate', before: 0.7, after: 0.65 },
      { question: 'impersonation', before: 0.7, after: 0.8 },
    ])
    expect(state.body).toEqual({
      inappropriate: 0.65,
      political: 0.7,
      impersonation: 0.8,
    })
  })

  it('한 칸이라도 틀리면 다른 칸이 바뀌어도 본문이 없다', () => {
    const state = evaluateThresholdForm(DEFAULTS, {
      inappropriate: '0.65',
      political: '1.5',
      impersonation: '0.70',
    })
    expect(state.errors).toEqual({ political: 'out-of-range' })
    expect(state.changes).toEqual([
      { question: 'inappropriate', before: 0.7, after: 0.65 },
    ])
    expect(state.body).toBeNull()
  })

  it('같은 값으로 되돌리면 바뀐 칸이 없다', () => {
    const state = evaluateThresholdForm(DEFAULTS, {
      inappropriate: '0.70',
      political: '0.7',
      impersonation: '0.700',
    })
    expect(state.changes).toEqual([])
    expect(state.body).toBeNull()
  })
})
