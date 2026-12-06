import { describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockGuestCookie } from '@/mocks/guest'
import {
  ApiError,
  apiRequest,
  ensureGuestSession,
  renewGuestSession,
  startGuestSession,
} from '@/lib/api-client'
import { COWATCH_API_BASE_URL } from '@/lib/cowatch-launch'
import { useAuthStore } from '@/stores/auth-store'
import { useGuestSessionStore } from '@/stores/guest-session-store'
import { makeAccessToken } from '@/test/cowatch/tokens'

/**
 * 공용 fetch 래퍼의 같이보기 비회원 토큰 — 비회원 토큰 받기(`POST /auth/guest`), 같이보기 요청에 싣기, 만료
 * 30초 전 다시 받기, 401 뒤 비회원 쿠키로 다시 받기.
 */

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', instance: '/mock' },
    { status },
  )
}

const GUEST_TOKEN = makeAccessToken({ sub: 'guest-1' })

/** 같이보기 보호 경로 하나 — 받은 Authorization을 모은다. */
function captureCowatchAuth(reply: (call: number) => Response) {
  const seen: (string | null)[] = []
  server.use(
    http.get(`${COWATCH_API_BASE_URL}/v1/rooms/r1`, ({ request }) => {
      seen.push(request.headers.get('Authorization'))
      return reply(seen.length)
    }),
  )
  return seen
}

/** `POST /auth/guest`의 본문과 자격 증명을 모은다. */
function captureGuestRequests() {
  const bodies: (string | null)[] = []
  server.events.on('request:start', ({ request }) => {
    if (new URL(request.url).pathname !== '/auth/guest') return
    void request
      .clone()
      .text()
      .then((text) => bodies.push(text === '' ? null : text))
  })
  return bodies
}

describe('startGuestSession·renewGuestSession', () => {
  it('비회원 쿠키가 없으면 본문 없는 요청은 age-required이고 확인과 함께 보내면 비회원 토큰을 받는다', async () => {
    const bodies = captureGuestRequests()

    await expect(renewGuestSession()).resolves.toBe('age-required')
    expect(useGuestSessionStore.getState().accessToken).toBeNull()

    await expect(startGuestSession()).resolves.toBe('issued')
    expect(useGuestSessionStore.getState().accessToken).not.toBeNull()
    await expect
      .poll(() => bodies)
      .toStrictEqual([null, JSON.stringify({ ageConfirmed: true })])
    server.events.removeAllListeners('request:start')
  })

  it('비회원 쿠키가 있으면 본문 없이 같은 비회원 토큰을 받고 회원 토큰은 건드리지 않는다', async () => {
    setMockGuestCookie(true)

    await expect(renewGuestSession()).resolves.toBe('issued')

    expect(useGuestSessionStore.getState().accessToken).not.toBeNull()
    expect(useAuthStore.getState().accessToken).toBeNull()
  })

  it('비회원 토큰 요청은 core로 자격 증명을 싣고 나간다', async () => {
    const seen: { origin: string; credentials: RequestCredentials }[] = []
    server.use(
      http.post('*/auth/guest', ({ request }) => {
        seen.push({
          origin: new URL(request.url).origin,
          credentials: request.credentials,
        })
        return HttpResponse.json({ accessToken: GUEST_TOKEN })
      }),
    )

    await renewGuestSession()

    expect(seen).toStrictEqual([
      { origin: 'http://localhost:3000', credentials: 'include' },
    ])
  })

  it('동시에 여러 번 불러도 다시 받기 요청은 하나다', async () => {
    let calls = 0
    server.use(
      http.post('*/auth/guest', () => {
        calls += 1
        return HttpResponse.json({ accessToken: GUEST_TOKEN })
      }),
    )

    const outcomes = await Promise.all([
      renewGuestSession(),
      renewGuestSession(),
      renewGuestSession(),
    ])

    expect(outcomes).toStrictEqual(['issued', 'issued', 'issued'])
    expect(calls).toBe(1)
  })

  it('서버 오류·응답 모양 불일치는 failed이고 들고 있던 토큰을 그대로 둔다', async () => {
    useGuestSessionStore.getState().setAccessToken(GUEST_TOKEN)
    server.use(http.post('*/auth/guest', () => problem(503, 'server-busy')))
    await expect(renewGuestSession()).resolves.toBe('failed')

    server.use(
      http.post('*/auth/guest', () => HttpResponse.json({ token: 'x' })),
    )
    await expect(renewGuestSession()).resolves.toBe('failed')
    expect(useGuestSessionStore.getState().accessToken).toBe(GUEST_TOKEN)
  })

  it('ensureGuestSession은 들고 있는 토큰이 만료 30초 밖이면 요청 없이 issued다', async () => {
    let calls = 0
    server.use(
      http.post('*/auth/guest', () => {
        calls += 1
        return HttpResponse.json({ accessToken: GUEST_TOKEN })
      }),
    )
    useGuestSessionStore.getState().setAccessToken(GUEST_TOKEN)

    await expect(ensureGuestSession()).resolves.toBe('issued')

    expect(calls).toBe(0)
  })
})

describe('apiRequest — 같이보기 비회원 토큰', () => {
  it('회원 토큰이 없으면 같이보기 인증 요청에 비회원 토큰을 싣고 core 인증 요청에는 싣지 않는다', async () => {
    useAuthStore.getState().resolveSession()
    useGuestSessionStore.getState().setAccessToken(GUEST_TOKEN)
    const seen = captureCowatchAuth(() => HttpResponse.json({ ok: true }))
    let coreAuth: string | null | undefined
    server.use(
      http.get('http://localhost:3000/v1/users/me', ({ request }) => {
        coreAuth = request.headers.get('Authorization')
        return HttpResponse.json({ ok: true })
      }),
    )

    await apiRequest('/v1/rooms/r1', { auth: true, target: 'cowatch' })
    await apiRequest('/v1/users/me', { auth: true }).catch(() => undefined)

    expect(seen).toStrictEqual([`Bearer ${GUEST_TOKEN}`])
    expect(coreAuth).toBeNull()
  })

  it('비회원 토큰만 있을 때 core 인증 요청이 401이면 비회원 토큰 없이 보낸 것이라 비회원 토큰을 다시 받지 않는다', async () => {
    useAuthStore.getState().resolveSession()
    useGuestSessionStore.getState().setAccessToken(GUEST_TOKEN)
    const coreAuth: (string | null)[] = []
    let guestCalls = 0
    server.use(
      http.get('http://localhost:3000/v1/chat/sessions', ({ request }) => {
        coreAuth.push(request.headers.get('Authorization'))
        return problem(401, 'unauthenticated')
      }),
      http.post('*/auth/guest', () => {
        guestCalls += 1
        return HttpResponse.json({ accessToken: GUEST_TOKEN })
      }),
    )

    await expect(
      apiRequest('/v1/chat/sessions', { auth: true }),
    ).rejects.toThrow(ApiError)

    expect(coreAuth).toStrictEqual([null])
    expect(guestCalls).toBe(0)
    expect(useGuestSessionStore.getState().accessToken).toBe(GUEST_TOKEN)
  })

  it('회원 토큰이 있으면 비회원 토큰이 있어도 같이보기 요청에 회원 토큰을 싣는다', async () => {
    useAuthStore.getState().setAccessToken('member-token')
    useGuestSessionStore.getState().setAccessToken(GUEST_TOKEN)
    const seen = captureCowatchAuth(() => HttpResponse.json({ ok: true }))

    await apiRequest('/v1/rooms/r1', { auth: true, target: 'cowatch' })

    expect(seen).toStrictEqual(['Bearer member-token'])
  })

  it('비회원 토큰이 만료 30초 안이면 같이보기 요청 전에 비회원 쿠키로 다시 받아 새 토큰을 싣는다', async () => {
    const now = Math.floor(Date.now() / 1000)
    const expiring = makeAccessToken({
      sub: 'guest-1',
      iat: now - 590,
      exp: now + 20,
    })
    const fresh = makeAccessToken({ sub: 'guest-1', iat: now })
    useGuestSessionStore.getState().setAccessToken(expiring)
    server.use(
      http.post('*/auth/guest', () =>
        HttpResponse.json({ accessToken: fresh }),
      ),
    )
    const seen = captureCowatchAuth(() => HttpResponse.json({ ok: true }))

    await apiRequest('/v1/rooms/r1', { auth: true, target: 'cowatch' })

    expect(seen).toStrictEqual([`Bearer ${fresh}`])
  })

  it('비회원 요청이 401이면 회원 재발급 없이 비회원 쿠키로 다시 받아 1회 재시도한다', async () => {
    setMockGuestCookie(true)
    useGuestSessionStore.getState().setAccessToken(GUEST_TOKEN)
    let refreshCalls = 0
    server.use(
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return problem(401, 'refresh-rejected')
      }),
    )
    const seen = captureCowatchAuth((call) =>
      call === 1
        ? problem(401, 'unauthenticated')
        : HttpResponse.json({ ok: true }),
    )

    await expect(
      apiRequest('/v1/rooms/r1', { auth: true, target: 'cowatch' }),
    ).resolves.toStrictEqual({ ok: true })

    expect(seen).toHaveLength(2)
    expect(seen[1]).not.toBe(`Bearer ${GUEST_TOKEN}`)
    expect(refreshCalls).toBe(0)
  })

  it('비회원 쿠키가 없어져 다시 받지 못하면 비회원 토큰을 버리고 401을 던진다', async () => {
    useGuestSessionStore.getState().setAccessToken(GUEST_TOKEN)
    const seen = captureCowatchAuth(() => problem(401, 'unauthenticated'))

    const error = await apiRequest('/v1/rooms/r1', {
      auth: true,
      target: 'cowatch',
    }).catch((caught: unknown) => caught)

    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).status).toBe(401)
    expect(seen).toHaveLength(1)
    expect(useGuestSessionStore.getState().accessToken).toBeNull()
  })

  it('회원 전용을 비회원 토큰으로 부르면 403 member-required를 그대로 던진다', async () => {
    setMockGuestCookie(true)
    await renewGuestSession()

    const error = await apiRequest('/v1/rooms', {
      method: 'POST',
      auth: true,
      target: 'cowatch',
      body: {},
    }).catch((caught: unknown) => caught)

    expect((error as ApiError).status).toBe(403)
    expect((error as ApiError).type).toBe('member-required')
  })
})
