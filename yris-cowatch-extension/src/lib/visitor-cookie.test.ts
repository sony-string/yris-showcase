import { HttpResponse, http } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { getAccessToken } from '@/lib/auth/get-access-token'
import { getBackgroundToken, startTokenManager } from '@/lib/auth/token-manager'
import { startBackground } from '@/lib/start-background'
import {
  ENSURE_TRIED_KEY,
  VISITOR_ENSURE_TIMEOUT_MS,
  startVisitorCookieKeeper,
} from '@/lib/visitor-cookie'
import { getVisitorId } from '@/lib/visitor-id'
import { server } from '@/mocks/server'
import type { Account } from '@/schemas/account'
import type { GetTokenResponse } from '@/schemas/messages'
import {
  flushMicrotasks,
  removeCookie,
  restartBackground,
  setCookie,
} from '@/test/fake-chrome'
import {
  mockGuest,
  mockRefresh,
  problem,
  refreshOk,
  seedAccount,
  seedAuth,
} from '@/test/refresh-server'
import { setTimeZone } from '@/test/time-zone'
import { makeAccessToken } from '@/test/tokens'

const CORE = 'http://localhost:8080'
const A = '3f2504e0-4f89-41d3-9a0c-0305e82c3301'
const C = '6a1d2e3f-4b5c-4d6e-8f70-819203a4b5c6'
const FRESH = () => Date.now() + 5 * 60_000
const SIGNED_IN: Account = { state: 'signed-in', uid: 'user-a' }
const SIGNED_OUT: Account = { state: 'signed-out', uid: null }

type Reply = (request: Request) => Response | Promise<Response>

/** 발급 요청(`GET /v1/users/me/reading-history`)을 덮고 받은 요청을 모은다. 기본 답은 쿠키를 심는 200. */
function mockEnsure(reply?: Reply): Request[] {
  const requests: Request[] = []
  server.use(
    http.get(`${CORE}/v1/users/me/reading-history`, ({ request }) => {
      requests.push(request.clone())
      if (reply) return reply(request)
      // 브라우저가 응답의 Set-Cookie를 단지에 넣은 것처럼.
      setCookie('yris_vid', A, { path: '/v1' })
      return HttpResponse.json({ items: [] })
    }),
  )
  return requests
}

const stops: (() => void)[] = []
let warn: ReturnType<typeof vi.spyOn>

beforeEach(async () => {
  setTimeZone('Asia/Seoul')
  warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
  setCookie('yris_rt', 'rt-1')
  await seedAuth({ accessToken: 'AT1', expiresAt: FRESH() })
  await seedAccount(SIGNED_IN)
  stops.push(startTokenManager())
})

afterEach(() => {
  for (const stop of stops.splice(0)) stop()
  warn.mockRestore()
  vi.useRealTimers()
})

function startKeeper(
  getToken: () => Promise<GetTokenResponse> = getBackgroundToken,
): void {
  stops.push(startVisitorCookieKeeper(getToken))
}

/** 발급 사슬(계정 읽기 → 표식 → 토큰 → 요청 → 본문)을 끝까지 흘린다. */
async function settle(): Promise<void> {
  for (let i = 0; i < 5; i++) {
    await flushMicrotasks(50)
    await new Promise((resolve) => setTimeout(resolve, 0))
  }
}

async function ensureTried(): Promise<unknown> {
  const stored = await fakeBrowser.storage.session.get(ENSURE_TRIED_KEY)
  return stored[ENSURE_TRIED_KEY]
}

/** 저장소 두 곳의 모든 값을 글로 편다. */
async function dumpStorage(): Promise<string> {
  const session = await fakeBrowser.storage.session.get(null)
  const local = await fakeBrowser.storage.local.get(null)
  return JSON.stringify({ session, local })
}

describe('startVisitorCookieKeeper', () => {
  it('시작 때 로그인이고 쿠키가 있으면 발급 요청이 없다 — #28', async () => {
    setCookie('yris_vid', A, { path: '/v1' })
    const requests = mockEnsure()

    startKeeper()
    await settle()

    expect(requests).toHaveLength(0)
  })

  it('시작 때 로그인이고 쿠키가 없으면 발급 요청 1회 — Bearer·쿠키 포함·번호 헤더 없음, 받은 쿠키가 캐시가 된다 — #29', async () => {
    const requests = mockEnsure()

    startKeeper()
    await settle()

    expect(requests).toHaveLength(1)
    const [request] = requests
    expect(request?.headers.get('Authorization')).toBe('Bearer AT1')
    expect(request?.credentials).toBe('include')
    expect(request?.cache).toBe('no-store')
    expect(request?.headers.has('X-Yris-Visitor-Id')).toBe(false)
    expect(request?.headers.has('X-Yris-No-Track')).toBe(false)
    await expect(getVisitorId()).resolves.toBe(A)
  })

  it('Europe/Paris면 발급 요청에 X-Yris-No-Track: 1을 싣는다 — #29', async () => {
    setTimeZone('Europe/Paris')
    const requests = mockEnsure()

    startKeeper()
    await settle()

    expect(requests[0]?.headers.get('X-Yris-No-Track')).toBe('1')
  })

  it('startBackground가 띄우고 걷는다', async () => {
    for (const stop of stops.splice(0)) stop()
    const requests = mockEnsure()

    const stop = startBackground()
    await settle()
    stop()

    expect(requests).toHaveLength(1)
  })

  it('시작 계기와 로그인 계기가 겹쳐도 발급 요청 1회·재발급 1회다 — #30', async () => {
    await seedAuth({ accessToken: 'OLD', expiresAt: Date.now() - 1 })
    let releaseRefresh: () => void = () => {}
    const refreshGate = new Promise<void>((resolve) => {
      releaseRefresh = resolve
    })
    const token = makeAccessToken({ sub: 'user-a' })
    const refreshes = mockRefresh(async (request) => {
      await refreshGate
      return refreshOk(token)(request)
    })
    const requests = mockEnsure()

    startKeeper()
    await settle()
    // 재발급이 끝나기 전에 계정이 로그아웃 → 로그인으로 바뀐다.
    await seedAccount(SIGNED_OUT)
    await seedAccount(SIGNED_IN)
    await settle()
    releaseRefresh()
    await settle()

    expect(refreshes.count).toBe(1)
    expect(requests).toHaveLength(1)
    expect(requests[0]?.headers.get('Authorization')).toBe(`Bearer ${token}`)
  })

  it('이번 세션에 이미 시도했으면 서비스 워커가 다시 떠도 보내지 않는다 — #31', async () => {
    await fakeBrowser.storage.session.set({ [ENSURE_TRIED_KEY]: true })
    const requests = mockEnsure()

    restartBackground()
    startKeeper()
    await settle()

    expect(requests).toHaveLength(0)
  })

  it.each<Account>([
    { state: 'signed-out', uid: null },
    { state: 'reconsent-required', uid: null },
    { state: 'unreachable', uid: null },
  ])('계정이 $state면 보내지 않는다 — #32', async (account) => {
    await seedAccount(account)
    const refreshes = mockRefresh(refreshOk(makeAccessToken({ sub: 'u' })))
    const requests = mockEnsure()

    startKeeper()
    await settle()

    expect(requests).toHaveLength(0)
    expect(refreshes.count).toBe(0)
    expect(await ensureTried()).toBeUndefined()
  })

  it.each<{ label: string; reply: Reply }>([
    { label: '네트워크 오류', reply: () => HttpResponse.error() },
    {
      label: '5xx',
      reply: () => HttpResponse.json({ status: 503 }, { status: 503 }),
    },
  ])(
    '$label이면 경고 1줄(값 없음)만 남기고 예외 없이 끝나며 토큰 받기는 그대로다 — #33',
    async ({ reply }) => {
      setCookie('yris_vid', 'not-a-uuid', { path: '/v1' })
      const requests = mockEnsure(reply)

      startKeeper()
      await settle()

      expect(requests).toHaveLength(1)
      expect(warn).toHaveBeenCalledTimes(1)
      expect(JSON.stringify(warn.mock.calls)).not.toContain('not-a-uuid')
      await expect(getAccessToken()).resolves.toBe('AT1')
    },
  )

  it('10초 안에 답이 없으면 취소하고 경고 1줄로 끝난다 — #33', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const requests = mockEnsure(() => new Promise<Response>(() => {}))

    startKeeper()
    await vi.advanceTimersByTimeAsync(0)
    expect(requests).toHaveLength(1)
    expect(warn).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(VISITOR_ENSURE_TIMEOUT_MS + 1)

    expect(warn).toHaveBeenCalledTimes(1)
    vi.useRealTimers()
    await expect(getAccessToken()).resolves.toBe('AT1')
  })

  it('토큰이 상태로 오면 경고 1줄만 남기고 보내지 않는다 — #33', async () => {
    const requests = mockEnsure()

    startKeeper(async () => ({ state: 'unreachable' }))
    await settle()

    expect(requests).toHaveLength(0)
    expect(warn).toHaveBeenCalledTimes(1)
  })

  it('받는 사이 회원 쿠키가 거절돼 비회원 토큰이 왔으면 core에 보내지 않고 시도 표식을 걷는다', async () => {
    setCookie('yris_grt', 'grt-1')
    await seedAuth({ accessToken: 'AT1', expiresAt: Date.now() - 1 })
    mockRefresh(problem(401, 'refresh-rejected'))
    mockGuest(refreshOk(makeAccessToken({ sub: 'guest-1' })))
    const requests = mockEnsure()

    startKeeper()
    await vi.waitFor(async () =>
      expect(
        (await fakeBrowser.storage.session.get('account')).account,
      ).toEqual({ state: 'guest', uid: 'guest-1' }),
    )
    await settle()

    expect(requests).toHaveLength(0)
    expect(await ensureTried()).toBeUndefined()
  })

  it('응답 헤더의 번호는 담지 않는다 — 쿠키가 저장되지 않으면 다음 요청에 번호가 없다 — #34', async () => {
    const requests = mockEnsure(() =>
      HttpResponse.json({ items: [] }, { headers: { 'X-Yris-Visitor-Id': C } }),
    )

    startKeeper()
    await settle()

    expect(requests).toHaveLength(1)
    await expect(getVisitorId()).resolves.toBeNull()
    expect(await dumpStorage()).not.toContain(C)
  })

  it('시도 뒤 쿠키가 지워지면(explicit) 다음 로그인 계기에 1회 더 보낸다 — #35', async () => {
    const requests = mockEnsure()
    startKeeper()
    await settle()
    expect(requests).toHaveLength(1)
    expect(await ensureTried()).toBe(true)

    removeCookie('yris_vid', 'explicit', { path: '/v1' })
    await settle()
    expect(await ensureTried()).toBeUndefined()
    await seedAccount(SIGNED_OUT)
    await seedAccount(SIGNED_IN)
    await settle()

    expect(requests).toHaveLength(2)
  })

  it('덮어쓰기 제거 알림은 시도 표식을 지우지 않는다', async () => {
    mockEnsure()
    startKeeper()
    await settle()

    setCookie('yris_vid', A, { path: '/v1' })
    await settle()

    expect(await ensureTried()).toBe(true)
  })

  it('번호 값은 storage.session·storage.local·콘솔 어디에도 남지 않는다 — #36', async () => {
    const log = vi.spyOn(console, 'log').mockImplementation(() => {})
    const info = vi.spyOn(console, 'info').mockImplementation(() => {})
    const error = vi.spyOn(console, 'error').mockImplementation(() => {})
    // 쿠키를 심고 응답 헤더에도 번호를 싣는 5xx — 경고가 나가는 길에서도 값이 새지 않는지 본다.
    mockEnsure(() => {
      setCookie('yris_vid', A, { path: '/v1' })
      return HttpResponse.json(
        { items: [] },
        { status: 500, headers: { 'X-Yris-Visitor-Id': A } },
      )
    })

    startKeeper()
    await settle()
    await getVisitorId()
    removeCookie('yris_vid', 'explicit', { path: '/v1' })
    await settle()
    await seedAccount(SIGNED_OUT)
    await seedAccount(SIGNED_IN)
    await settle()
    await getVisitorId()

    expect(await dumpStorage()).not.toContain(A)
    const printed = JSON.stringify([
      warn.mock.calls,
      log.mock.calls,
      info.mock.calls,
      error.mock.calls,
    ])
    expect(printed).not.toContain(A)
    log.mockRestore()
    info.mockRestore()
    error.mockRestore()
  })
})
