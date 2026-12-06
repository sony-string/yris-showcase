import { describe, expect, it } from 'vitest'
import { describeValueChange, summarizeValue } from './value-summary'

/** 전후 값 요약 규칙 (SPEC-FDH-144-commands §3 · 케이스 21). */
describe('summarizeValue', () => {
  it('키 우선순위에서 처음 있는 키의 값을 쓴다 — 3키 객체에서 display_ko', () => {
    expect(
      summarizeValue({
        entity_id: '21:term:marines',
        display_ko: '해병대',
        is_person: false,
      }),
    ).toBe('해병대')
  })

  it('숫자 값도 문자열로 편다 — {ordinal: 12}는 「12」', () => {
    expect(summarizeValue({ ordinal: 12 })).toBe('12')
  })

  it('null은 값 없음이다', () => {
    expect(summarizeValue(null)).toBeNull()
  })

  it('우선 키가 없으면 값들을 ` · `로 잇는다 — 값 없는 키는 건너뛴다', () => {
    expect(summarizeValue({ text: '루피가 배를 탔다', lang: 'ko' })).toBe(
      '루피가 배를 탔다 · ko',
    )
    expect(summarizeValue({ episode_ordinal: null, is_resolved: false })).toBe(
      'false',
    )
  })

  it('우선 키가 있어도 값이 null이면 다음 후보로 넘어간다', () => {
    expect(summarizeValue({ episode_ordinal: null, url: 'https://x' })).toBe(
      'https://x',
    )
  })

  it('이어 붙인 요약은 100자에서 자른다', () => {
    const long = summarizeValue({ a: 'x'.repeat(80), b: 'y'.repeat(80) })
    expect(long).toHaveLength(101)
    expect(long?.endsWith('…')).toBe(true)
  })
})

describe('describeValueChange', () => {
  it('「전 → 후」 한 줄로 잇는다', () => {
    expect(
      describeValueChange({ display_ko: '해병대' }, { display_ko: '해군' }),
    ).toBe('해병대 → 해군')
  })

  it('한쪽만 비면 그 자리를 —로 둔다', () => {
    expect(describeValueChange(null, { url: 'https://x' })).toBe(
      '— → https://x',
    )
  })

  it('둘 다 비면 줄을 생략한다(null)', () => {
    expect(describeValueChange(null, null)).toBeNull()
  })
})
