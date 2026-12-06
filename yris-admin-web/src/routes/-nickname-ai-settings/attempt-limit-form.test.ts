import { describe, expect, it } from 'vitest'
import type { NicknameAiAttemptLimit } from '@/schemas/nickname-ai-attempt-limit'
import {
  attemptLimitDraftsFrom,
  evaluateAttemptLimitForm,
  limitText,
  parseAttemptLimitField,
  windowText,
} from './attempt-limit-form'

/** 거절 시도 한도 입력 칸 — 검사 · 표기 · 바뀐 값 (SPEC-FDH-327-admin-web 케이스 16·17). */

const DEFAULTS: NicknameAiAttemptLimit = {
  maxRejections: { value: 10, configured: false },
  windowMinutes: { value: 60, configured: false },
  defaultValue: { maxRejections: 10, windowMinutes: 60 },
  updatedAt: null,
  updatedBy: null,
}

describe('칸 검사', () => {
  it.each([
    ['maxRejections', '1', 1],
    ['maxRejections', '100', 100],
    ['maxRejections', ' 5 ', 5],
    ['windowMinutes', '1', 1],
    ['windowMinutes', '1440', 1440],
    // 앞의 0은 받는다.
    ['windowMinutes', '060', 60],
  ] as const)('%s 「%s」는 %s로 통과한다', (field, draft, value) => {
    expect(parseAttemptLimitField(field, draft)).toEqual({ ok: true, value })
  })

  it.each([
    ['maxRejections', '0', 'out-of-range'],
    ['maxRejections', '101', 'out-of-range'],
    ['maxRejections', '1.5', 'not-integer'],
    ['maxRejections', '', 'not-integer'],
    ['maxRejections', '-1', 'not-integer'],
    ['maxRejections', '1e1', 'not-integer'],
    ['windowMinutes', '1500', 'out-of-range'],
    ['windowMinutes', '0', 'out-of-range'],
    ['windowMinutes', 'abc', 'not-integer'],
  ] as const)('%s 「%s」는 %s 오류다', (field, draft, error) => {
    expect(parseAttemptLimitField(field, draft)).toEqual({ ok: false, error })
  })
})

describe('표기', () => {
  it.each([
    [1, '1분 10번'],
    [59, '59분 10번'],
    [60, '1시간 10번'],
    [90, '1시간 30분 10번'],
    [1440, '24시간 10번'],
  ])('시간 창 %d분 · 횟수 10 → 「%s」', (minutes, text) => {
    expect(limitText(minutes, 10)).toBe(text)
  })

  it('시간 창만 — 60의 배수는 시간, 60 미만은 분, 그 밖은 시간과 분이다', () => {
    expect(windowText(30)).toBe('30분')
    expect(windowText(120)).toBe('2시간')
    expect(windowText(150)).toBe('2시간 30분')
  })

  it('서버 값으로 칸을 채운다 — 정수가 아니게 와도 그대로 보인다', () => {
    expect(attemptLimitDraftsFrom(DEFAULTS)).toEqual({
      maxRejections: '10',
      windowMinutes: '60',
    })
    expect(
      attemptLimitDraftsFrom({
        ...DEFAULTS,
        maxRejections: { value: 5.5, configured: true },
      }).maxRejections,
    ).toBe('5.5')
  })
})

describe('바뀐 값', () => {
  it('손대지 않았으면 바뀐 값도 본문도 없다', () => {
    expect(
      evaluateAttemptLimitForm(DEFAULTS, attemptLimitDraftsFrom(DEFAULTS)),
    ).toEqual({ errors: {}, change: null, body: null })
  })

  it('한 칸만 바꿔도 본문은 두 칸을 모두 싣고, 「전 → 후」는 두 칸 전체다', () => {
    expect(
      evaluateAttemptLimitForm(DEFAULTS, {
        maxRejections: '5',
        windowMinutes: '060',
      }),
    ).toEqual({
      errors: {},
      change: {
        before: { maxRejections: 10, windowMinutes: 60 },
        after: { maxRejections: 5, windowMinutes: 60 },
      },
      body: { maxRejections: 5, windowMinutes: 60 },
    })
  })

  it('한 칸이라도 틀리면 다른 칸이 바뀌어도 본문이 없다', () => {
    expect(
      evaluateAttemptLimitForm(DEFAULTS, {
        maxRejections: '5',
        windowMinutes: '1500',
      }),
    ).toEqual({
      errors: { windowMinutes: 'out-of-range' },
      change: null,
      body: null,
    })
  })

  it('정수가 아닌 서버 값은 손대지 않아도 「정수 아님」으로 저장을 끈다', () => {
    const limit = {
      ...DEFAULTS,
      maxRejections: { value: 5.5, configured: true },
    }
    expect(
      evaluateAttemptLimitForm(limit, attemptLimitDraftsFrom(limit)),
    ).toEqual({
      errors: { maxRejections: 'not-integer' },
      change: null,
      body: null,
    })
  })
})
