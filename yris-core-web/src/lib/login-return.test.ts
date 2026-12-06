import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  LOGIN_RETURN_STORAGE_KEY,
  clearLoginReturn,
  consumeLoginReturn,
  saveLoginReturn,
} from '@/lib/login-return'

/**
 * 복귀 기록의 저장·소비 규칙.
 *
 * 이 모듈이 지키는 것은 "여기 적힌 자리로만 간다"다. 같은 탭의 옛 기록·손으로 고친 값·외부 주소는
 * 얼마든지 들어온다 — 어느 경우든 이동하지 않고 기록을 지우는 쪽으로 떨어져야 한다.
 */

afterEach(() => {
  clearLoginReturn()
  vi.useRealTimers()
})

describe('saveLoginReturn · consumeLoginReturn', () => {
  it('저장한 자리를 그대로 돌려준다', () => {
    saveLoginReturn('/cowatch?create=1')

    expect(consumeLoginReturn()).toBe('/cowatch?create=1')
  })

  it('한 번 읽으면 기록이 사라진다', () => {
    saveLoginReturn('/cowatch/rooms/r_00000000000000000000000000000101')

    expect(consumeLoginReturn()).not.toBeNull()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
    expect(consumeLoginReturn()).toBeNull()
  })

  it('11분 지난 기록은 이동 없이 지운다', () => {
    vi.useFakeTimers()
    saveLoginReturn('/cowatch?create=1')
    vi.advanceTimersByTime(11 * 60 * 1000)

    expect(consumeLoginReturn()).toBeNull()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
  })

  // 외부 주소를 저장하면 로그인 직후 사용자를 남의 사이트로 보내는 통로가 된다.
  it('//evil.com 기록은 이동 없이 지운다', () => {
    saveLoginReturn('//evil.com')
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()

    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({ v: 1, to: '//evil.com', savedAt: Date.now() }),
    )
    expect(consumeLoginReturn()).toBeNull()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
  })

  it('깨진 JSON 기록은 이동 없이 지운다', () => {
    window.sessionStorage.setItem(LOGIN_RETURN_STORAGE_KEY, '{not json')
    expect(consumeLoginReturn()).toBeNull()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()

    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({ v: 2, to: '/cowatch', savedAt: Date.now() }),
    )
    expect(consumeLoginReturn()).toBeNull()
  })
})
