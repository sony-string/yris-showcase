import { describe, expect, it } from 'vitest'
import { isGuestPasswordLength } from './tier-identity'

describe('비회원 비밀번호 길이', () => {
  it('서버처럼 코드 포인트로 4~32자를 잰다', () => {
    // 이모지 하나는 UTF-16으로 두 칸이다 — 칸 수로 재면 둘 다 반대로 판정한다.
    expect(isGuestPasswordLength('😀😀')).toBe(false)
    expect(isGuestPasswordLength('😀'.repeat(16))).toBe(true)
    expect(isGuestPasswordLength('1234')).toBe(true)
    expect(isGuestPasswordLength('123')).toBe(false)
    expect(isGuestPasswordLength('a'.repeat(33))).toBe(false)
  })
})
