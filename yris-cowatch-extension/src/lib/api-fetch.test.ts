import { HttpResponse, http } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { AccountUnavailableError } from '@/lib/account'
import { apiFetch } from '@/lib/api-fetch'
import { startTokenManager } from '@/lib/auth/token-manager'
import { server } from '@/mocks/server'
import { removeCookie, setCookie } from '@/test/fake-chrome'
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

const COWATCH = 'http://localhost:8082'
const FRESH = () => Date.now() + 5 * 60_000

let stop: () => void

beforeEach(async () => {
  stop = startTokenManager()
  setCookie('yris_rt', 'rt-1')
  await seedAuth({ accessToken: 'A', expiresAt: FRESH() })
  await seedAccount({ state: 'signed-in', uid: 'user-a' })
})

afterEach(() => stop())

/** cowatch 경로를 덮고 받은 요청을 모은다. `Bearer A`면 `statusForA`로 답한다. */
function mockCowatch(path: string, statusForA = 200, statusForOthers = 200) {
  const requests: Request[] = []
  server.use(
    http.all(`${COWATCH}${path}`, ({ request }) => {
      requests.push(request.clone())
      const status =
        request.headers.get('Authorization') === 'Bearer A'
          ? statusForA
          : statusForOthers
      return HttpResponse.json({ ok: status === 200 }, { status })
    }),
  )
  return requests
}

describe('apiFetch', () => {
  it('cowatch 주소+경로에 Bearer만 붙이고 쿠키 없이 보낸다 — #33', async () => {
    const requests = mockCowatch('/v1/participations')

    await apiFetch('cowatch', '/v1/participations')

    const [request] = requests
    expect(request?.url).toBe(`${COWATCH}/v1/participations`)
    expect(request?.credentials).toBe('omit')
    expect([...(request?.headers.entries() ?? [])]).toEqual([
      ['authorization', 'Bearer A'],
    ])
  })

  it('호출한 쪽의 Content-Type은 그대로 싣는다', async () => {
    const requests = mockCowatch('/v1/rooms/r1/join')

    await apiFetch('cowatch', '/v1/rooms/r1/join', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{}',
    })

    expect([...(requests[0]?.headers.entries() ?? [])]).toEqual([
      ['authorization', 'Bearer A'],
      ['content-type', 'application/json'],
    ])
  })

  it('서버가 409를 주면 예외 없이 그 응답을 준다 — #34', async () => {
    mockCowatch('/v1/rooms/r1/join', 409)

    const response = await apiFetch('cowatch', '/v1/rooms/r1/join', {
      method: 'POST',
    })

    expect(response.status).toBe(409)
  })

  it('첫 응답이 401이면 rejected로 새 AT를 받아 1회 다시 보낸다 — #35', async () => {
    const token = makeAccessToken({ sub: 'user-a' })
    const refreshes = mockRefresh(refreshOk(token))
    const requests = mockCowatch('/v1/participations', 401, 200)

    const response = await apiFetch('cowatch', '/v1/participations')

    expect(response.status).toBe(200)
    expect(refreshes.count).toBe(1)
    expect(requests.map((r) => r.headers.get('Authorization'))).toEqual([
      'Bearer A',
      `Bearer ${token}`,
    ])
  })

  it('두 응답이 모두 401이면 401을 주고 계정 상태는 그대로다 — #36', async () => {
    mockRefresh(refreshOk(makeAccessToken({ sub: 'user-a' })))
    mockCowatch('/v1/participations', 401, 401)

    const response = await apiFetch('cowatch', '/v1/participations')

    expect(response.status).toBe(401)
    expect((await storedSession()).account).toEqual({
      state: 'signed-in',
      uid: 'user-a',
    })
  })

  it('세 요청이 같은 AT로 401을 받아도 재발급은 1건이고 셋 다 새 AT로 다시 보낸다 — #37', async () => {
    const token = makeAccessToken({ sub: 'user-a' })
    const refreshes = mockRefresh(refreshOk(token))
    const requests = mockCowatch('/v1/participations', 401, 200)

    const responses = await Promise.all([
      apiFetch('cowatch', '/v1/participations'),
      apiFetch('cowatch', '/v1/participations'),
      apiFetch('cowatch', '/v1/participations'),
    ])

    expect(refreshes.count).toBe(1)
    expect(responses.map((r) => r.status)).toEqual([200, 200, 200])
    const retried = requests.filter(
      (r) => r.headers.get('Authorization') === `Bearer ${token}`,
    )
    expect(retried).toHaveLength(3)
  })

  it('로그아웃이면 요청 없이 AccountUnavailableError를 던진다 — #38', async () => {
    await seedAccount({ state: 'signed-out', uid: null })
    const refreshes = mockRefresh(refreshOk('unused'))
    const requests = mockCowatch('/v1/participations')

    await expect(apiFetch('cowatch', '/v1/participations')).rejects.toEqual(
      new AccountUnavailableError('signed-out'),
    )
    expect(requests).toHaveLength(0)
    expect(refreshes.count).toBe(0)
  })

  it('init.signal을 취소하면 AbortError를 그대로 던진다 — #39', async () => {
    server.use(
      http.get(`${COWATCH}/v1/participations`, () => new Promise(() => {})),
    )
    const controller = new AbortController()

    const pending = apiFetch('cowatch', '/v1/participations', {
      signal: controller.signal,
    })
    const assertion = expect(pending).rejects.toMatchObject({
      name: 'AbortError',
    })
    await new Promise((resolve) => setTimeout(resolve, 10))
    controller.abort()

    await assertion
  })

  it('계정 값이 없으면(크롬 재시작 직후) 재발급 1건 뒤 요청 1건을 보낸다 — #70', async () => {
    await fakeBrowser.storage.session.remove(['auth', 'account'])
    const token = makeAccessToken({ sub: 'user-a' })
    const refreshes = mockRefresh(refreshOk(token))
    const requests = mockCowatch('/v1/participations', 200, 200)

    const response = await apiFetch('cowatch', '/v1/participations')

    expect(response.status).toBe(200)
    expect(refreshes.count).toBe(1)
    expect(requests.map((r) => r.headers.get('Authorization'))).toEqual([
      `Bearer ${token}`,
    ])
  })
})

describe('apiFetch — 비회원', () => {
  const GUEST_AT = makeAccessToken({ sub: 'guest-1' })
  const RENEWED_AT = makeAccessToken({ sub: 'guest-1', iat: 1, exp: 601 })
  let guests: { count: number }

  beforeEach(async () => {
    // 회원 쿠키가 사라지고 비회원 쿠키가 생기면 감시가 비회원으로 받는다(웹 로그아웃 뒤와 같은 자리).
    guests = mockGuest(
      () => HttpResponse.json({ accessToken: GUEST_AT }),
      () => HttpResponse.json({ accessToken: RENEWED_AT }),
    )
    removeCookie('yris_rt')
    setCookie('yris_grt', 'grt-1')
    await vi.waitFor(async () =>
      expect((await storedSession()).account).toEqual({
        state: 'guest',
        uid: 'guest-1',
      }),
    )
  })

  it('비회원이면 cowatch 요청에 비회원 AT를 Bearer로 싣고 쿠키 없이 보낸다', async () => {
    const requests = mockCowatch('/v1/participations')

    const response = await apiFetch('cowatch', '/v1/participations')

    expect(response.status).toBe(200)
    expect(requests[0]?.headers.get('Authorization')).toBe(`Bearer ${GUEST_AT}`)
    expect(requests[0]?.credentials).toBe('omit')
  })

  it('비회원 AT가 cowatch에서 401이면 비회원 쿠키로 새로 받아 1회 다시 보낸다', async () => {
    const refreshes = mockRefresh(refreshOk('unused'))
    const requests: string[] = []
    server.use(
      http.get(`${COWATCH}/v1/participations`, ({ request }) => {
        const auth = request.headers.get('Authorization') ?? ''
        requests.push(auth)
        return HttpResponse.json(
          {},
          { status: auth === `Bearer ${GUEST_AT}` ? 401 : 200 },
        )
      }),
    )
    const before = guests.count

    const response = await apiFetch('cowatch', '/v1/participations')

    expect(response.status).toBe(200)
    expect(requests).toEqual([`Bearer ${GUEST_AT}`, `Bearer ${RENEWED_AT}`])
    expect(guests.count).toBe(before + 1)
    expect(refreshes.count).toBe(0)
  })

  /** core 경로를 덮고 받은 요청을 모은다. */
  function mockCore(path: string, status = 200) {
    const requests: Request[] = []
    server.use(
      http.get(`http://localhost:8080${path}`, ({ request }) => {
        requests.push(request.clone())
        return HttpResponse.json({}, { status })
      }),
    )
    return requests
  }

  it('비회원의 core 요청(가이드 회차 목록)은 Authorization 없이 로그인하지 않은 요청으로 보낸다', async () => {
    const requests = mockCore('/v1/anime/9/episodes')
    const before = guests.count

    const response = await apiFetch('core', '/v1/anime/9/episodes')

    expect(response.status).toBe(200)
    expect(requests).toHaveLength(1)
    expect(requests[0]?.headers.has('Authorization')).toBe(false)
    expect(requests[0]?.credentials).toBe('omit')
    expect(guests.count).toBe(before)
  })

  it('비회원의 core 요청이 401이어도 비회원 토큰을 다시 받지 않고 그 응답을 준다', async () => {
    const requests = mockCore('/v1/anime/9/episodes', 401)
    const before = guests.count

    const response = await apiFetch('core', '/v1/anime/9/episodes')

    expect(response.status).toBe(401)
    expect(requests).toHaveLength(1)
    expect(guests.count).toBe(before)
  })

  it('계정 값이 없을 때(크롬 재시작 직후) 판정이 비회원이면 core 요청에 토큰을 싣지 않는다', async () => {
    await fakeBrowser.storage.session.remove(['auth', 'account'])
    const requests = mockCore('/v1/anime/9/episodes')

    await apiFetch('core', '/v1/anime/9/episodes')

    expect((await storedSession()).account).toEqual({
      state: 'guest',
      uid: 'guest-1',
    })
    expect(requests[0]?.headers.has('Authorization')).toBe(false)
  })
})

describe('apiFetch — 회원 쿠키가 거절돼 받는 사이 비회원이 됨', () => {
  const GUEST_AT = makeAccessToken({ sub: 'guest-1' })

  /** core 경로를 덮고 받은 요청의 `Authorization`(없으면 `null`)을 모은다. `Bearer A`면 `statusForA`. */
  function mockCore(path: string, statusForA = 200) {
    const seen: (string | null)[] = []
    server.use(
      http.get(`http://localhost:8080${path}`, ({ request }) => {
        const auth = request.headers.get('Authorization')
        seen.push(auth)
        return HttpResponse.json(
          {},
          { status: auth === 'Bearer A' ? statusForA : 200 },
        )
      }),
    )
    return seen
  }

  beforeEach(() => {
    // 회원 쿠키는 남아 있지만 서버가 거절한다(다른 곳에서 로그아웃 등). 비회원 쿠키가 있다.
    setCookie('yris_grt', 'grt-1')
    mockRefresh(problem(401, 'refresh-rejected'))
    mockGuest(() => HttpResponse.json({ accessToken: GUEST_AT }))
  })

  it('회원 AT가 만료돼 받았더니 비회원이면 core 요청에 비회원 토큰을 싣지 않는다', async () => {
    await seedAuth({ accessToken: 'A', expiresAt: Date.now() - 1 })
    const seen = mockCore('/v1/chat/conversation/9')

    await apiFetch('core', '/v1/chat/conversation/9')

    expect((await storedSession()).account).toEqual({
      state: 'guest',
      uid: 'guest-1',
    })
    expect(seen).toEqual([null])
  })

  it('회원 AT가 core에서 401이라 다시 받았더니 비회원이면 토큰 없이 다시 보낸다', async () => {
    const seen = mockCore('/v1/anime/9/episodes', 401)

    const response = await apiFetch('core', '/v1/anime/9/episodes')

    expect(response.status).toBe(200)
    expect(seen).toEqual(['Bearer A', null])
  })

  it('같은 상황의 cowatch 요청은 비회원 토큰을 싣는다', async () => {
    await seedAuth({ accessToken: 'A', expiresAt: Date.now() - 1 })
    const requests = mockCowatch('/v1/participations')

    await apiFetch('cowatch', '/v1/participations')

    expect(requests[0]?.headers.get('Authorization')).toBe(`Bearer ${GUEST_AT}`)
  })
})

describe('apiFetch — 실을 토큰이 비회원 토큰이면 core에 싣지 않는다', () => {
  it('계정은 회원으로 읽혔어도 받은 AT의 kind가 GUEST면 core에는 토큰 없이, cowatch에는 그대로 싣는다', async () => {
    const guestToken = makeAccessToken({ sub: 'guest-1', kind: 'GUEST' })
    await seedAuth({ accessToken: guestToken, expiresAt: FRESH() })
    const core: (string | null)[] = []
    server.use(
      http.get(
        'http://localhost:8080/v1/chat/conversation/9',
        ({ request }) => {
          core.push(request.headers.get('Authorization'))
          return HttpResponse.json({})
        },
      ),
    )
    const cowatch = mockCowatch('/v1/participations')

    await apiFetch('core', '/v1/chat/conversation/9')
    await apiFetch('cowatch', '/v1/participations')

    expect((await storedSession()).account).toEqual({
      state: 'signed-in',
      uid: 'user-a',
    })
    expect(core).toEqual([null])
    expect(cowatch[0]?.headers.get('Authorization')).toBe(
      `Bearer ${guestToken}`,
    )
  })
})
