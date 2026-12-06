import { afterEach, describe, expect, it, vi } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  ApiError,
  REFRESH_RETRY_DELAY_MS,
  apiRequest,
  apiStream,
  cancelRefreshRetry,
  refreshSession,
  setRefreshRetryDelayForTest,
  type RefreshOutcome,
} from '@/lib/api-client'
import { ensureBootSession } from '@/lib/boot-session'
import { markSessionHint } from '@/lib/session-hint'
import { STORAGE_KEYS } from '@/lib/storage'
import { setReconsentGateOpener, settleReconsent } from '@/lib/reconsent-gate'
import { useAuthStore } from '@/stores/auth-store'
import { COWATCH_API_BASE_URL } from '@/lib/cowatch-launch'
import { readVisitorId } from '@/lib/visitor-id'

/**
 * 공용 fetch 래퍼 — 케이스 17·37·38(§3.5).
 *
 * 이 계층을 **유닛으로** 검증하는 이유는 §4가 밝힌 대로다: 이 슬라이스의 인증 요청 표면이
 * 프로필 조회 하나뿐이라 "동시 요청 3건이 403"을 화면으로 만들 수 없다.
 */

function problem(status: number, type: string, extra: object = {}) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', instance: '/mock', ...extra },
    { status },
  )
}

describe('apiRequest', () => {
  it('인증 요청이 401이면 refresh를 1회 시도해 성공 시 원 요청을 재시도한다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    let protectedCalls = 0
    let refreshCalls = 0

    server.use(
      http.get('*/v1/things', () => {
        protectedCalls += 1
        return protectedCalls === 1
          ? problem(401, 'unauthenticated')
          : HttpResponse.json({ ok: true })
      }),
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: 'fresh-token' })
      }),
    )

    await expect(
      apiRequest('/v1/things', { auth: true }),
    ).resolves.toStrictEqual({ ok: true })
    expect(protectedCalls).toBe(2)
    expect(refreshCalls).toBe(1)
    // 재시도는 **새 토큰으로** 나가야 한다 — 스토어 갱신이 재시도보다 먼저다.
    expect(useAuthStore.getState().accessToken).toBe('fresh-token')
  })

  it('refresh도 401이면 스토어를 비우고 무한 재시도 없이 오류를 던진다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    let protectedCalls = 0
    let refreshCalls = 0

    server.use(
      http.get('*/v1/things', () => {
        protectedCalls += 1
        return problem(401, 'unauthenticated')
      }),
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return problem(401, 'refresh-rejected')
      }),
    )

    await expect(
      apiRequest('/v1/things', { auth: true }),
    ).rejects.toBeInstanceOf(ApiError)
    // 원 요청은 1회로 끝난다 — 재시도까지 갔다면 2가 된다.
    expect(protectedCalls).toBe(1)
    // 재발급은 거절 뒤 1회 다시 보내 2건이다(SPEC-FDH-234-web-refresh §2) — 세 번째는 없다.
    expect(refreshCalls).toBe(2)
    expect(useAuthStore.getState().accessToken).toBeNull()
  })

  it('동시에 401을 맞은 요청들이 refresh 한 건을 공유한다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    const seen = new Set<string>()
    let refreshCalls = 0

    server.use(
      http.get('*/v1/things/:id', ({ params }) => {
        const id = String(params.id)
        if (seen.has(id)) return HttpResponse.json({ id })
        seen.add(id)
        return problem(401, 'unauthenticated')
      }),
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: 'fresh-token' })
      }),
    )

    await Promise.all(
      ['1', '2', '3'].map((id) =>
        apiRequest(`/v1/things/${id}`, { auth: true }),
      ),
    )

    expect(refreshCalls).toBe(1)
  })

  it('동시 다발 403이어도 재동의는 1회만 요구하고 재시도는 요청당 1회다', async () => {
    useAuthStore.getState().setAccessToken('token')
    let gateOpened = 0
    const calls: string[] = []

    // 게이트가 열리면 모달이 뜬 셈이다 — 여기서는 곧바로 '동의 성립'으로 깨운다.
    setReconsentGateOpener(() => {
      gateOpened += 1
      queueMicrotask(() => settleReconsent(true))
    })

    server.use(
      http.get('*/v1/things/:id', ({ params }) => {
        const id = String(params.id)
        calls.push(id)
        return calls.filter((value) => value === id).length === 1
          ? problem(403, 'reconsent-required', {
              pendingPolicies: [{ slug: 'terms', latestVersion: 2 }],
            })
          : HttpResponse.json({ id })
      }),
    )

    const results = await Promise.all(
      ['1', '2', '3'].map((id) =>
        apiRequest(`/v1/things/${id}`, { auth: true }),
      ),
    )

    expect(gateOpened).toBe(1)
    expect(results).toStrictEqual([{ id: '1' }, { id: '2' }, { id: '3' }])
    // 요청당 정확히 2회(원 요청 + 재시도 1회) — 중복 재시도가 있으면 6을 넘는다.
    expect(calls).toHaveLength(6)
  })

  it('재동의가 이탈로 끝나면 각 호출부에 원래의 403을 돌려준다', async () => {
    useAuthStore.getState().setAccessToken('token')
    setReconsentGateOpener(() => queueMicrotask(() => settleReconsent(false)))

    server.use(
      http.get('*/v1/things', () =>
        problem(403, 'reconsent-required', { pendingPolicies: [] }),
      ),
    )

    await expect(
      apiRequest('/v1/things', { auth: true }),
    ).rejects.toMatchObject({
      status: 403,
      type: 'reconsent-required',
    })
  })

  it('비인증 요청에는 자동 복구를 걸지 않는다', async () => {
    let refreshCalls = 0
    server.use(
      http.get('*/v1/policies/terms', () => problem(404, 'policy-not-found')),
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: 'x' })
      }),
    )

    await expect(apiRequest('/v1/policies/terms')).rejects.toMatchObject({
      type: 'policy-not-found',
    })
    expect(refreshCalls).toBe(0)
  })

  it('네트워크가 끊기면 상태 0의 오류로 감싼다', async () => {
    server.use(http.get('*/v1/things', () => HttpResponse.error()))

    await expect(apiRequest('/v1/things')).rejects.toMatchObject({
      status: 0,
      type: 'network-error',
    })
  })

  it('204 응답은 본문 없이 성공으로 끝난다', async () => {
    server.use(
      http.post('*/auth/logout', () => new HttpResponse(null, { status: 204 })),
    )

    await expect(
      apiRequest('/auth/logout', { method: 'POST' }),
    ).resolves.toBeUndefined()
  })

  it('토큰이 없으면 Authorization 헤더를 아예 붙이지 않는다', async () => {
    let sawHeader: string | null = 'unset'
    server.use(
      http.get('*/v1/things', ({ request }) => {
        sawHeader = request.headers.get('Authorization')
        return HttpResponse.json({})
      }),
    )

    await apiRequest('/v1/things', { auth: true })

    // `Bearer null`을 보내면 서버가 형식 오류로 400을 낼 수 있고 401 복구 경로가 안 돈다.
    expect(sawHeader).toBeNull()
  })
})

describe('apiRequest — 요청 대상', () => {
  it('core 요청은 core 오리진으로 자격 증명을 싣고 나간다', async () => {
    let seen: Request | undefined
    server.use(
      http.get('*/v1/things', ({ request }) => {
        seen = request
        return HttpResponse.json({})
      }),
    )

    await apiRequest('/v1/things')

    expect(new URL(seen?.url ?? '').origin).toBe('http://localhost:3000')
    expect(seen?.credentials).toBe('include')
  })

  it('cowatch 요청은 cowatch 오리진으로 자격 증명 없이 나간다', async () => {
    let seen: Request | undefined
    server.use(
      http.get('*/v1/visitors/rooms', ({ request }) => {
        seen = request
        return HttpResponse.json({})
      }),
    )

    await apiRequest('/v1/visitors/rooms', { target: 'cowatch' })

    expect(new URL(seen?.url ?? '').origin).toBe('http://localhost:3001')
    expect(seen?.credentials).toBe('omit')
  })

  it('캐시 모드를 주면 fetch 옵션에 그대로 실린다', async () => {
    let seen: Request | undefined
    server.use(
      http.get('*/v1/visitors/rooms', ({ request }) => {
        seen = request
        return HttpResponse.json({})
      }),
    )

    await apiRequest('/v1/visitors/rooms', {
      target: 'cowatch',
      cache: 'no-cache',
    })

    expect(seen?.cache).toBe('no-cache')
  })

  it('인증 cowatch 요청이 401이면 refresh는 core로 1회, 재전송은 cowatch로 1회 나간다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    const cowatchOrigins: string[] = []
    const refreshOrigins: string[] = []

    server.use(
      http.post('*/v1/rooms', ({ request }) => {
        cowatchOrigins.push(new URL(request.url).origin)
        return cowatchOrigins.length === 1
          ? problem(401, 'unauthenticated')
          : HttpResponse.json({ roomId: 'r_1' })
      }),
      http.post('*/auth/refresh', ({ request }) => {
        refreshOrigins.push(new URL(request.url).origin)
        return HttpResponse.json({ accessToken: 'fresh-token' })
      }),
    )

    await expect(
      apiRequest('/v1/rooms', {
        method: 'POST',
        auth: true,
        target: 'cowatch',
      }),
    ).resolves.toStrictEqual({ roomId: 'r_1' })
    expect(refreshOrigins).toStrictEqual(['http://localhost:3000'])
    expect(cowatchOrigins).toStrictEqual([
      'http://localhost:3001',
      'http://localhost:3001',
    ])
  })
})

/** 스트림용 요청 — SPEC-FDH-12-fe-panel §3.2(작업 2). */
describe('apiStream', () => {
  it('본문을 읽지 않은 응답을 돌려주고 인증 헤더를 붙인다', async () => {
    useAuthStore.getState().setAccessToken('token')
    let authorization: string | null = null
    server.use(
      http.post('*/v1/chat/newChat/501/send', ({ request }) => {
        authorization = request.headers.get('Authorization')
        return new HttpResponse('{"event":"start"}\n', {
          headers: { 'Content-Type': 'application/x-ndjson; charset=utf-8' },
        })
      }),
    )

    const response = await apiStream('/v1/chat/newChat/501/send', {
      method: 'POST',
      body: { question: '질문' },
    })

    expect(authorization).toBe('Bearer token')
    expect(response.bodyUsed).toBe(false)
    await expect(response.text()).resolves.toBe('{"event":"start"}\n')
  })

  it('401이면 갱신 1회 뒤 새 토큰으로 다시 보낸다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    const tokens: (string | null)[] = []
    server.use(
      http.post('*/v1/chat/newChat/501/send', ({ request }) => {
        tokens.push(request.headers.get('Authorization'))
        return tokens.length === 1
          ? problem(401, 'unauthenticated')
          : new HttpResponse('{"event":"start"}\n')
      }),
      http.post('*/auth/refresh', () =>
        HttpResponse.json({ accessToken: 'fresh-token' }),
      ),
    )

    const response = await apiStream('/v1/chat/newChat/501/send', {
      method: 'POST',
      body: {},
    })

    expect(response.ok).toBe(true)
    expect(tokens).toStrictEqual(['Bearer stale-token', 'Bearer fresh-token'])
  })

  it('갱신 뒤에도 401이면 오류를 던지고 비로그인으로 확정한다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    server.use(
      http.post('*/v1/chat/newChat/501/send', () =>
        problem(401, 'unauthenticated'),
      ),
      http.post('*/auth/refresh', () => problem(401, 'refresh-rejected')),
    )

    await expect(
      apiStream('/v1/chat/newChat/501/send', { method: 'POST', body: {} }),
    ).rejects.toMatchObject({ status: 401 })
    expect(useAuthStore.getState().accessToken).toBeNull()
  })

  it('스트림이 열리기 전의 오류는 확장 필드까지 실은 ApiError다', async () => {
    useAuthStore.getState().setAccessToken('token')
    server.use(
      http.post('*/v1/chat/newChat/501/send', () =>
        problem(429, 'quota-exhausted', { resetAt: '2026-10-06T03:12:00Z' }),
      ),
    )

    const error = await apiStream('/v1/chat/newChat/501/send', {
      method: 'POST',
      body: {},
    }).catch((caught: unknown) => caught)

    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).type).toBe('quota-exhausted')
    expect((error as ApiError).problem.resetAt).toBe('2026-10-06T03:12:00Z')
  })
})

describe('refreshSession', () => {
  it('403 재동의 요구는 거절과 구분해 미달 정책과 함께 돌려준다', async () => {
    server.use(
      http.post('*/auth/refresh', () =>
        problem(403, 'reconsent-required', {
          pendingPolicies: [{ slug: 'privacy-policy', latestVersion: 3 }],
        }),
      ),
    )

    await expect(refreshSession()).resolves.toStrictEqual({
      status: 'reconsent',
      pendingPolicies: [{ slug: 'privacy-policy', latestVersion: 3 }],
    })
  })

  it('401 refresh-rejected는 비로그인 정상 경로다', async () => {
    let refreshCalls = 0
    server.use(
      http.post('*/auth/refresh', () => {
        refreshCalls += 1
        return problem(401, 'refresh-rejected')
      }),
    )

    await expect(refreshSession()).resolves.toStrictEqual({
      status: 'rejected',
    })
    // 거절이면 1회 다시 보낸 뒤에야 비로그인으로 확정한다(SPEC-FDH-234-web-refresh §2).
    expect(refreshCalls).toBe(2)
    expect(useAuthStore.getState().accessToken).toBeNull()
  })
})

/**
 * 재발급 거절 뒤 1회 재시도 — SPEC-FDH-234-web-refresh §4 케이스 1~11·18.
 *
 * 대기는 `setup.ts`가 0으로 둔다. 0.3초 자체나 「기다리는 동안」을 보는 케이스만 대기를 되돌리고
 * `setTimeout`만 가짜로 돌린다 — MSW 응답 처리는 실물 타이머·마이크로태스크로 흐르게 둔다.
 */
describe('refreshSession — 거절 뒤 1회 재시도', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  const rejected = () => problem(401, 'refresh-rejected')
  const issued = (accessToken: string) => () =>
    HttpResponse.json({ accessToken })

  /** refresh 응답을 차례로 준다(끝나면 마지막을 되풀이). 요청 수를 센다. */
  function givenRefreshReplies(...replies: (() => Response)[]) {
    const refresh = { calls: 0 }
    server.use(
      http.post('*/auth/refresh', () => {
        const reply = replies[Math.min(refresh.calls, replies.length - 1)]
        refresh.calls += 1
        return reply?.()
      }),
    )
    return refresh
  }

  /** 응답을 붙잡아 두는 관문 — MSW는 즉답이라 「요청이 나가 있는 동안」을 만들려면 붙잡아야 한다. */
  function gate() {
    let release!: () => void
    const wait = new Promise<void>((resolve) => {
      release = resolve
    })
    return { wait, release }
  }

  /** 결과가 나왔는지 시계와 무관하게 본다. */
  function track(promise: Promise<RefreshOutcome>) {
    const tracked: { outcome?: RefreshOutcome } = {}
    void promise.then((outcome) => {
      tracked.outcome = outcome
    })
    return tracked
  }

  /** 대기를 0.3초로 되돌리고 `setTimeout`만 가짜로 돌린다. */
  function useRetryClock() {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    setRefreshRetryDelayForTest(REFRESH_RETRY_DELAY_MS)
  }

  /** 시계는 그대로 두고 비동기 일만 흘린다 — `done()`이 참이면 멈춘다. */
  async function flushUntil(done: () => boolean) {
    for (let turn = 0; turn < 50 && !done(); turn += 1) {
      await vi.advanceTimersByTimeAsync(0)
    }
  }

  /** 첫 거절을 다 읽고 재시도 타이머가 걸린 순간까지 간다. */
  async function untilRetryWaiting() {
    await flushUntil(() => vi.getTimerCount() > 0)
    expect(vi.getTimerCount()).toBe(1)
  }

  it('#1 경합 복구 — refresh가 401 refresh-rejected 뒤 200이면 요청 2건으로 renewed가 되고 새 AT를 저장한다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    const refresh = givenRefreshReplies(rejected, issued('fresh-token'))

    await expect(refreshSession()).resolves.toStrictEqual({
      status: 'renewed',
    })
    expect(refresh.calls).toBe(2)
    expect(useAuthStore.getState().accessToken).toBe('fresh-token')
  })

  it('#2 대기 시간 — 첫 401 뒤 0.299초에는 요청 1건, 0.3초에 2건이다', async () => {
    useRetryClock()
    const refresh = givenRefreshReplies(rejected, issued('fresh-token'))

    const pending = refreshSession()
    await untilRetryWaiting()

    await vi.advanceTimersByTimeAsync(REFRESH_RETRY_DELAY_MS - 1)
    expect(refresh.calls).toBe(1)
    expect(vi.getTimerCount()).toBe(1)

    await vi.advanceTimersByTimeAsync(1)
    // 재발급 성공은 로그인 흔적을 저장소에 쓰고(FDH-234 SD-33), jsdom은 그 쓰기의 storage 이벤트를
    // 가짜 시계의 0ms 타이머로 건다(시계가 도는 중에 걸린 0ms는 1ms 뒤로 잡힌다). 1ms만 더 흘려
    // 그것을 비운 뒤 센다 — 0.3초짜리 재시도 타이머가 또 걸렸다면 1ms로는 사라지지 않는다.
    await vi.advanceTimersByTimeAsync(1)
    expect(vi.getTimerCount()).toBe(0)
    await expect(pending).resolves.toStrictEqual({ status: 'renewed' })
    expect(refresh.calls).toBe(2)
  })

  it('#3 재시도도 거절 — 401 뒤 401이면 요청 2건으로 스토어를 비우고 rejected, 1초가 더 지나도 3건째가 없다', async () => {
    useRetryClock()
    useAuthStore.getState().setAccessToken('stale-token')
    const refresh = givenRefreshReplies(rejected, rejected)

    const pending = refreshSession()
    await untilRetryWaiting()
    await vi.advanceTimersByTimeAsync(REFRESH_RETRY_DELAY_MS)

    await expect(pending).resolves.toStrictEqual({ status: 'rejected' })
    expect(refresh.calls).toBe(2)
    expect(useAuthStore.getState().accessToken).toBeNull()

    await vi.advanceTimersByTimeAsync(1000)
    expect(refresh.calls).toBe(2)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('#4 대기 중 로그인 유지 — AT stale을 가진 채 첫 401을 받은 직후에도 accessToken이 stale 그대로다', async () => {
    useRetryClock()
    useAuthStore.getState().setAccessToken('stale')
    givenRefreshReplies(rejected, issued('fresh-token'))

    const pending = refreshSession()
    await untilRetryWaiting()

    expect(useAuthStore.getState()).toMatchObject({
      accessToken: 'stale',
      isSessionResolved: true,
    })

    await vi.advanceTimersByTimeAsync(REFRESH_RETRY_DELAY_MS)
    await expect(pending).resolves.toStrictEqual({ status: 'renewed' })
    expect(useAuthStore.getState().accessToken).toBe('fresh-token')
  })

  it('#5 대기 중 부팅 미확정 — 부팅의 첫 401 직후에는 미확정이고, 200이 오면 비로그인 상태를 거치지 않고 로그인한다', async () => {
    // 부팅이 재발급을 보내려면 로그인 흔적이 있어야 한다(FDH-234 SD-33). 가짜 시계보다 먼저 쓴다 —
    // jsdom이 저장소 쓰기마다 storage 이벤트 타이머를 걸어, 재시도 대기로 잘못 세어진다.
    markSessionHint()
    useRetryClock()
    givenRefreshReplies(rejected, issued('fresh-token'))
    // 헤더의 「로그인」 버튼은 비로그인(확정 + AT 없음)에서만 그려진다 — 그 상태를 한 번이라도 지나는지 본다.
    let passedSignedOut = false
    const unsubscribe = useAuthStore.subscribe((state) => {
      if (state.isSessionResolved && !state.accessToken) passedSignedOut = true
    })

    const boot = ensureBootSession(true)
    await untilRetryWaiting()

    expect(useAuthStore.getState()).toMatchObject({
      accessToken: null,
      isSessionResolved: false,
    })

    await vi.advanceTimersByTimeAsync(REFRESH_RETRY_DELAY_MS)
    await expect(boot).resolves.toStrictEqual({ status: 'renewed' })
    unsubscribe()

    expect(useAuthStore.getState()).toMatchObject({
      accessToken: 'fresh-token',
      isSessionResolved: true,
    })
    expect(passedSignedOut).toBe(false)
  })

  it('#6 재시도가 재동의 — 401 뒤 403 reconsent-required면 reconsent와 pendingPolicies를 주고 스토어를 비운다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    givenRefreshReplies(rejected, () =>
      problem(403, 'reconsent-required', {
        pendingPolicies: [{ slug: 'terms', latestVersion: 2 }],
      }),
    )

    await expect(refreshSession()).resolves.toStrictEqual({
      status: 'reconsent',
      pendingPolicies: [{ slug: 'terms', latestVersion: 2 }],
    })
    expect(useAuthStore.getState().accessToken).toBeNull()
  })

  it('#7 재시도가 네트워크 오류 — 401 뒤 연결 실패면 rejected이고 스토어는 그대로다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    const refresh = givenRefreshReplies(rejected, () => HttpResponse.error())

    await expect(refreshSession()).resolves.toStrictEqual({
      status: 'rejected',
    })
    expect(refresh.calls).toBe(2)
    expect(useAuthStore.getState()).toMatchObject({
      accessToken: 'stale-token',
      isSessionResolved: true,
    })
  })

  it('#8 재동의는 재시도 없음 — 첫 응답이 403 reconsent-required면 요청 1건이고 대기가 없다', async () => {
    useRetryClock()
    const refresh = givenRefreshReplies(() =>
      problem(403, 'reconsent-required', { pendingPolicies: [] }),
    )

    const tracked = track(refreshSession())
    // 시계를 움직이지 않는다 — 대기가 끼어 있으면 여기서 끝나지 않는다.
    await flushUntil(() => tracked.outcome !== undefined)

    expect(tracked.outcome).toStrictEqual({
      status: 'reconsent',
      pendingPolicies: [],
    })
    expect(refresh.calls).toBe(1)
    expect(vi.getTimerCount()).toBe(0)
  })

  it.each([
    ['500', () => problem(500, 'internal-error')],
    // 본문이 깨지면 `type`이 `about:blank`가 된다 — 401이어도 경합의 거절이 아니다(§3.2).
    [
      '본문 깨진 401',
      () => new HttpResponse('<html>gateway</html>', { status: 401 }),
    ],
    ['네트워크 오류', () => HttpResponse.error()],
  ])(
    '#9 다른 오류는 재시도 없음 — 첫 응답이 %s면 요청 1건이다',
    async (_label, reply) => {
      const refresh = givenRefreshReplies(reply)

      await expect(refreshSession()).resolves.toStrictEqual({
        status: 'rejected',
      })
      expect(refresh.calls).toBe(1)
    },
  )

  it('#10 함께 기다리기 — 재발급과 재시도 대기 중에 refreshSession()을 3번 더 불러도 요청은 총 2건이고 네 호출이 같은 결과를 받는다', async () => {
    useRetryClock()
    const firstReply = gate()
    const retryReply = gate()
    const refresh = { calls: 0 }
    server.use(
      http.post('*/auth/refresh', async () => {
        refresh.calls += 1
        if (refresh.calls === 1) {
          await firstReply.wait
          return rejected()
        }
        await retryReply.wait
        return HttpResponse.json({ accessToken: 'fresh-token' })
      }),
    )

    const calls = [refreshSession()]
    // ① 첫 요청이 나가 있는 동안
    await flushUntil(() => refresh.calls === 1)
    calls.push(refreshSession())
    // ② 재시도를 기다리는 동안
    firstReply.release()
    await untilRetryWaiting()
    calls.push(refreshSession())
    // ③ 다시 보낸 요청이 나가 있는 동안
    await vi.advanceTimersByTimeAsync(REFRESH_RETRY_DELAY_MS)
    await flushUntil(() => refresh.calls === 2)
    calls.push(refreshSession())
    retryReply.release()

    const outcomes = await Promise.all(calls)
    expect(outcomes).toStrictEqual(
      Array.from({ length: 4 }, () => ({ status: 'renewed' })),
    )
    expect(refresh.calls).toBe(2)
  })

  it('#11 401 복구 경로 — 인증 요청 401 unauthenticated 뒤 refresh 401 → 200이면 원 요청 2건·refresh 2건으로 원 요청이 성공한다', async () => {
    useAuthStore.getState().setAccessToken('stale-token')
    let protectedCalls = 0
    server.use(
      http.get('*/v1/things', ({ request }) => {
        protectedCalls += 1
        return request.headers.get('Authorization') === 'Bearer fresh-token'
          ? HttpResponse.json({ ok: true })
          : problem(401, 'unauthenticated')
      }),
    )
    const refresh = givenRefreshReplies(rejected, issued('fresh-token'))

    await expect(
      apiRequest('/v1/things', { auth: true }),
    ).resolves.toStrictEqual({ ok: true })
    expect(protectedCalls).toBe(2)
    expect(refresh.calls).toBe(2)
  })

  it('#18 테스트 기본 대기 — setup.ts 훅 상태에서 401 뒤 200이면 가짜 시계 없이 끝나고 요청은 2건이다', async () => {
    const refresh = givenRefreshReplies(rejected, issued('fresh-token'))
    const startedAt = performance.now()

    await expect(refreshSession()).resolves.toStrictEqual({
      status: 'renewed',
    })

    // 훅이 없으면 실물 0.3초를 그대로 기다린다.
    expect(performance.now() - startedAt).toBeLessThan(REFRESH_RETRY_DELAY_MS)
    expect(refresh.calls).toBe(2)
  })

  /**
   * 로그인 흔적 — SPEC-FDH-234-web-refresh §3.3 · FDH-234 SD-33.
   *
   * 묶음이 어떻게 끝났는지에 따라 `yris.sessionHint`·`yris.profile`을 쓰거나 지우거나 둔다.
   * 지우는 것은 「두 번 모두 401 `refresh-rejected`」 하나뿐이다.
   */
  describe('로그인 흔적', () => {
    const PROFILE = JSON.stringify({
      nickname: 'meowing',
      nicknameCode: '184233',
      email: 'member01@example.com',
    })
    const STALE_HINT = '1000'

    /** 지난 방문이 남긴 흔적과 프로필 캐시 — 묶음 시작보다 확실히 이르다. */
    function givenStaleTrace() {
      window.localStorage.setItem(STORAGE_KEYS.sessionHint, STALE_HINT)
      window.localStorage.setItem(STORAGE_KEYS.profile, PROFILE)
    }

    function storedHint() {
      return window.localStorage.getItem(STORAGE_KEYS.sessionHint)
    }

    function storedProfile() {
      return window.localStorage.getItem(STORAGE_KEYS.profile)
    }

    it.each([
      ['200', [issued('fresh-token')]],
      ['401 refresh-rejected → 200', [rejected, issued('fresh-token')]],
    ])(
      '재발급이 %s로 끝나면 흔적을 지금 시각으로 쓴다',
      async (_label, replies) => {
        givenStaleTrace()
        givenRefreshReplies(...replies)
        const before = Date.now()

        await expect(refreshSession()).resolves.toStrictEqual({
          status: 'renewed',
        })
        expect(Number(storedHint())).toBeGreaterThanOrEqual(before)
        expect(storedProfile()).toBe(PROFILE)
      },
    )

    it.each([
      ['첫 응답', [() => problem(403, 'reconsent-required')]],
      ['다시 보낸 응답', [rejected, () => problem(403, 'reconsent-required')]],
    ])(
      '%s이 403 reconsent-required면 흔적을 지금 시각으로 쓴다',
      async (_label, replies) => {
        givenRefreshReplies(...replies)
        const before = Date.now()

        await expect(refreshSession()).resolves.toMatchObject({
          status: 'reconsent',
        })
        expect(Number(storedHint())).toBeGreaterThanOrEqual(before)
      },
    )

    it('두 번 모두 401 refresh-rejected면 흔적과 프로필 캐시를 지우고 다른 키는 둔다', async () => {
      givenStaleTrace()
      window.localStorage.setItem(STORAGE_KEYS.language, 'ko')
      const refresh = givenRefreshReplies(rejected, rejected)

      await expect(refreshSession()).resolves.toStrictEqual({
        status: 'rejected',
      })
      expect(refresh.calls).toBe(2)
      expect(storedHint()).toBeNull()
      expect(storedProfile()).toBeNull()
      expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBe('ko')
    })

    it('두 번 모두 거절이어도 그사이 다른 탭이 흔적을 새로 썼으면 흔적과 프로필 캐시를 둔다', async () => {
      givenStaleTrace()
      let otherTabHint = ''
      const refresh = { calls: 0 }
      server.use(
        http.post('*/auth/refresh', () => {
          refresh.calls += 1
          if (refresh.calls === 2) {
            // 다른 탭이 재시도 대기 동안 로그인을 시작했다 — 묶음 시작 뒤 시각의 흔적이다.
            otherTabHint = String(Date.now())
            window.localStorage.setItem(STORAGE_KEYS.sessionHint, otherTabHint)
          }
          return rejected()
        }),
      )

      await expect(refreshSession()).resolves.toStrictEqual({
        status: 'rejected',
      })
      expect(refresh.calls).toBe(2)
      expect(storedHint()).toBe(otherTabHint)
      expect(storedProfile()).toBe(PROFILE)
    })

    it.each([
      ['401 → 500', [rejected, () => problem(500, 'internal-error')]],
      ['401 → 네트워크 오류', [rejected, () => HttpResponse.error()]],
      [
        '401 → 본문 깨진 401',
        [
          rejected,
          () => new HttpResponse('<html>gateway</html>', { status: 401 }),
        ],
      ],
      ['첫 응답 500', [() => problem(500, 'internal-error')]],
      ['첫 응답 네트워크 오류', [() => HttpResponse.error()]],
      [
        '첫 응답 본문 깨진 401',
        [() => new HttpResponse('<html>gateway</html>', { status: 401 })],
      ],
    ])(
      '%s로 끝나면 흔적과 프로필 캐시를 건드리지 않는다',
      async (_label, replies) => {
        givenStaleTrace()
        givenRefreshReplies(...replies)

        await expect(refreshSession()).resolves.toStrictEqual({
          status: 'rejected',
        })
        expect(storedHint()).toBe(STALE_HINT)
        expect(storedProfile()).toBe(PROFILE)
      },
    )

    it('대기 중 로그아웃·탈퇴가 재시도를 끊으면 흔적과 프로필 캐시를 건드리지 않는다', async () => {
      // 저장소 쓰기를 가짜 시계보다 먼저 한다 — jsdom이 storage 이벤트를 타이머로 걸어, 시계를 먼저
      // 켜면 그 타이머가 재시도 대기로 잘못 세어진다.
      givenStaleTrace()
      useRetryClock()
      const refresh = givenRefreshReplies(rejected, rejected)

      const pending = refreshSession()
      await untilRetryWaiting()
      cancelRefreshRetry()

      await expect(pending).resolves.toStrictEqual({ status: 'rejected' })
      expect(refresh.calls).toBe(1)
      // 끊긴 경우의 삭제는 로그아웃·탈퇴의 `yris.` 접두 일괄 삭제가 맡는다.
      expect(storedHint()).toBe(STALE_HINT)
      expect(storedProfile()).toBe(PROFILE)
    })
  })
})

describe('ApiError.retryAfterSeconds (SPEC-FDH-112-web §3.4)', () => {
  function retryAfterOf(headerValue: string | null) {
    server.use(
      http.get('*/v1/things', () =>
        HttpResponse.json(
          { type: 'recall-busy', status: 429, instance: '/mock' },
          {
            status: 429,
            headers: headerValue === null ? {} : { 'Retry-After': headerValue },
          },
        ),
      ),
    )
    return apiRequest('/v1/things', { auth: true }).then(
      () => {
        throw new Error('성공하면 안 된다')
      },
      (error: unknown) => (error as ApiError).retryAfterSeconds,
    )
  }

  it('Retry-After가 0 이상 정수면 그 초를 싣는다', async () => {
    useAuthStore.getState().setAccessToken('token')
    await expect(retryAfterOf('2')).resolves.toBe(2)
    await expect(retryAfterOf('0')).resolves.toBe(0)
  })

  it('Retry-After가 날짜 형식이거나 없으면 null이다', async () => {
    useAuthStore.getState().setAccessToken('token')
    await expect(retryAfterOf('Wed, 21 Oct 2026 07:28:00 GMT')).resolves.toBe(
      null,
    )
    await expect(retryAfterOf(null)).resolves.toBe(null)
  })

  it('비인증 요청의 오류에도 Retry-After를 싣는다', async () => {
    server.use(
      http.get('*/v1/things', () =>
        HttpResponse.json(
          { type: 'recall-unavailable', status: 503 },
          { status: 503, headers: { 'Retry-After': '5' } },
        ),
      ),
    )
    await expect(apiRequest('/v1/things')).rejects.toMatchObject({
      status: 503,
      retryAfterSeconds: 5,
    })
  })

  it('네트워크 오류는 type network-error·상태 0이고 Retry-After가 없다', async () => {
    server.use(http.get('*/v1/things', () => HttpResponse.error()))
    await expect(apiRequest('/v1/things')).rejects.toMatchObject({
      type: 'network-error',
      status: 0,
      retryAfterSeconds: null,
    })
  })
})

describe('방문자 번호 응답 헤더 (SPEC-FDH-12-fe-panel 케이스 63)', () => {
  const A = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b'

  it('케이스 63 — core 응답의 X-Yris-Visitor-Id를 저장소에 적는다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json(
          { items: [] },
          { headers: { 'X-Yris-Visitor-Id': A } },
        ),
      ),
    )
    await apiRequest('/v1/anime')
    expect(readVisitorId()).toBe(A)
  })

  it('케이스 63 — cowatch 응답의 헤더는 적지 않는다', async () => {
    server.use(
      http.get(`${COWATCH_API_BASE_URL}/v1/cowatch/rooms`, () =>
        HttpResponse.json(
          { items: [] },
          { headers: { 'X-Yris-Visitor-Id': A } },
        ),
      ),
    )
    await apiRequest('/v1/cowatch/rooms', { target: 'cowatch' })
    expect(readVisitorId()).toBeNull()
  })
})
