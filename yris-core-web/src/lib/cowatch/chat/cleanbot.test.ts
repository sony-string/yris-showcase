import { afterEach, describe, expect, it, vi } from 'vitest'
import { ChatCodec, type ChatMessage } from '@/lib/cowatch/chat/chat-codec'
import {
  createChatStore,
  isMasked,
  type ChatStore,
} from '@/lib/cowatch/chat/chat-store'
import { createCleanbotSetting } from '@/lib/cowatch/chat/cleanbot'

/** SPEC-FDH-240-cleanbot-ui §4 U 케이스 1~17. */

// 고정 데이터(계약 8-1절): 나 = U3, 다른 참가자 = U1 · U2.
const ME = 'U3'
const BASE_MS = Date.parse('2026-09-28T12:00:00Z')

/** n번째 메시지 ID — 앞 48비트는 BASE_MS + n초. */
const mid = (n: number) =>
  `m_${(BASE_MS + n * 1000).toString(16).padStart(12, '0')}${n.toString(16).padStart(20, '0')}`

const msg = (n: number, extra: Partial<ChatMessage> = {}): ChatMessage => ({
  kind: 'chat',
  messageId: mid(n),
  userId: 'U1',
  nickname: `닉${n}`,
  nicknameCode: '000123',
  text: `본문 ${n}`,
  requestId: null,
  moderation: 'clean',
  serverTimeMs: BASE_MS + n * 1000,
  ...extra,
})

const bad = (n: number, extra: Partial<ChatMessage> = {}) =>
  msg(n, { moderation: 'profanity', ...extra })

const range = (from: number, to: number) =>
  Array.from({ length: to - from + 1 }, (_, i) => msg(from + i))

function setup() {
  let seq = 0
  return createChatStore({
    myUserId: ME,
    newRequestId: () => `req${String(++seq).padStart(5, '0')}`,
  })
}

/** 지금 가림인 행의 key — 남의 확정 행은 messageId다. */
function maskedKeys(store: ChatStore): string[] {
  const { rows, cleanbot, revealed } = store.snapshot()
  return rows
    .filter((row) => isMasked(row, { myUserId: ME, cleanbot, revealed }))
    .map((row) => row.key)
}

describe('ChatCodec 처리 상태', () => {
  const wire = (extra: Record<string, unknown>) =>
    ChatCodec.fromWire({ i: mid(1), u: 'U1', b: 'x', ...extra })?.moderation
  const rest = (moderation: unknown) =>
    ChatCodec.fromRest({
      messageId: mid(1),
      sender: { userId: 'U1' },
      text: 'x',
      moderation,
    })?.moderation

  it('1 실시간 처리 상태 — f 없음 / profanity / 모르는 값', () => {
    expect(wire({})).toBe('clean')
    expect(wire({ f: 'profanity' })).toBe('profanity')
    expect(wire({ f: 'spoiler' })).toBe('spoiler')
  })

  it('2 REST 처리 상태 — clean / profanity / null', () => {
    expect(rest('clean')).toBe('clean')
    expect(rest('profanity')).toBe('profanity')
    expect(rest(null)).toBe('clean')
  })
})

describe('ChatStore 가림 계산', () => {
  it('3 켜짐·꺼짐', () => {
    const store = setup()
    store.applyRecent([bad(1)])
    expect(maskedKeys(store)).toEqual([mid(1)])
    store.setCleanbot(false)
    expect(store.snapshot().cleanbot).toBe(false)
    expect(maskedKeys(store)).toEqual([])
  })

  it('4 내 메시지 — 이 기기 · 다른 기기 · 전송 중 · 실패 모두 원문', () => {
    const store = setup()
    store.applyRecent([])
    const sent = store.send('욕설', 0)
    if (!('requestId' in sent)) throw new Error('send 거부')
    // 이 기기에서 보낸 것의 확정 에코 · 다른 기기에서 보낸 것
    store.applyRealtime([
      bad(1, { userId: ME, requestId: sent.requestId }),
      bad(2, { userId: ME }),
    ])
    store.send('실패할 것', 0)
    store.due(3_000)
    store.send('전송 중', 3_000)

    const states = store
      .rows()
      .map((row) => (row.kind === 'message' ? row.state : row.kind))
    expect(states).toEqual(['confirmed', 'confirmed', 'failed', 'sending'])
    expect(maskedKeys(store)).toEqual([])
  })

  it('5 모르는 값은 가리지 않음', () => {
    const store = setup()
    store.applyRecent([msg(1, { moderation: 'spoiler' })])
    expect(maskedKeys(store)).toEqual([])
  })

  it('6 알림 줄은 가리지 않음', () => {
    const store = setup()
    store.applyRecent([])
    store.applyRoomEvent({
      eventId: 'e1',
      type: 'room.host-changed',
      payload: { host: { userId: 'U2', nickname: '영표' } },
    })
    expect(store.rows()).toHaveLength(1)
    expect(store.rows()[0]?.kind).toBe('notice')
    expect(maskedKeys(store)).toEqual([])
  })

  it('7 최근 50개 — 남의 profanity 2개만', () => {
    const store = setup()
    const items = range(1, 50).map((m, i) =>
      i === 9 || i === 29 ? { ...m, moderation: 'profanity' } : m,
    )
    store.applyRecent(items)
    expect(maskedKeys(store)).toEqual([mid(10), mid(30)])
  })

  it('8 즉시 전환 — 전환 뒤 도착분도 같은 규칙', () => {
    const store = setup()
    store.applyRecent([bad(1)])
    store.applyRealtime([bad(2, { userId: 'U2' }), bad(3)])
    expect(maskedKeys(store)).toEqual([mid(1), mid(2), mid(3)])

    store.setCleanbot(false)
    expect(maskedKeys(store)).toEqual([])
    store.applyRealtime([bad(4)])
    expect(maskedKeys(store)).toEqual([])

    store.setCleanbot(true)
    expect(maskedKeys(store)).toEqual([mid(1), mid(2), mid(3), mid(4)])
    store.applyRealtime([bad(5)])
    expect(maskedKeys(store)).toEqual([mid(1), mid(2), mid(3), mid(4), mid(5)])
  })

  describe('눌러서 보기', () => {
    afterEach(() => {
      vi.restoreAllMocks()
    })

    it('9 그 메시지만 원문, 설정·처리 상태·원문 불변, HTTP 0', () => {
      const fetchSpy = vi.spyOn(globalThis, 'fetch')
      const store = setup()
      store.applyRecent([bad(1, { text: '원문 A' }), bad(2)])
      store.reveal(mid(1))

      expect(maskedKeys(store)).toEqual([mid(2)])
      expect(store.snapshot().cleanbot).toBe(true)
      expect(store.snapshot().revealed).toEqual(new Set([mid(1)]))
      const a = store.rows()[0]
      expect(a?.kind === 'message' && a.message).toMatchObject({
        moderation: 'profanity',
        text: '원문 A',
      })
      expect(fetchSpy).not.toHaveBeenCalled()
    })

    it('10 껐다 켜면 다시 가림', () => {
      const store = setup()
      store.applyRecent([bad(1)])
      store.reveal(mid(1))
      // 같은 값이면 집합을 비우지 않는다(§5.1)
      store.setCleanbot(true)
      expect(maskedKeys(store)).toEqual([])

      store.setCleanbot(false)
      store.setCleanbot(true)
      expect(store.snapshot().revealed.size).toBe(0)
      expect(maskedKeys(store)).toEqual([mid(1)])
    })

    it('11 재접속 교체 뒤에도 messageId로 유지', () => {
      const store = setup()
      // A(1번)를 눌러 본 뒤 목록 상한(500행)으로 밀려나게 해, 새 50개가 기존 목록과 겹치지 않게 한다
      store.applyRecent([bad(1), ...range(2, 500)])
      store.reveal(mid(1))
      store.applyRealtime([msg(501)])

      store.beginSubscribe()
      store.applyRecent([bad(1), ...range(1001, 1049)])
      // 교체됐다 — 기존 행(2~501)이 없다
      expect(store.rows()).toHaveLength(50)
      expect(store.rows().some((row) => row.key === mid(2))).toBe(false)
      expect(store.snapshot().revealed.has(mid(1))).toBe(true)
      expect(maskedKeys(store)).toEqual([])
    })
  })
})

describe('CleanbotSetting', () => {
  type ApiFetch = Parameters<typeof createCleanbotSetting>[0]
  const PATH = '/v1/chat/settings/cleanbot'

  const json = (body: unknown, status = 200) =>
    new Response(JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    })

  function deferred() {
    let resolve!: (response: Response) => void
    const promise = new Promise<Response>((r) => {
      resolve = r
    })
    return { promise, resolve }
  }

  /** 응답하지 않는 서버 — 요청이 끊기면 진짜 fetch처럼 AbortError로 끝난다. */
  const hang: ApiFetch = (_target, _path, init) =>
    new Promise((_, reject) => {
      init?.signal?.addEventListener('abort', () =>
        reject(new DOMException('aborted', 'AbortError')),
      )
    })

  function setupSetting(impl: ApiFetch) {
    const request = vi.fn(impl)
    const setting = createCleanbotSetting(request)
    const changes: boolean[] = []
    setting.onChange((enabled) => changes.push(enabled))
    return { request, setting, changes }
  }

  afterEach(() => {
    vi.useRealTimers()
  })

  it('12 응답 전 — 켜짐 · busy', () => {
    const { setting, request } = setupSetting(() => new Promise(() => {}))
    void setting.load()
    expect(setting.value()).toBe(true)
    expect(setting.busy()).toBe(true)
    expect(request).toHaveBeenCalledTimes(1)
    expect(request.mock.calls[0]?.[0]).toBe('cowatch')
    expect(request.mock.calls[0]?.[1]).toBe(PATH)
    expect(request.mock.calls[0]?.[2]?.method).toBeUndefined()
  })

  it('13 읽기 성공 — 응답값으로', async () => {
    const { setting, changes } = setupSetting(async () =>
      json({ enabled: false }),
    )
    await setting.load()
    expect(setting.value()).toBe(false)
    expect(changes).toEqual([false])
    expect(setting.busy()).toBe(false)
  })

  describe('14 읽기 실패 — 켜짐 유지, 안내 없음', () => {
    const expectFallback = (
      setting: ReturnType<typeof createCleanbotSetting>,
      changes: boolean[],
    ) => {
      expect(setting.value()).toBe(true)
      expect(setting.busy()).toBe(false)
      expect(setting.failed()).toBe(false)
      expect(changes).toEqual([])
    }

    it('500', async () => {
      const { setting, changes } = setupSetting(async () =>
        json({ type: 'x' }, 500),
      )
      await setting.load()
      expectFallback(setting, changes)
    })

    it('모양 틀림 {"enabled":"no"}', async () => {
      const { setting, changes } = setupSetting(async () =>
        json({ enabled: 'no' }),
      )
      await setting.load()
      expectFallback(setting, changes)
    })

    it('5초 무응답 — 요청 취소', async () => {
      vi.useFakeTimers()
      const { setting, changes, request } = setupSetting(hang)
      const loading = setting.load()
      await vi.advanceTimersByTimeAsync(4_999)
      expect(setting.busy()).toBe(true)
      await vi.advanceTimersByTimeAsync(1)
      await loading
      expect(request.mock.calls[0]?.[2]?.signal?.aborted).toBe(true)
      expectFallback(setting, changes)
    })
  })

  it('15 화면 먼저, 저장 뒤 — onChange가 PUT보다 먼저, PUT(false) 1회', async () => {
    const order: string[] = []
    const put = deferred()
    const { setting, request } = setupSetting((_target, _path, init) => {
      order.push(`request:${init?.method}`)
      return put.promise
    })
    setting.onChange((enabled) => order.push(`change:${enabled}`))

    const saving = setting.toggle()
    expect(setting.value()).toBe(false)
    expect(setting.busy()).toBe(true)
    expect(order).toEqual(['change:false', 'request:PUT'])
    expect(request).toHaveBeenCalledTimes(1)
    const [target, path, init] = request.mock.calls[0] ?? []
    expect(target).toBe('cowatch')
    expect(path).toBe(PATH)
    expect(init?.headers).toEqual({ 'Content-Type': 'application/json' })
    expect(JSON.parse(String(init?.body))).toEqual({ enabled: false })

    put.resolve(json({ enabled: false }))
    await saving
    expect(setting.busy()).toBe(false)
    expect(setting.value()).toBe(false)
    expect(setting.failed()).toBe(false)
    expect(order).toEqual(['change:false', 'request:PUT'])
  })

  describe('16 저장 실패 되돌림', () => {
    const expectRolledBack = (
      setting: ReturnType<typeof createCleanbotSetting>,
      changes: boolean[],
    ) => {
      expect(setting.value()).toBe(true)
      expect(changes).toEqual([false, true])
      expect(setting.failed()).toBe(true)
      expect(setting.busy()).toBe(false)
    }

    it('PUT 500', async () => {
      const { setting, changes } = setupSetting(async () =>
        json({ type: 'x' }, 500),
      )
      await setting.toggle()
      expectRolledBack(setting, changes)
    })

    it('10초 무응답', async () => {
      vi.useFakeTimers()
      const { setting, changes, request } = setupSetting(hang)
      const saving = setting.toggle()
      await vi.advanceTimersByTimeAsync(9_999)
      expect(setting.busy()).toBe(true)
      expect(setting.failed()).toBe(false)
      await vi.advanceTimersByTimeAsync(1)
      await saving
      expect(request.mock.calls[0]?.[2]?.signal?.aborted).toBe(true)
      expectRolledBack(setting, changes)
    })
  })

  it('17 실패 안내 지우기 — 다시 누름 / 설정 패널 닫힘', async () => {
    const failing = async () => json({ type: 'x' }, 500)

    const first = setupSetting(failing)
    await first.setting.toggle()
    expect(first.setting.failed()).toBe(true)
    const again = first.setting.toggle()
    expect(first.setting.failed()).toBe(false)
    await again

    const second = setupSetting(failing)
    await second.setting.toggle()
    expect(second.setting.failed()).toBe(true)
    second.setting.dismissFailure()
    expect(second.setting.failed()).toBe(false)
  })
})
