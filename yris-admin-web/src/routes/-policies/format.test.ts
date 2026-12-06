import { describe, expect, it } from 'vitest'
import {
  formatPolicyDate,
  formatPolicyDateTime,
  formatPolicyShort,
} from './format'

/**
 * 시각 서식 3종 (SPEC-FDH-289-admin-fe 케이스 44).
 *
 * 입력 ISO 값은 브라우저 로컬 시각으로 만든다 — 표시 시간대가 로컬이라, 어느 시간대에서 돌려도
 * 같은 글자가 나와야 한다.
 */

const SEPT_FIRST_10AM = new Date(2026, 8, 1, 10, 0).toISOString()
const OCT_SEVENTH_2240 = new Date(2026, 9, 7, 22, 40).toISOString()
const OCT_SEVENTH_0905 = new Date(2026, 9, 7, 9, 5).toISOString()

describe('케이스 44 · 시각 서식', () => {
  it('같은 ISO 값을 세 함수가 §3.5 꼴로 그린다', () => {
    expect(formatPolicyDateTime(SEPT_FIRST_10AM)).toBe('2026. 9. 1. 10:00')
    expect(formatPolicyDate(SEPT_FIRST_10AM)).toBe('2026. 9. 1.')
    expect(formatPolicyShort(OCT_SEVENTH_2240)).toBe('10월 7일 22:40')
  })

  it('시각은 24시간 두 자리다', () => {
    expect(formatPolicyShort(OCT_SEVENTH_0905)).toBe('10월 7일 09:05')
    expect(formatPolicyDateTime(OCT_SEVENTH_0905)).toBe('2026. 10. 7. 09:05')
  })

  it('파싱이 안 되는 값은 받은 그대로 둔다', () => {
    expect(formatPolicyDateTime('not-a-date')).toBe('not-a-date')
    expect(formatPolicyDate('')).toBe('')
    expect(formatPolicyShort('2026-13-45')).toBe('2026-13-45')
  })
})
