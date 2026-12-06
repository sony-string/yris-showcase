import { afterEach, describe, expect, it, vi } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { ensureBootSession } from '@/lib/boot-session'
import { markSessionHint } from '@/lib/session-hint'
import { STORAGE_KEYS } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 부팅 판단 — SPEC-FDH-234-web-refresh §2 「부팅 판단」 · FDH-234 SD-33.
 *
 * RT 쿠키는 HttpOnly라 JS가 볼 수 없다. 부팅은 로그인 흔적(또는 프로필 캐시)이 있을 때만 재발급을
 * 보내고, 없으면 곧바로 비로그인으로 확정한다.
 */

/** refresh 요청 수를 센다 — 응답은 로그인해 둔 브라우저처럼 늘 200이다. */
function countRefreshes() {
  const refresh = { calls: 0 }
  server.use(
    http.post('*/auth/refresh', () => {
      refresh.calls += 1
      return HttpResponse.json({ accessToken: 'boot-token' })
    }),
  )
  return refresh
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('ensureBootSession — 로그인 흔적', () => {
  it('흔적이 없으면 재발급을 보내지 않고 비로그인으로 확정한다', async () => {
    const refresh = countRefreshes()

    await expect(ensureBootSession(true)).resolves.toStrictEqual({
      status: 'rejected',
    })
    expect(refresh.calls).toBe(0)
    expect(useAuthStore.getState()).toMatchObject({
      accessToken: null,
      isSessionResolved: true,
    })
  })

  it('흔적이 있으면 재발급을 보내 로그인 상태로 확정하고 흔적을 지금 시각으로 고쳐 쓴다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.sessionHint, '1')
    const refresh = countRefreshes()
    const before = Date.now()

    await expect(ensureBootSession(true)).resolves.toStrictEqual({
      status: 'renewed',
    })
    expect(refresh.calls).toBe(1)
    expect(useAuthStore.getState()).toMatchObject({
      accessToken: 'boot-token',
      isSessionResolved: true,
    })
    expect(
      Number(window.localStorage.getItem(STORAGE_KEYS.sessionHint)),
    ).toBeGreaterThanOrEqual(before)
  })

  it('흔적 없이 프로필 캐시만 있어도 재발급을 보낸다 — 흔적 도입 전에 로그인해 둔 사용자', async () => {
    window.localStorage.setItem(
      STORAGE_KEYS.profile,
      JSON.stringify({
        nickname: 'meowing',
        nicknameCode: '184233',
        email: 'member01@example.com',
      }),
    )
    const refresh = countRefreshes()

    await expect(ensureBootSession(true)).resolves.toStrictEqual({
      status: 'renewed',
    })
    expect(refresh.calls).toBe(1)
  })

  it('저장소 접근이 예외를 던지면 흔적이 있다고 보고 재발급을 보낸다', async () => {
    vi.spyOn(window, 'localStorage', 'get').mockImplementation(() => {
      throw new DOMException('막힌 저장소', 'SecurityError')
    })
    const refresh = countRefreshes()

    await expect(ensureBootSession(true)).resolves.toStrictEqual({
      status: 'renewed',
    })
    expect(refresh.calls).toBe(1)
  })

  it('auth param 착지(enabled=false)는 흔적이 있어도 재발급을 보내지 않는다', async () => {
    markSessionHint()
    const refresh = countRefreshes()

    await expect(ensureBootSession(false)).resolves.toStrictEqual({
      status: 'rejected',
    })
    expect(refresh.calls).toBe(0)
    expect(useAuthStore.getState().isSessionResolved).toBe(true)
  })
})
