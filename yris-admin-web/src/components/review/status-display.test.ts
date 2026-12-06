import { describe, expect, it } from 'vitest'
import {
  isUnderReview,
  statusBadgeVariant,
  statusDotVariant,
} from './status-display'

describe('statusDotVariant', () => {
  it('아직 손댈 뷰(초안·검증)는 노랑이다', () => {
    expect(statusDotVariant('draft')).toBe('warning')
    expect(statusDotVariant('validated')).toBe('warning')
  })

  it('검수를 통과한 뷰(승인·게시)는 초록이다', () => {
    expect(statusDotVariant('approved')).toBe('success')
    expect(statusDotVariant('published')).toBe('success')
  })

  it('내려간 뷰는 붉은 톤이다', () => {
    expect(statusDotVariant('hidden')).toBe('error')
  })

  it('계약이 늘린 모르는 상태는 회색으로 눕는다', () => {
    expect(statusDotVariant('suppressed')).toBe('neutral')
  })
})

describe('statusBadgeVariant', () => {
  it('상태 배지 색은 점 규칙과 따로 간다 — 계약 어휘별 색을 그대로 유지한다', () => {
    expect(statusBadgeVariant('draft')).toBe('orange')
    expect(statusBadgeVariant('validated')).toBe('blue')
    expect(statusBadgeVariant('published')).toBe('teal')
  })
})

describe('isUnderReview', () => {
  it('승인 이후 상태의 뷰는 읽기 전용이다', () => {
    expect(isUnderReview('validated')).toBe(true)
    expect(isUnderReview('approved')).toBe(false)
  })
})
