import { describe, expect, it, vi } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockGuestCookie } from '@/mocks/guest'
import {
  AccountUnavailableError,
  getAccountView,
  onAccountChange,
  readAccount,
  subscribeAccountView,
} from '@/lib/cowatch/account'
import { getAccessToken } from '@/lib/cowatch/auth/get-access-token'
import { useAuthStore } from '@/stores/auth-store'
import { useGuestSessionStore } from '@/stores/guest-session-store'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { makeAccessToken } from '@/test/cowatch/tokens'

/**
 * 웹 채팅 화면의 계정 신호(확장 `lib/account.ts` 사본) — 웹은 회원 저장소와 비회원 저장소에서 상태를 만든다.
 */

const MEMBER = makeAccessToken({ sub: 'member-1' })
const GUEST_A = makeAccessToken({ sub: 'guest-a' })
const GUEST_B = makeAccessToken({ sub: 'guest-b' })

describe('계정 신호 — 비회원', () => {
  it('회원 토큰이 없고 비회원 토큰이 있으면 guest와 비회원 번호다', async () => {
    useAuthStore.getState().resolveSession()
    useGuestSessionStore.getState().setAccessToken(GUEST_A)

    await expect(readAccount()).resolves.toStrictEqual({
      state: 'guest',
      uid: 'guest-a',
    })
  })

  it('회원 토큰이 있으면 비회원 토큰이 있어도 signed-in이다', async () => {
    useAuthStore.getState().setAccessToken(MEMBER)
    useGuestSessionStore.getState().setAccessToken(GUEST_A)

    await expect(readAccount()).resolves.toStrictEqual({
      state: 'signed-in',
      uid: 'member-1',
    })
  })

  it('비회원 A → 비회원 B·비회원 → 회원은 계정 바뀜으로 알리고 연 방 목록을 비운다', () => {
    const changes = vi.fn()
    onAccountChange(changes)
    subscribeAccountView(() => undefined)
    useAuthStore.getState().resolveSession()
    useGuestSessionStore.getState().setAccessToken(GUEST_A)
    useOpenRoomsStore.getState().show('r_1')

    useGuestSessionStore.getState().setAccessToken(GUEST_B)
    expect(changes).toHaveBeenLastCalledWith(
      { uid: 'guest-b' },
      { uid: 'guest-a' },
    )
    expect(useOpenRoomsStore.getState().rooms).toHaveLength(0)

    useAuthStore.getState().setAccessToken(MEMBER)
    expect(changes).toHaveBeenLastCalledWith(
      { uid: 'member-1' },
      { uid: 'guest-b' },
    )
    expect(getAccountView()).toStrictEqual({
      state: 'signed-in',
      uid: 'member-1',
    })
  })

  it('같은 비회원 토큰을 다시 받으면 계정 바뀜이 아니다', () => {
    const changes = vi.fn()
    onAccountChange(changes)
    useAuthStore.getState().resolveSession()
    useGuestSessionStore.getState().setAccessToken(GUEST_A)

    useGuestSessionStore
      .getState()
      .setAccessToken(makeAccessToken({ sub: 'guest-a', iat: 1 }))

    expect(changes).not.toHaveBeenCalled()
  })
})

describe('getAccessToken — 비회원', () => {
  it('회원 토큰이 없으면 비회원 토큰을 주고 회원 재발급을 부르지 않는다', async () => {
    let refreshCalls = 0
    server.use(
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: MEMBER })
      }),
    )
    useGuestSessionStore.getState().setAccessToken(GUEST_A)

    await expect(getAccessToken()).resolves.toBe(GUEST_A)
    expect(refreshCalls).toBe(0)
  })

  it('거절된 비회원 토큰이면 비회원 쿠키로 다시 받아 새 토큰을 준다', async () => {
    setMockGuestCookie(true)
    useGuestSessionStore.getState().setAccessToken(GUEST_A)

    const token = await getAccessToken({ rejected: GUEST_A })

    expect(token).not.toBe(GUEST_A)
    expect(useGuestSessionStore.getState().accessToken).toBe(token)
  })

  it('비회원 쿠키가 없어 다시 받지 못하면 signed-out이다', async () => {
    useGuestSessionStore.getState().setAccessToken(GUEST_A)

    const error = await getAccessToken({ rejected: GUEST_A }).catch(
      (caught: unknown) => caught,
    )

    expect(error).toBeInstanceOf(AccountUnavailableError)
    expect((error as AccountUnavailableError).state).toBe('signed-out')
  })
})
