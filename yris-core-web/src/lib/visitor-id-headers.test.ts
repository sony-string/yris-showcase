import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import {
  requestLogout,
  submitReconsent,
  submitSignup,
  withdrawAccount,
} from '@/api/auth'
import {
  createRoom,
  fetchLobbyRooms,
  joinRoom,
  DEFAULT_LOBBY_SORT,
} from '@/api/cowatch-rooms'
import { cowatchTitleDetailQueryOptions } from '@/api/cowatch-titles'
import { refreshSession } from '@/lib/api-client'
import { COWATCH_API_BASE_URL } from '@/lib/cowatch-launch'
import { STORAGE_KEYS } from '@/lib/storage'
import {
  readVisitorId,
  rememberVisitorId,
  VISITOR_ID_HEADER,
} from '@/lib/visitor-id'
import { createTestQueryClient } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 방문자 번호 쿠키가 닿지 않는 요청(같이보기 서버 회원 요청 · core-api `/auth/*`)에 번호 사본을
 * 싣는다. 공개 같이보기 조회에는 싣지 않고, 사본이 없거나 형식이 깨졌으면 헤더 없이 보낸다.
 */

const A = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b'
const B = '1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d'

interface Sent {
  method: string
  path: string
  origin: string
  visitorId: string | null
  credentials: RequestCredentials
}

const sent: Sent[] = []

beforeEach(() => {
  sent.length = 0
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    sent.push({
      method: request.method,
      path: url.pathname,
      origin: url.origin,
      visitorId: request.headers.get(VISITOR_ID_HEADER),
      credentials: request.credentials,
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function sentTo(method: string, path: string): Sent[] {
  return sent.filter((entry) => entry.method === method && entry.path === path)
}

function givenMember() {
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

const CONSENTS = [{ policySlug: 'terms' as const, version: 1 }]

describe('쿠키가 닿지 않는 요청에 번호 사본을 싣는다', () => {
  it('회원 같이보기 요청에 번호 사본이 실린다', async () => {
    givenMember()
    rememberVisitorId(A)

    await joinRoom(MOCK_ROOM_R1_ID).catch(() => undefined)
    await createRoom({
      title: '같이 봐요',
      visibility: 'PUBLIC',
      cowatchTitleId: 1,
      startCowatchEpisodeId: 1,
      endCowatchEpisodeId: 1,
      provider: 'NETFLIX',
    }).catch(() => undefined)

    const join = sentTo('POST', `/v1/rooms/${MOCK_ROOM_R1_ID}/join`)
    const create = sentTo('POST', '/v1/rooms')
    expect(join).toHaveLength(1)
    expect(create).toHaveLength(1)
    for (const entry of [...join, ...create]) {
      expect(entry.origin).toBe(new URL(COWATCH_API_BASE_URL).origin)
      expect(entry.visitorId).toBe(A)
      expect(entry.credentials).toBe('omit')
    }
  })

  it('공개 같이보기 조회에는 싣지 않는다', async () => {
    rememberVisitorId(A)

    await fetchLobbyRooms({ sort: DEFAULT_LOBBY_SORT }, null).catch(
      () => undefined,
    )
    await createTestQueryClient()
      .fetchQuery(cowatchTitleDetailQueryOptions(1))
      .catch(() => undefined)

    const lobby = sentTo('GET', '/v1/visitors/rooms')
    const title = sentTo('GET', '/v1/cowatch/titles/1')
    expect(lobby).toHaveLength(1)
    expect(title).toHaveLength(1)
    expect(lobby[0]?.visitorId).toBeNull()
    expect(title[0]?.visitorId).toBeNull()
  })

  it('사본이 없으면 같이보기 헤더를 생략한다', async () => {
    givenMember()

    await expect(joinRoom(MOCK_ROOM_R1_ID)).resolves.toBeDefined()

    const join = sentTo('POST', `/v1/rooms/${MOCK_ROOM_R1_ID}/join`)
    expect(join).toHaveLength(1)
    expect(join[0]?.visitorId).toBeNull()
  })

  it('같이보기 응답 번호는 사본을 덮지 않는다', async () => {
    givenMember()
    rememberVisitorId(A)
    server.use(
      http.post(`${COWATCH_API_BASE_URL}/v1/rooms/:roomId/join`, () =>
        HttpResponse.json({}, { headers: { [VISITOR_ID_HEADER]: B } }),
      ),
    )

    await joinRoom(MOCK_ROOM_R1_ID).catch(() => undefined)

    expect(readVisitorId()).toBe(A)
  })

  it('재발급 요청에 번호 사본이 실린다', async () => {
    setMockSignedIn(true)
    rememberVisitorId(A)

    await expect(refreshSession()).resolves.toStrictEqual({
      status: 'renewed',
    })

    const refresh = sentTo('POST', '/auth/refresh')
    expect(refresh).toHaveLength(1)
    expect(refresh[0]?.visitorId).toBe(A)
  })

  it('다시 보낸 재발급에도 실린다', async () => {
    rememberVisitorId(A)
    let calls = 0
    server.use(
      http.post('*/auth/refresh', () => {
        calls += 1
        return calls === 1
          ? HttpResponse.json(
              {
                type: 'refresh-rejected',
                title: 'refresh-rejected',
                status: 401,
              },
              { status: 401 },
            )
          : HttpResponse.json({ accessToken: 'fresh-token' })
      }),
    )

    await expect(refreshSession()).resolves.toStrictEqual({
      status: 'renewed',
    })

    const refresh = sentTo('POST', '/auth/refresh')
    expect(refresh).toHaveLength(2)
    expect(refresh.map((entry) => entry.visitorId)).toStrictEqual([A, A])
  })

  it('가입 요청에 번호 사본이 실린다', async () => {
    rememberVisitorId(A)
    server.use(
      http.post('*/auth/signup', () => new HttpResponse(null, { status: 204 })),
    )

    await submitSignup({
      consents: CONSENTS,
      profile: { birthDate: '2000-01-01' },
    })

    const signup = sentTo('POST', '/auth/signup')
    expect(signup).toHaveLength(1)
    expect(signup[0]?.visitorId).toBe(A)
  })

  it('로그아웃·탈퇴에 번호 사본이 실린다', async () => {
    givenMember()
    rememberVisitorId(A)

    await requestLogout()
    useAuthStore.getState().setAccessToken('test-access-token')
    await withdrawAccount().catch(() => undefined)

    const logout = sentTo('POST', '/auth/logout')
    const withdraw = sentTo('DELETE', '/auth/me')
    expect(logout).toHaveLength(1)
    expect(withdraw).toHaveLength(1)
    expect(logout[0]?.visitorId).toBe(A)
    expect(withdraw[0]?.visitorId).toBe(A)
  })

  describe('재동의 요청에 번호 사본이 실린다', () => {
    function mockReconsent() {
      server.use(
        http.post(
          '*/auth/reconsent',
          () => new HttpResponse(null, { status: 204 }),
        ),
      )
    }

    it('사본이 있으면 싣는다', async () => {
      rememberVisitorId(A)
      mockReconsent()

      await submitReconsent({ consents: CONSENTS })

      const reconsent = sentTo('POST', '/auth/reconsent')
      expect(reconsent).toHaveLength(1)
      expect(reconsent[0]?.visitorId).toBe(A)
    })

    it('사본이 없으면 헤더 없이 요청이 성공한다', async () => {
      mockReconsent()

      await expect(
        submitReconsent({ consents: CONSENTS }),
      ).resolves.toBeUndefined()

      const reconsent = sentTo('POST', '/auth/reconsent')
      expect(reconsent).toHaveLength(1)
      expect(reconsent[0]?.visitorId).toBeNull()
    })
  })

  it('형식이 깨진 사본은 싣지 않는다', async () => {
    givenMember()
    window.localStorage.setItem(STORAGE_KEYS.visitorId, 'not-a-uuid')

    await refreshSession()
    useAuthStore.getState().setAccessToken('test-access-token')
    await requestLogout()
    useAuthStore.getState().setAccessToken('test-access-token')
    await joinRoom(MOCK_ROOM_R1_ID).catch(() => undefined)

    const targets = [
      ...sentTo('POST', '/auth/refresh'),
      ...sentTo('POST', '/auth/logout'),
      ...sentTo('POST', `/v1/rooms/${MOCK_ROOM_R1_ID}/join`),
    ]
    expect(targets).toHaveLength(3)
    for (const entry of targets) expect(entry.visitorId).toBeNull()
  })
})
