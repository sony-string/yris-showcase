import { HttpResponse } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { AccountUnavailableError } from '@/lib/account'
import { getAccessToken, retryAuth } from '@/lib/auth/get-access-token'
import { startTokenManager } from '@/lib/auth/token-manager'
import {
  getCookieValue,
  netflixTabSender,
  removeCookie,
  sendMessageFrom,
  setCookie,
} from '@/test/fake-chrome'
import {
  mockRefresh,
  problem,
  refreshOk,
  seedAccount,
  seedAuth,
  storedSession,
} from '@/test/refresh-server'
import { makeAccessToken } from '@/test/tokens'

const NOW = new Date('2026-10-01T12:00:00Z').getTime()

let stop: () => void

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] })
  vi.setSystemTime(NOW)
  stop = startTokenManager()
  setCookie('yris_rt', 'rt-1')
})

afterEach(() => {
  stop()
  vi.useRealTimers()
})

/** 비동기 사슬(쿠키 알림 → 저장소 → 요청)을 끝까지 흘린다. */
async function settle(ms = 50): Promise<void> {
  await vi.advanceTimersByTimeAsync(ms)
}

async function expectAccount(account: unknown): Promise<void> {
  await vi.waitFor(async () =>
    expect((await storedSession()).account).toEqual(account),
  )
}

describe('getAccessToken — 토큰 받기', () => {
  it('만료까지 5분 남은 AT는 서버를 부르지 않고 준다 — #7', async () => {
    const calls = mockRefresh(refreshOk('unused'))
    await seedAuth({ accessToken: 'stored', expiresAt: NOW + 5 * 60_000 })

    await expect(getAccessToken()).resolves.toBe('stored')
    expect(calls.count).toBe(0)
  })

  it('만료까지 20초 남았으면 재발급해 auth와 account를 한 번에 저장한다 — #8', async () => {
    const token = makeAccessToken({ sub: 'user-a' })
    const calls = mockRefresh(refreshOk(token))
    await seedAuth({ accessToken: 'old', expiresAt: NOW + 20_000 })
    const set = vi.spyOn(fakeBrowser.storage.session, 'set')

    await expect(getAccessToken()).resolves.toBe(token)

    expect(calls.count).toBe(1)
    expect(await storedSession()).toEqual({
      auth: { accessToken: token, expiresAt: NOW + 600_000 },
      account: { state: 'signed-in', uid: 'user-a' },
    })
    expect(set).toHaveBeenCalledWith({
      auth: { accessToken: token, expiresAt: NOW + 600_000 },
      account: { state: 'signed-in', uid: 'user-a' },
    })
  })

  it('yris_rt 쿠키가 없으면 요청 없이 로그아웃으로 쓴다 — #9', async () => {
    const calls = mockRefresh(refreshOk('unused'))
    removeCookie('yris_rt')
    await settle()

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )
    expect(calls.count).toBe(0)
    expect(await storedSession()).toEqual({
      auth: undefined,
      account: { state: 'signed-out', uid: null },
    })
  })

  it('만료된 상태에서 세 번 동시에 불러도 재발급은 1건이고 셋 다 같은 AT를 받는다 — #10', async () => {
    const token = makeAccessToken({ sub: 'user-a' })
    const calls = mockRefresh(refreshOk(token))

    const results = await Promise.all([
      getAccessToken(),
      getAccessToken(),
      getAccessToken(),
    ])

    expect(calls.count).toBe(1)
    expect(results).toEqual([token, token, token])
  })

  it('서버 시계가 1시간 앞서도 만료 시각은 받은 시각 + 수명 10분이다 — #11', async () => {
    const serverIat = Math.floor(NOW / 1000) + 3600
    const token = makeAccessToken({
      sub: 'user-a',
      iat: serverIat,
      exp: serverIat + 600,
    })
    mockRefresh(refreshOk(token))

    await getAccessToken()

    expect((await storedSession()).auth).toEqual({
      accessToken: token,
      expiresAt: NOW + 600_000,
    })
  })

  it('200인데 응답 모양이 다르면 연결 실패이고 개발자 기록을 1회 남긴다 — #12', async () => {
    mockRefresh(() => HttpResponse.json({ token: 'x' }))
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('unreachable'),
    )
    expect((await storedSession()).account).toEqual({
      state: 'unreachable',
      uid: null,
    })
    expect(warn).toHaveBeenCalledTimes(1)
  })
})

describe('getAccessToken — 재발급 경합(SD-7)', () => {
  it('401 뒤 0.3초 안에 쿠키가 바뀌면 1회 다시 보내 로그인한다 — #13', async () => {
    const token = makeAccessToken({ sub: 'user-a' })
    const calls = mockRefresh(() => {
      // 웹이 몇 ms 앞서 같은 쿠키로 재발급해 쿠키를 회전시켰다.
      setCookie('yris_rt', 'rt-web')
      return problem(401, 'refresh-rejected')(new Request('http://x'))
    }, refreshOk(token))

    const pending = getAccessToken()
    await settle(300)

    await expect(pending).resolves.toBe(token)
    expect(calls.count).toBe(2)
    expect((await storedSession()).account).toEqual({
      state: 'signed-in',
      uid: 'user-a',
    })
  })

  it('401이고 쿠키가 그대로면 1건만 보내고 auth를 지우고 로그아웃한다 — #14', async () => {
    const calls = mockRefresh(problem(401, 'refresh-rejected'))
    await seedAuth({ accessToken: 'old', expiresAt: NOW - 1 })

    const assertion = expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )
    await settle(300)
    await assertion
    expect(calls.count).toBe(1)
    expect(await storedSession()).toEqual({
      auth: undefined,
      account: { state: 'signed-out', uid: null },
    })
  })

  it('다시 보낸 요청도 401이면 2건 뒤 로그아웃한다 — #15', async () => {
    const calls = mockRefresh(
      () => {
        setCookie('yris_rt', 'rt-web')
        return problem(401, 'refresh-rejected')(new Request('http://x'))
      },
      problem(401, 'refresh-rejected'),
    )

    const assertion = expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )
    await settle(300)
    await assertion
    expect(calls.count).toBe(2)
  })
})

describe('getAccessToken — 결과별 상태', () => {
  it('403 reconsent-required면 auth를 지우고 재동의 필요·uid null로 쓴다 — #16', async () => {
    mockRefresh(problem(403, 'reconsent-required'))
    await seedAuth({ accessToken: 'old', expiresAt: NOW - 1 })

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('reconsent-required'),
    )
    expect(await storedSession()).toEqual({
      auth: undefined,
      account: { state: 'reconsent-required', uid: null },
    })
  })

  it('CORS 거절 403(JSON 아님)은 연결 실패이고 기록에 403과 본문 첫 줄을 남긴다 — #17', async () => {
    mockRefresh(
      () =>
        new HttpResponse('Invalid CORS request\nsecond line', { status: 403 }),
    )
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('unreachable'),
    )
    expect(warn).toHaveBeenCalledWith(
      expect.stringContaining('403 Invalid CORS request'),
    )
    expect(warn.mock.calls[0]?.[0]).not.toContain('second line')
  })

  it('503이면 연결 실패다 — #18', async () => {
    mockRefresh(() => new HttpResponse(null, { status: 503 }))
    vi.spyOn(console, 'warn').mockImplementation(() => {})

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('unreachable'),
    )
    expect((await storedSession()).account).toEqual({
      state: 'unreachable',
      uid: null,
    })
  })

  it('네트워크 오류면 연결 실패다 — #19', async () => {
    mockRefresh(() => HttpResponse.error())
    vi.spyOn(console, 'warn').mockImplementation(() => {})

    await expect(getAccessToken()).rejects.toEqual(
      new AccountUnavailableError('unreachable'),
    )
  })

  it('10초 안에 응답이 없으면 요청을 취소하고 연결 실패다 — #20', async () => {
    let aborted = false
    mockRefresh(
      (request) =>
        new Promise<Response>(() => {
          request.signal.addEventListener('abort', () => (aborted = true))
        }),
    )
    vi.spyOn(console, 'warn').mockImplementation(() => {})

    const pending = getAccessToken()
    const assertion = expect(pending).rejects.toEqual(
      new AccountUnavailableError('unreachable'),
    )
    await settle(10_000)

    await assertion
    expect(aborted).toBe(true)
  })

  it('연결 실패에서 60초가 지나도 다시 보내지 않고, 「다시 시도」에서만 1건 보낸다 — #21', async () => {
    const calls = mockRefresh(() => new HttpResponse(null, { status: 503 }))
    vi.spyOn(console, 'warn').mockImplementation(() => {})
    await getAccessToken().catch(() => {})
    expect(calls.count).toBe(1)

    await settle(60_000)
    expect(calls.count).toBe(1)

    await retryAuth()
    expect(calls.count).toBe(2)
  })

  it('재발급 중에 yris_rt가 지워지면 늦게 온 200을 버리고 로그아웃한다 — #22', async () => {
    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => (release = resolve))
    const token = makeAccessToken({ sub: 'user-a' })
    mockRefresh(async () => {
      await gate
      return HttpResponse.json({ accessToken: token })
    })

    const pending = getAccessToken()
    await settle()
    removeCookie('yris_rt', 'explicit')
    await settle()
    release()

    await expect(pending).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )
    expect(await storedSession()).toEqual({
      auth: undefined,
      account: { state: 'signed-out', uid: null },
    })
  })
})

describe('auth/get-token 처리기', () => {
  it('거절한 AT가 저장값과 같으면 재발급해 새 AT를 준다 — #23', async () => {
    const token = makeAccessToken({ sub: 'user-a' })
    const calls = mockRefresh(refreshOk(token))
    await seedAuth({ accessToken: 'A', expiresAt: NOW + 5 * 60_000 })

    await expect(getAccessToken({ rejected: 'A' })).resolves.toBe(token)
    expect(calls.count).toBe(1)
  })

  it('거절한 AT가 저장값과 다르면 요청 없이 저장된 AT를 준다 — #24', async () => {
    const calls = mockRefresh(refreshOk('unused'))
    await seedAuth({ accessToken: 'B', expiresAt: NOW + 5 * 60_000 })

    await expect(getAccessToken({ rejected: 'A' })).resolves.toBe('B')
    expect(calls.count).toBe(0)
  })

  it('넷플릭스 탭 스크립트가 보낸 토큰 요청에는 응답하지 않는다 — #25', async () => {
    const calls = mockRefresh(refreshOk('unused'))
    await seedAuth({ accessToken: 'stored', expiresAt: NOW + 5 * 60_000 })

    const outcome = await sendMessageFrom(netflixTabSender(), {
      type: 'auth/get-token',
    })

    expect(outcome.responded).toBe(false)
    expect(calls.count).toBe(0)
  })
})

describe('쿠키 감시', () => {
  it('웹 로그아웃(explicit 제거)이면 auth를 지우고 로그아웃한다 — #26', async () => {
    await seedAuth({ accessToken: 'stored', expiresAt: NOW + 5 * 60_000 })
    await seedAccount({ state: 'signed-in', uid: 'user-a' })

    removeCookie('yris_rt', 'explicit')

    await expectAccount({ state: 'signed-out', uid: null })
    expect((await storedSession()).auth).toBeUndefined()
  })

  it('회전(overwrite 제거 뒤 새 값)은 로그아웃이 아니고 요청도 없다 — #27', async () => {
    const calls = mockRefresh(refreshOk('unused'))
    await seedAuth({ accessToken: 'stored', expiresAt: NOW + 5 * 60_000 })
    await seedAccount({ state: 'signed-in', uid: 'user-a' })

    setCookie('yris_rt', 'rt-2')
    await settle()

    expect(await storedSession()).toEqual({
      auth: { accessToken: 'stored', expiresAt: NOW + 5 * 60_000 },
      account: { state: 'signed-in', uid: 'user-a' },
    })
    expect(calls.count).toBe(0)
  })

  it('로그아웃에서 웹이 로그인해 새 값이 심기면 1건 재발급해 로그인한다 — #28', async () => {
    const token = makeAccessToken({ sub: 'user-a' })
    const calls = mockRefresh(refreshOk(token))
    await seedAccount({ state: 'signed-out', uid: null })

    setCookie('yris_rt', 'rt-login')

    await expectAccount({ state: 'signed-in', uid: 'user-a' })
    expect(calls.count).toBe(1)
  })

  it('재동의 필요에서 웹이 동의해 새 값이 심기면 1건 재발급해 로그인한다 — #29', async () => {
    const token = makeAccessToken({ sub: 'user-a' })
    const calls = mockRefresh(refreshOk(token))
    await seedAccount({ state: 'reconsent-required', uid: null })

    setCookie('yris_rt', 'rt-consented')

    await expectAccount({ state: 'signed-in', uid: 'user-a' })
    expect(calls.count).toBe(1)
  })

  it('재동의 필요에서 자기 재발급이 403과 함께 심은 쿠키는 무시해 총 1건이다 — #30', async () => {
    const calls = mockRefresh(() => {
      // core-api는 재동의 필요 응답에도 쿠키를 새로 심는다. 알림은 응답보다 늦게 도착한다.
      setCookie('yris_rt', 'rt-self', { notifyDelayMs: 100 })
      return problem(403, 'reconsent-required')(new Request('http://x'))
    })
    await seedAccount({ state: 'reconsent-required', uid: null })

    await getAccessToken().catch(() => {})
    await settle(1_000)

    expect(calls.count).toBe(1)
    expect(getCookieValue('yris_rt')).toBe('rt-self')
    expect((await storedSession()).account).toEqual({
      state: 'reconsent-required',
      uid: null,
    })
  })

  it('재발급이 진행 중일 때 심긴 새 값은 무시한다 — #31', async () => {
    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => (release = resolve))
    const token = makeAccessToken({ sub: 'user-a' })
    const calls = mockRefresh(async () => {
      await gate
      return HttpResponse.json({ accessToken: token })
    })
    await seedAccount({ state: 'signed-out', uid: null })

    const pending = getAccessToken()
    await settle()
    setCookie('yris_rt', 'rt-web')
    await settle()
    release()
    await pending
    await settle()

    expect(calls.count).toBe(1)
  })

  it('연결 실패에서 새 값이 심겨도 요청하지 않는다 — #32', async () => {
    const calls = mockRefresh(refreshOk('unused'))
    await seedAccount({ state: 'unreachable', uid: null })

    setCookie('yris_rt', 'rt-web')
    await settle()

    expect(calls.count).toBe(0)
  })

  it('다른 이름의 쿠키 변화는 보지 않는다', async () => {
    await seedAccount({ state: 'signed-in', uid: 'user-a' })
    setCookie('other', 'x')
    removeCookie('other')
    await settle()

    expect((await storedSession()).account).toEqual({
      state: 'signed-in',
      uid: 'user-a',
    })
  })
})
