import { HttpResponse } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { AccountUnavailableError } from '@/lib/account'
import { getAccessToken } from '@/lib/auth/get-access-token'
import { startTokenManager } from '@/lib/auth/token-manager'
import {
  flushMicrotasks,
  getCookieValue,
  removeCookie,
  setCookie,
} from '@/test/fake-chrome'
import {
  mockGuest,
  mockRefresh,
  problem,
  refreshOk,
  seedAccount,
  seedAuth,
  storedSession,
} from '@/test/refresh-server'
import { makeAccessToken } from '@/test/tokens'

/**
 * 비회원 토큰 — 회원 쿠키 `yris_rt`가 먼저, 없거나 거절되면 비회원 쿠키 `yris_grt`로 `POST /auth/guest`,
 * 둘 다 없으면 로그아웃. 확장은 비회원을 새로 만들지 않는다(본문 없이 다시 받기만).
 */

const NOW = new Date('2026-10-28T12:00:00Z').getTime()
const GUEST_TOKEN = makeAccessToken({ sub: 'guest-1' })
const MEMBER_TOKEN = makeAccessToken({ sub: 'user-a' })
const GUEST = { state: 'guest', uid: 'guest-1' } as const
const MEMBER = { state: 'signed-in', uid: 'user-a' } as const
const SIGNED_OUT = { state: 'signed-out', uid: null } as const

let stop: () => void

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] })
  vi.setSystemTime(NOW)
  stop = startTokenManager()
})

afterEach(() => {
  stop()
  vi.useRealTimers()
})

async function settle(ms = 50): Promise<void> {
  await vi.advanceTimersByTimeAsync(ms)
}

async function expectAccount(account: unknown): Promise<void> {
  await vi.waitFor(async () =>
    expect((await storedSession()).account).toEqual(account),
  )
}

const guestOk = () => HttpResponse.json({ accessToken: GUEST_TOKEN })

describe('토큰 받기 — 어느 쿠키로 받는가', () => {
  it('회원 쿠키 없이 비회원 쿠키만 있으면 본문 없는 POST /auth/guest로 받아 비회원이 된다', async () => {
    setCookie('yris_grt', 'grt-1')
    const refresh = mockRefresh(refreshOk('unused'))
    const guest = mockGuest(guestOk)

    await expect(getAccessToken()).resolves.toBe(GUEST_TOKEN)

    expect(refresh.count).toBe(0)
    expect(guest.count).toBe(1)
    const request = guest.requests[0]
    expect(request?.method).toBe('POST')
    expect(request?.credentials).toBe('include')
    expect(await request?.text()).toBe('')
    expect(await storedSession()).toEqual({
      auth: { accessToken: GUEST_TOKEN, expiresAt: NOW + 600_000 },
      account: GUEST,
    })
  })

  it('두 쿠키가 다 있으면 회원이 먼저다 — 비회원 요청을 보내지 않는다', async () => {
    setCookie('yris_rt', 'rt-1')
    setCookie('yris_grt', 'grt-1')
    const refresh = mockRefresh(refreshOk(MEMBER_TOKEN))
    const guest = mockGuest(guestOk)

    await expect(getAccessToken()).resolves.toBe(MEMBER_TOKEN)

    expect(refresh.count).toBe(1)
    expect(guest.count).toBe(0)
    expect((await storedSession()).account).toEqual(MEMBER)
  })

  it('두 쿠키가 다 없으면 요청 없이 로그아웃이다 — 비회원을 새로 만들지 않는다', async () => {
    const refresh = mockRefresh(refreshOk('unused'))
    const guest = mockGuest(guestOk)

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )

    expect(refresh.count).toBe(0)
    expect(guest.count).toBe(0)
    expect(await storedSession()).toEqual({
      auth: undefined,
      account: SIGNED_OUT,
    })
  })

  it('회원 쿠키가 거절되면 비회원 쿠키로 같은 비회원이 된다', async () => {
    setCookie('yris_rt', 'rt-stale')
    setCookie('yris_grt', 'grt-1')
    const refresh = mockRefresh(problem(401, 'refresh-rejected'))
    const guest = mockGuest(guestOk)

    const pending = getAccessToken()
    await settle(300)

    await expect(pending).resolves.toBe(GUEST_TOKEN)
    expect(refresh.count).toBe(1)
    expect(guest.count).toBe(1)
    expect((await storedSession()).account).toEqual(GUEST)
  })

  it('회원 쿠키가 거절되고 비회원 쿠키가 없으면 지금처럼 로그아웃이다', async () => {
    setCookie('yris_rt', 'rt-stale')
    mockRefresh(problem(401, 'refresh-rejected'))
    const guest = mockGuest(guestOk)

    const assertion = expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )
    await settle(300)
    await assertion

    expect(guest.count).toBe(0)
  })

  it('비회원 쿠키가 무효(400 age-confirmation-required)면 로그아웃이다', async () => {
    setCookie('yris_grt', 'grt-expired')
    const guest = mockGuest(problem(400, 'age-confirmation-required'))

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )
    expect(guest.count).toBe(1)
    expect(await storedSession()).toEqual({
      auth: undefined,
      account: SIGNED_OUT,
    })
  })

  it('비회원 받기가 503·발급 제한 429면 연결 실패이고 개발자 기록을 남긴다', async () => {
    setCookie('yris_grt', 'grt-1')
    mockGuest(
      () => new HttpResponse(null, { status: 503 }),
      problem(429, 'too-many-requests'),
    )
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('unreachable'),
    )
    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('unreachable'),
    )

    expect((await storedSession()).account).toEqual({
      state: 'unreachable',
      uid: null,
    })
    expect(warn).toHaveBeenCalledWith(expect.stringContaining('503'))
    expect(warn).toHaveBeenCalledWith(expect.stringContaining('429'))
  })

  it('비회원 AT가 만료 30초 안이면 같은 쿠키로 다시 받는다', async () => {
    setCookie('yris_grt', 'grt-1')
    const guest = mockGuest(guestOk)
    await seedAuth({ accessToken: 'old-guest', expiresAt: NOW + 20_000 })
    await seedAccount(GUEST)

    await expect(getAccessToken()).resolves.toBe(GUEST_TOKEN)
    expect(guest.count).toBe(1)
  })

  it('비회원 AT가 401을 받으면 그 AT를 거절로 보내 새로 받는다', async () => {
    setCookie('yris_grt', 'grt-1')
    const guest = mockGuest(guestOk)
    await seedAuth({ accessToken: 'rejected', expiresAt: NOW + 5 * 60_000 })
    await seedAccount(GUEST)

    await expect(getAccessToken({ rejected: 'rejected' })).resolves.toBe(
      GUEST_TOKEN,
    )
    expect(guest.count).toBe(1)
  })
})

/**
 * 쿠키 감시 상태 전이 — 회원 / 비회원 / 로그아웃 × 회원 쿠키·비회원 쿠키의 생김·사라짐.
 * 회원 상태에서 회원 쿠키의 생김(회전)·사라짐(로그아웃 — 비회원 쿠키 없음)은 `token-manager.test.ts` #26~#32.
 */
describe('쿠키 감시 — 상태 전이', () => {
  it('로그아웃 + 비회원 쿠키 생김(웹에서 비회원 참여) → 비회원', async () => {
    const guest = mockGuest(guestOk)
    await seedAccount(SIGNED_OUT)

    setCookie('yris_grt', 'grt-web')

    await expectAccount(GUEST)
    expect(guest.count).toBe(1)
  })

  it('로그아웃(무효한 비회원 쿠키) + 비회원 쿠키 사라짐 → 그대로, 요청 없음', async () => {
    const guest = mockGuest(problem(400, 'age-confirmation-required'))
    setCookie('yris_grt', 'grt-bad')
    await getAccessToken().catch(() => {})
    await settle()
    expect((await storedSession()).account).toEqual(SIGNED_OUT)
    const before = guest.count

    removeCookie('yris_grt', 'expired_overwrite')
    await settle()

    expect((await storedSession()).account).toEqual(SIGNED_OUT)
    expect(guest.count).toBe(before)
  })

  it('비회원 + 회원 쿠키 생김(웹 로그인) → AT가 남아 있어도 회원으로 다시 받는다', async () => {
    setCookie('yris_grt', 'grt-1')
    const refresh = mockRefresh(refreshOk(MEMBER_TOKEN))
    const guest = mockGuest(guestOk)
    await seedAuth({ accessToken: GUEST_TOKEN, expiresAt: NOW + 5 * 60_000 })
    await seedAccount(GUEST)
    await settle()

    setCookie('yris_rt', 'rt-login')

    await expectAccount(MEMBER)
    expect(refresh.count).toBe(1)
    expect(guest.count).toBe(0)
    expect((await storedSession()).auth).toMatchObject({
      accessToken: MEMBER_TOKEN,
    })
  })

  it('비회원 + 비회원 쿠키 사라짐(만료·지움) → 로그아웃하고 AT를 지운다', async () => {
    setCookie('yris_grt', 'grt-1')
    const guest = mockGuest(guestOk)
    await seedAuth({ accessToken: GUEST_TOKEN, expiresAt: NOW + 5 * 60_000 })
    await seedAccount(GUEST)
    await settle()

    removeCookie('yris_grt', 'explicit')

    await expectAccount(SIGNED_OUT)
    expect((await storedSession()).auth).toBeUndefined()
    expect(guest.count).toBe(0)
  })

  it('비회원 + 비회원 쿠키 덮어쓰기(웹이 같은 비회원으로 다시 받음) → 그대로, 요청 없음', async () => {
    setCookie('yris_grt', 'grt-1')
    const guest = mockGuest(guestOk)
    await seedAuth({ accessToken: GUEST_TOKEN, expiresAt: NOW + 5 * 60_000 })
    await seedAccount(GUEST)
    await settle()

    setCookie('yris_grt', 'grt-2')
    await settle()

    expect(await storedSession()).toEqual({
      auth: { accessToken: GUEST_TOKEN, expiresAt: NOW + 5 * 60_000 },
      account: GUEST,
    })
    expect(guest.count).toBe(0)
  })

  it('회원 + 회원 쿠키 사라짐(웹 로그아웃), 비회원 쿠키 있음 → 같은 비회원으로 돌아간다', async () => {
    setCookie('yris_rt', 'rt-1')
    setCookie('yris_grt', 'grt-1')
    const guest = mockGuest(guestOk)
    await seedAuth({ accessToken: MEMBER_TOKEN, expiresAt: NOW + 5 * 60_000 })
    await seedAccount(MEMBER)
    await settle()

    removeCookie('yris_rt', 'explicit')

    await expectAccount(GUEST)
    expect(guest.count).toBe(1)
    expect((await storedSession()).auth).toMatchObject({
      accessToken: GUEST_TOKEN,
    })
  })

  it('회원 + 비회원 쿠키 생김·사라짐 → 회원 그대로, 요청 없음', async () => {
    setCookie('yris_rt', 'rt-1')
    const refresh = mockRefresh(refreshOk('unused'))
    const guest = mockGuest(guestOk)
    await seedAuth({ accessToken: MEMBER_TOKEN, expiresAt: NOW + 5 * 60_000 })
    await seedAccount(MEMBER)
    await settle()

    setCookie('yris_grt', 'grt-web')
    await settle()
    removeCookie('yris_grt', 'explicit')
    await settle()

    expect((await storedSession()).account).toEqual(MEMBER)
    expect(refresh.count).toBe(0)
    expect(guest.count).toBe(0)
  })

  it('연결 실패 + 비회원 쿠키 생김 → 요청하지 않는다(회원 쿠키와 같음)', async () => {
    const guest = mockGuest(guestOk)
    await seedAccount({ state: 'unreachable', uid: null })

    setCookie('yris_grt', 'grt-web')
    await settle()

    expect(guest.count).toBe(0)
  })

  it('재동의 필요 + 비회원 쿠키 생김 → 회원 쿠키가 먼저라 요청하지 않는다', async () => {
    setCookie('yris_rt', 'rt-1')
    const guest = mockGuest(guestOk)
    await seedAccount({ state: 'reconsent-required', uid: null })
    await settle()

    setCookie('yris_grt', 'grt-web')
    await settle()

    expect(guest.count).toBe(0)
  })
})

describe('쿠키 감시 — 받는 중의 경합', () => {
  /** 응답을 붙잡아 두는 비회원 받기 — `release()`까지 답하지 않는다. */
  function gatedGuest() {
    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => (release = resolve))
    const calls = mockGuest(async () => {
      await gate
      return guestOk()
    })
    return { calls, release: () => release() }
  }

  it('비회원으로 받는 중에 웹에서 로그인하면 늦게 온 비회원 응답을 버리고 회원이 된다', async () => {
    setCookie('yris_grt', 'grt-1')
    const refresh = mockRefresh(refreshOk(MEMBER_TOKEN))
    const guest = gatedGuest()

    const pending = getAccessToken()
    await settle()
    setCookie('yris_rt', 'rt-login')
    await settle()
    guest.release()

    await expect(pending).resolves.toBe(MEMBER_TOKEN)
    expect((await storedSession()).account).toEqual(MEMBER)
    expect(refresh.count).toBe(1)
    expect(guest.calls.count).toBe(1)
  })

  it('비회원으로 받는 중에 비회원 쿠키가 사라지면 늦게 온 응답을 버리고 로그아웃한다', async () => {
    setCookie('yris_grt', 'grt-1')
    const guest = gatedGuest()

    const pending = getAccessToken()
    await settle()
    removeCookie('yris_grt', 'explicit')
    await settle()
    guest.release()

    await expect(pending).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )
    expect(await storedSession()).toEqual({
      auth: undefined,
      account: SIGNED_OUT,
    })
  })

  it('회원으로 받는 중에 웹 로그아웃되면 늦게 온 회원 응답을 버리고 비회원이 된다', async () => {
    setCookie('yris_rt', 'rt-1')
    setCookie('yris_grt', 'grt-1')
    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => (release = resolve))
    mockRefresh(async () => {
      await gate
      return HttpResponse.json({ accessToken: MEMBER_TOKEN })
    })
    const guest = mockGuest(guestOk)

    const pending = getAccessToken()
    await settle()
    removeCookie('yris_rt', 'explicit')
    await settle()
    release()

    await expect(pending).resolves.toBe(GUEST_TOKEN)
    expect((await storedSession()).account).toEqual(GUEST)
    expect(guest.count).toBe(1)
  })

  it('비회원 응답을 저장하는 사이(낡음 검사 뒤) 웹에서 로그인하면 끝난 뒤 회원으로 한 번 더 받는다', async () => {
    setCookie('yris_grt', 'grt-1')
    const refresh = mockRefresh(refreshOk(MEMBER_TOKEN))
    mockGuest(guestOk)
    // 비회원 상태를 쓰는 바로 그때 웹 로그인 쿠키가 심긴다.
    const storage = fakeBrowser.storage.session
    const write = storage.set.bind(storage)
    let injected = false
    vi.spyOn(storage, 'set').mockImplementation(async (items) => {
      const { account } = items as { account?: { state?: string } }
      if (account?.state === 'guest' && !injected) {
        injected = true
        setCookie('yris_rt', 'rt-login')
        await flushMicrotasks()
      }
      return write(items)
    })

    await getAccessToken()

    await expectAccount(MEMBER)
    expect(refresh.count).toBe(1)
  })

  it('웹 로그아웃을 알면 비회원 응답이 오기 전이라도 회원 AT를 주지 않고 비회원 AT를 기다려 준다', async () => {
    setCookie('yris_rt', 'rt-1')
    setCookie('yris_grt', 'grt-1')
    const guest = gatedGuest()
    await seedAuth({ accessToken: MEMBER_TOKEN, expiresAt: NOW + 5 * 60_000 })
    await seedAccount(MEMBER)
    await settle()

    removeCookie('yris_rt', 'explicit')
    await settle()
    const pending = getAccessToken()
    await settle()
    guest.release()

    await expect(pending).resolves.toBe(GUEST_TOKEN)
    expect((await storedSession()).account).toEqual(GUEST)
  })

  it('받는 사이 쿠키가 쉬지 않고 바뀌면 세 번 뒤 쿠키가 있어도 연결 실패로 두고 더 보내지 않는다', async () => {
    setCookie('yris_grt', 'grt-0')
    let round = 0
    const guest = mockGuest(() => {
      // 응답마다 비회원 쿠키가 지워졌다 다시 심긴다 — 매번 낡은 응답이 된다.
      round++
      removeCookie('yris_grt', 'explicit')
      setCookie('yris_grt', `grt-${round}`)
      return guestOk()
    })
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('unreachable'),
    )
    await settle(1_000)

    expect(guest.count).toBe(3)
    expect(getCookieValue('yris_grt')).toBe('grt-3')
    expect(await storedSession()).toEqual({
      auth: undefined,
      account: { state: 'unreachable', uid: null },
    })
    expect(warn).toHaveBeenCalledWith(expect.stringContaining('쿠키'))
  })

  it('자기 비회원 받기가 심은 비회원 쿠키 알림은 무시해 총 1건이다', async () => {
    setCookie('yris_grt', 'grt-1')
    const guest = mockGuest(() => {
      // core-api는 다시 받을 때 비회원 쿠키 만료를 14일로 늘려 새로 심는다. 알림은 응답보다 늦게 온다.
      setCookie('yris_grt', 'grt-renewed', { notifyDelayMs: 100 })
      return guestOk()
    })
    await seedAccount(SIGNED_OUT)

    await getAccessToken()
    await settle(1_000)

    expect(guest.count).toBe(1)
    expect(getCookieValue('yris_grt')).toBe('grt-renewed')
    expect((await storedSession()).account).toEqual(GUEST)
  })

  it('비회원 쿠키 무효 응답과 함께 심긴 쿠키 알림이 와도 다시 보내지 않는다', async () => {
    setCookie('yris_grt', 'grt-bad')
    const guest = mockGuest(() => {
      setCookie('yris_grt', 'grt-bad-2', { notifyDelayMs: 100 })
      return problem(400, 'age-confirmation-required')(new Request('http://x'))
    })

    await getAccessToken().catch(() => {})
    await settle(1_000)

    expect(guest.count).toBe(1)
    expect((await storedSession()).account).toEqual(SIGNED_OUT)
  })
})
