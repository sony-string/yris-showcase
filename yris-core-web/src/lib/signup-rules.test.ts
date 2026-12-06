import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  defaultCountryCode,
  isAtLeastFourteen,
  referenceToday,
} from '@/lib/signup-rules'

/**
 * 화면 판정 규칙 — SPEC-FDH-128-fe §4 케이스 3·4·19.
 *
 * 경계값은 api SPEC §3.6 표에서 그대로 가져왔다. 서버 케이스 3~5와 **같은 값**이라야 두 벌
 * 규칙이 갈렸을 때 어느 한쪽 테스트가 먼저 깨진다(ARCH §7).
 */

afterEach(() => {
  vi.useRealTimers()
})

describe('isAtLeastFourteen', () => {
  const today = '2026-09-17'

  it('14번째 생일 다음 날부터 통과한다', () => {
    expect(isAtLeastFourteen('2012-09-16', today)).toBe(true)
  })

  it('14번째 생일 당일은 미달이다 — 서울보다 뒤처진 시간대에서는 아직 생일 전이다(SD-31)', () => {
    expect(isAtLeastFourteen('2012-09-17', today)).toBe(false)
  })

  it('14번째 생일 하루 전은 미달이다', () => {
    expect(isAtLeastFourteen('2012-09-18', today)).toBe(false)
  })

  it('2월 29일생은 평년 2월 28일이 14번째 생일이라 3월 1일부터 통과한다', () => {
    expect(isAtLeastFourteen('2012-02-29', '2026-03-01')).toBe(true)
    expect(isAtLeastFourteen('2012-02-29', '2026-02-28')).toBe(false)
  })

  it('연말 생일은 다음 해 1월 1일부터 통과한다', () => {
    expect(isAtLeastFourteen('2012-12-31', '2027-01-01')).toBe(true)
    expect(isAtLeastFourteen('2012-12-31', '2026-12-31')).toBe(false)
  })

  it('기준일보다 뒤인 생년월일은 미달이다', () => {
    expect(isAtLeastFourteen('2026-09-18', today)).toBe(false)
  })
})

describe('referenceToday', () => {
  it('브라우저 로컬 날짜가 아니라 서울 기준일을 돌려준다', () => {
    // 서울 2026-09-17 00:30 = UTC 2026-09-16 15:30. 브라우저가 UTC-10이면 로컬은 아직 09-16이다.
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-09-16T15:30:00Z'))

    expect(referenceToday()).toBe('2026-09-17')
  })
})

describe('defaultCountryCode', () => {
  it('로캘의 지역 서브태그를 대문자로 쓴다', () => {
    expect(defaultCountryCode('ko-KR')).toBe('KR')
    expect(defaultCountryCode('en-us')).toBe('US')
  })

  it('지역 서브태그를 유추할 수 없으면 응답 안 함(ZZ)이다', () => {
    expect(defaultCountryCode('en')).toBe('ZZ')
    // `419`는 UN M.49 지역 코드라 영문 2자가 아니다 — 건너뛰고 남는 것이 없다.
    expect(defaultCountryCode('es-419')).toBe('ZZ')
    expect(defaultCountryCode(undefined)).toBe('ZZ')
  })
})
