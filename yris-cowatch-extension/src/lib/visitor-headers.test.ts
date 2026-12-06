import { HttpResponse, http } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { apiFetch } from '@/lib/api-fetch'
import { getAccessToken } from '@/lib/auth/get-access-token'
import { REFRESH_TIMEOUT_MS, startTokenManager } from '@/lib/auth/token-manager'
import {
  fetchChatConversations,
  fetchEpisodes,
  fetchProgress,
  reconnectChatTurn,
  sendChatMessage,
} from '@/lib/chatbot/api'
import { server } from '@/mocks/server'
import { chatConversation, CONVERSATION_ID } from '@/test/chatbot-fixtures'
import { setCookie } from '@/test/fake-chrome'
import { refreshOk, seedAccount, seedAuth } from '@/test/refresh-server'
import { failTimeZone, setTimeZone } from '@/test/time-zone'
import { makeAccessToken } from '@/test/tokens'
import type { Browser } from 'wxt/browser'

const CORE = 'http://localhost:8080'
const COWATCH = 'http://localhost:8082'
const A = '3f2504e0-4f89-41d3-9a0c-0305e82c3301'
const FRESH = () => Date.now() + 5 * 60_000
const CONVERSATION = chatConversation({ lastTurnAt: '2026-10-19T03:00:00Z' })

const VISITOR = 'X-Yris-Visitor-Id'
const NO_TRACK = 'X-Yris-No-Track'

let stop: () => void

beforeEach(async () => {
  setTimeZone('Asia/Seoul')
  stop = startTokenManager()
  setCookie('yris_rt', 'rt-1')
  await seedAuth({ accessToken: 'AT1', expiresAt: FRESH() })
  await seedAccount({ state: 'signed-in', uid: 'user-a' })
})

afterEach(() => stop())

function seedVisitor(value = A): void {
  setCookie('yris_vid', value, { path: '/v1' })
}

/** 두 주소의 모든 요청을 모은다. 챗봇 목록·독서 기록은 모양이 맞는 본문을 준다. */
function recordAll(statusFor: (request: Request) => number = () => 200) {
  const requests: Request[] = []
  server.use(
    http.all(`${CORE}/*`, ({ request }) => {
      requests.push(request.clone())
      const status = statusFor(request)
      const { pathname } = new URL(request.url)
      if (pathname.startsWith('/v1/chat/conversation/'))
        return HttpResponse.json(
          request.headers.get(VISITOR) === A
            ? { conversations: [CONVERSATION], nextCursor: null }
            : { conversations: [], nextCursor: null },
          { status },
        )
      if (pathname === '/v1/users/me/reading-history')
        return HttpResponse.json({ items: [] }, { status })
      return new HttpResponse('', { status })
    }),
    http.all(`${COWATCH}/*`, ({ request }) => {
      requests.push(request.clone())
      return HttpResponse.json({ items: [] }, { status: statusFor(request) })
    }),
  )
  return requests
}

const pathOf = (request: Request) => new URL(request.url).pathname

describe('apiFetch 방문자 번호 헤더', () => {
  it('cowatch 요청에 캐시 번호를 싣고 Authorization·쿠키 없음은 그대로다 — #11', async () => {
    seedVisitor()
    const requests = recordAll()

    await apiFetch('cowatch', '/v1/participations')

    const [request] = requests
    expect(request?.headers.get(VISITOR)).toBe(A)
    expect(request?.headers.get('Authorization')).toBe('Bearer AT1')
    expect(request?.credentials).toBe('omit')
  })

  it('형식이 틀린 쿠키면 번호 헤더가 없다 — #3', async () => {
    seedVisitor('abc')
    const requests = recordAll()

    await apiFetch('cowatch', '/v1/participations')

    expect(requests[0]?.headers.has(VISITOR)).toBe(false)
  })

  it('쿠키가 없으면 헤더 없이 보내고 응답은 정상이다 — #4', async () => {
    const requests = recordAll()

    const response = await apiFetch('cowatch', '/v1/participations')

    expect(response.status).toBe(200)
    expect(requests[0]?.headers.has(VISITOR)).toBe(false)
  })

  it('쿠키 읽기가 실패해도 요청은 그대로 나간다 — #5', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const cookies = fakeBrowser.cookies as unknown as {
      get: () => Promise<Browser.cookies.Cookie | null>
    }
    cookies.get = () => Promise.reject(new Error('boom'))
    const requests = recordAll()

    const response = await apiFetch('cowatch', '/v1/participations')

    expect(response.status).toBe(200)
    expect(requests[0]?.headers.has(VISITOR)).toBe(false)
    warn.mockRestore()
  })

  it('연속 세 요청은 쿠키를 한 번만 읽는다 — #6', async () => {
    seedVisitor()
    const cookies = fakeBrowser.cookies as unknown as {
      get: (details: unknown) => Promise<unknown>
    }
    const original = cookies.get
    const get = vi.fn((details: unknown) => original(details))
    cookies.get = get
    recordAll()

    await apiFetch('cowatch', '/v1/participations')
    await apiFetch('cowatch', '/v1/participations')
    await apiFetch('cowatch', '/v1/participations')

    expect(
      get.mock.calls.filter(
        ([details]) => (details as { name: string }).name === 'yris_vid',
      ),
    ).toHaveLength(1)
  })

  it('챗봇 목록·전송·재연결 세 요청 모두 번호를 싣는다 — #12', async () => {
    seedVisitor()
    const requests = recordAll()
    const signal = new AbortController().signal

    await fetchChatConversations(501, null)
    await sendChatMessage(
      { conversationId: CONVERSATION_ID },
      {
        question: '왜?',
        lang: 'ko',
        basis: { season: 1, episode: 3, kind: 'view' },
        requestId: 'req-1',
      },
      signal,
    )
    await sendChatMessage(
      { animeId: 501 },
      {
        question: '왜?',
        lang: 'ko',
        basis: { season: 1, episode: 3, kind: 'view' },
        requestId: 'req-2',
      },
      signal,
    )
    await reconnectChatTurn(CONVERSATION_ID, 7, 3, signal)

    expect(requests.map(pathOf)).toEqual([
      '/v1/chat/conversation/501',
      `/v1/chat/${CONVERSATION_ID}/send`,
      '/v1/chat/newChat/501/send',
      `/v1/chat/${CONVERSATION_ID}/turns/7/stream`,
    ])
    expect(requests.map((r) => r.headers.get(VISITOR))).toEqual([A, A, A, A])
  })

  it('core-api /v1 회차 목록·독서 기록에는 번호를 싣지 않는다 — #13', async () => {
    seedVisitor()
    const requests = recordAll()

    // 회차 목록 본문 모양은 이 시험의 관심이 아니다 — 요청 헤더만 본다.
    await fetchEpisodes(501, 'ko').catch(() => undefined)
    await fetchProgress(501)

    expect(requests.map(pathOf)).toEqual([
      '/v1/anime/501/episodes',
      '/v1/users/me/reading-history',
    ])
    expect(requests.every((r) => !r.headers.has(VISITOR))).toBe(true)
  })

  it('401 뒤 새 AT로 다시 보낸 요청도 처음과 같은 번호·거부 표시를 싣는다 — #14', async () => {
    setTimeZone('Europe/Paris')
    seedVisitor()
    const requests = recordAll((request) =>
      request.headers.get('Authorization') === 'Bearer AT1' ? 401 : 200,
    )
    // 나중에 건 핸들러가 먼저 받는다 — 재발급은 위의 모으기보다 뒤에 건다.
    server.use(
      http.post(`${CORE}/auth/refresh`, ({ request }) =>
        refreshOk(makeAccessToken({ sub: 'user-a' }))(request),
      ),
    )

    const response = await apiFetch('cowatch', '/v1/participations')

    expect(response.status).toBe(200)
    expect(requests).toHaveLength(2)
    expect(requests.map((r) => r.headers.get(VISITOR))).toEqual([A, A])
    expect(requests.map((r) => r.headers.get(NO_TRACK))).toEqual(['1', '1'])
  })

  it('Asia/Seoul의 Content-Type POST는 Authorization·Content-Type·번호 셋뿐이다 — #15', async () => {
    seedVisitor()
    const requests = recordAll()

    await apiFetch('cowatch', '/v1/rooms/r1/join', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{}',
    })

    expect([...(requests[0]?.headers.entries() ?? [])]).toEqual([
      ['authorization', 'Bearer AT1'],
      ['content-type', 'application/json'],
      ['x-yris-visitor-id', A],
    ])
  })
})

describe('재발급 방문자 번호 헤더', () => {
  async function refreshOnce() {
    await seedAuth({ accessToken: 'OLD', expiresAt: Date.now() - 1 })
    const requests: Request[] = []
    server.use(
      http.post(`${CORE}/auth/refresh`, ({ request }) => {
        requests.push(request.clone())
        return refreshOk(makeAccessToken({ sub: 'user-a' }))(request)
      }),
    )
    const token = await getAccessToken()
    return { requests, token }
  }

  it('번호가 있으면 POST /auth/refresh에 싣고 credentials include·응답 처리는 그대로다 — #16', async () => {
    seedVisitor()

    const { requests, token } = await refreshOnce()

    expect(requests).toHaveLength(1)
    expect(requests[0]?.headers.get(VISITOR)).toBe(A)
    expect(requests[0]?.headers.has(NO_TRACK)).toBe(false)
    expect(requests[0]?.credentials).toBe('include')
    expect(token).not.toBe('OLD')
  })

  it('쿠키가 없으면 번호 없이 재발급이 정상이다 — #17', async () => {
    const { requests, token } = await refreshOnce()

    expect(requests[0]?.headers.has(VISITOR)).toBe(false)
    expect(token).not.toBe('OLD')
  })

  it('쿠키 읽기가 실패해도 번호 없이 재발급이 정상이다 — #17', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const cookies = fakeBrowser.cookies as unknown as {
      get: (details: { name: string }) => Promise<unknown>
    }
    const original = cookies.get
    cookies.get = (details) =>
      details.name === 'yris_vid'
        ? Promise.reject(new Error('boom'))
        : original(details)

    const { requests, token } = await refreshOnce()

    expect(requests[0]?.headers.has(VISITOR)).toBe(false)
    expect(token).not.toBe('OLD')
    warn.mockRestore()
  })

  it('번호 읽기가 끝나지 않아도 10초 제한 안에서 끝난다 — #17', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const cookies = fakeBrowser.cookies as unknown as {
      get: (details: { name: string }) => Promise<unknown>
    }
    const original = cookies.get
    cookies.get = (details) =>
      details.name === 'yris_vid' ? new Promise(() => {}) : original(details)
    await seedAuth({ accessToken: 'OLD', expiresAt: Date.now() - 1 })
    let refreshes = 0
    server.use(
      http.post(`${CORE}/auth/refresh`, () => {
        refreshes += 1
        return HttpResponse.json({})
      }),
    )

    const result = getAccessToken().catch((error: unknown) => error)
    await vi.advanceTimersByTimeAsync(REFRESH_TIMEOUT_MS + 1)

    // 제한이 끝나면 요청은 취소되고 연결 실패로 끝난다 — 영원히 기다리지 않는다.
    await expect(result).resolves.toMatchObject({ state: 'unreachable' })
    expect(refreshes).toBe(0)
    warn.mockRestore()
    vi.useRealTimers()
  })
})

describe('기록 거부 표시', () => {
  it('Europe/Paris면 cowatch·챗봇·core 회차 목록·재발급 모두 X-Yris-No-Track: 1이고 번호 규칙은 같다 — #18', async () => {
    setTimeZone('Europe/Paris')
    seedVisitor()
    const requests = recordAll()
    const refreshes: Request[] = []
    server.use(
      http.post(`${CORE}/auth/refresh`, ({ request }) => {
        refreshes.push(request.clone())
        return refreshOk(makeAccessToken({ sub: 'user-a' }))(request)
      }),
    )

    await apiFetch('cowatch', '/v1/participations')
    await fetchChatConversations(501, null)
    await fetchEpisodes(501, 'ko').catch(() => undefined)
    await seedAuth({ accessToken: 'OLD', expiresAt: Date.now() - 1 })
    await getAccessToken()

    expect(
      [...requests, ...refreshes].map((r) => [
        pathOf(r),
        r.headers.get(NO_TRACK),
        r.headers.get(VISITOR),
      ]),
    ).toEqual([
      ['/v1/participations', '1', A],
      ['/v1/chat/conversation/501', '1', A],
      ['/v1/anime/501/episodes', '1', null],
      ['/auth/refresh', '1', A],
    ])
  })

  it('시간대 읽기가 실패하거나 빈 값이면 헤더 없이 요청이 정상이다 — #20', async () => {
    const requests = recordAll()

    failTimeZone()
    const first = await apiFetch('cowatch', '/v1/participations')
    setTimeZone('')
    const second = await apiFetch('cowatch', '/v1/participations')

    expect([first.status, second.status]).toEqual([200, 200])
    expect(requests.map((r) => r.headers.has(NO_TRACK))).toEqual([false, false])
  })

  it('요청마다 다시 판정한다 — Asia/Seoul 뒤 Europe/Paris — #21', async () => {
    const requests = recordAll()

    await apiFetch('cowatch', '/v1/participations')
    setTimeZone('Europe/Paris')
    await apiFetch('cowatch', '/v1/participations')

    expect(requests.map((r) => r.headers.get(NO_TRACK))).toEqual([null, '1'])
  })

  it('Europe/Paris에서도 번호가 실려 비회원 대화 목록이 Asia/Seoul과 같다 — #22', async () => {
    seedVisitor()
    const requests = recordAll()

    const seoul = await fetchChatConversations(501, null)
    setTimeZone('Europe/Paris')
    const paris = await fetchChatConversations(501, null)

    expect(paris).toEqual(seoul)
    expect(paris.conversations).toHaveLength(1)
    expect(requests.map((r) => r.headers.get(VISITOR))).toEqual([A, A])
  })
})
