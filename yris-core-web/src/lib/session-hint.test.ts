import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  clearSessionHint,
  hasSessionTrace,
  markSessionHint,
} from '@/lib/session-hint'
import { STORAGE_KEYS, clearStoredNamespace } from '@/lib/storage'

/**
 * 로그인 흔적 — SPEC-FDH-234-web-refresh §2 「로그인 흔적」·「부팅 판단」 · §3.3 · FDH-234 SD-33.
 *
 * 저장소 예외는 `window.localStorage` 접근 자체를 막아 재현한다 — 쿠키·사이트 데이터를 막은
 * 브라우저가 실제로 그렇게 던진다.
 */

const PROFILE = JSON.stringify({
  nickname: 'meowing',
  nicknameCode: '184233',
  email: 'member01@example.com',
})

function blockStorage() {
  vi.spyOn(window, 'localStorage', 'get').mockImplementation(() => {
    throw new DOMException('막힌 저장소', 'SecurityError')
  })
}

afterEach(() => {
  vi.restoreAllMocks()
  vi.useRealTimers()
})

describe('hasSessionTrace', () => {
  it('흔적도 프로필 캐시도 없으면 거짓이다', () => {
    expect(hasSessionTrace()).toBe(false)
  })

  it('흔적이 있으면 참이다', () => {
    window.localStorage.setItem(STORAGE_KEYS.sessionHint, '1')
    expect(hasSessionTrace()).toBe(true)
  })

  it('프로필 캐시만 있어도 참이다 — 흔적이 생기기 전에 로그인해 둔 사용자', () => {
    window.localStorage.setItem(STORAGE_KEYS.profile, PROFILE)
    expect(hasSessionTrace()).toBe(true)
  })

  it('다른 `yris.` 키만 있으면 거짓이다', () => {
    window.localStorage.setItem(STORAGE_KEYS.language, 'ko')
    window.localStorage.setItem(STORAGE_KEYS.visitorId, 'visitor-1')
    expect(hasSessionTrace()).toBe(false)
  })

  it('저장소 접근이 예외를 던지면 참이다(보내는 쪽)', () => {
    blockStorage()
    expect(hasSessionTrace()).toBe(true)
  })
})

describe('markSessionHint', () => {
  it('지금 시각(ms)을 문자열로 쓴다', () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(1_760_000_000_123)

    markSessionHint()

    expect(window.localStorage.getItem(STORAGE_KEYS.sessionHint)).toBe(
      '1760000000123',
    )
  })

  it('저장소 접근이 예외를 던져도 삼킨다', () => {
    blockStorage()
    expect(() => markSessionHint()).not.toThrow()
  })
})

describe('clearSessionHint', () => {
  const STARTED_AT = 1_760_000_000_000

  it('흔적이 묶음 시작보다 이르면 흔적과 프로필 캐시를 지우고 다른 키는 둔다', () => {
    window.localStorage.setItem(
      STORAGE_KEYS.sessionHint,
      String(STARTED_AT - 1),
    )
    window.localStorage.setItem(STORAGE_KEYS.profile, PROFILE)
    window.localStorage.setItem(STORAGE_KEYS.language, 'ko')

    clearSessionHint(STARTED_AT)

    expect(window.localStorage.getItem(STORAGE_KEYS.sessionHint)).toBeNull()
    expect(window.localStorage.getItem(STORAGE_KEYS.profile)).toBeNull()
    expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBe('ko')
  })

  it.each([
    ['묶음 시작과 같은 시각', STARTED_AT],
    ['묶음 시작 뒤 시각', STARTED_AT + 1],
  ])(
    '흔적이 %s이면 다른 탭이 그사이 쓴 것이라 둘 다 둔다',
    (_label, recorded) => {
      window.localStorage.setItem(STORAGE_KEYS.sessionHint, String(recorded))
      window.localStorage.setItem(STORAGE_KEYS.profile, PROFILE)

      clearSessionHint(STARTED_AT)

      expect(window.localStorage.getItem(STORAGE_KEYS.sessionHint)).toBe(
        String(recorded),
      )
      expect(window.localStorage.getItem(STORAGE_KEYS.profile)).toBe(PROFILE)
    },
  )

  it.each([
    ['흔적이 없고 프로필 캐시만', null],
    ['흔적이 숫자가 아니면', 'garbage'],
  ])('%s 있으면 지운다', (_label, recorded) => {
    if (recorded !== null) {
      window.localStorage.setItem(STORAGE_KEYS.sessionHint, recorded)
    }
    window.localStorage.setItem(STORAGE_KEYS.profile, PROFILE)

    clearSessionHint(STARTED_AT)

    expect(window.localStorage.getItem(STORAGE_KEYS.sessionHint)).toBeNull()
    expect(window.localStorage.getItem(STORAGE_KEYS.profile)).toBeNull()
  })

  it('저장소 접근이 예외를 던져도 삼킨다', () => {
    blockStorage()
    expect(() => clearSessionHint(STARTED_AT)).not.toThrow()
  })
})

describe('로그아웃·탈퇴의 접두 일괄 삭제', () => {
  it('흔적도 함께 지운다 — 삭제 목록에 따로 넣지 않아도 `yris.` 접두에 걸린다', () => {
    markSessionHint()
    window.localStorage.setItem(STORAGE_KEYS.profile, PROFILE)

    clearStoredNamespace()

    expect(window.localStorage.getItem(STORAGE_KEYS.sessionHint)).toBeNull()
    expect(hasSessionTrace()).toBe(false)
  })
})
