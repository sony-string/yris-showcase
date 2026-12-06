import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  createBlockHttp,
  createBlockStore,
  visibleRows,
  type BlockHttp,
} from '@/lib/cowatch/chat/block'
import type { Row } from '@/lib/cowatch/chat/chat-store'

/** SPEC-FDH-243-block-ui §4 U 케이스 1~11. */

type ListReply = Awaited<ReturnType<BlockHttp['list']>>

const ok = (userIds: string[]): ListReply => ({
  status: 200,
  body: { userIds },
})
const unavailable: ListReply = { status: 503, body: null }

/** 신호가 끊길 때까지 응답하지 않는다 — 10초 시간 초과 경로. */
const hang = (signal: AbortSignal) =>
  new Promise<never>((_, reject) => {
    signal.addEventListener('abort', () => reject(new Error('aborted')))
  })

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((r) => (resolve = r))
  return { promise, resolve }
}

/** 가짜 BlockHttp — GET은 `lists` 순서대로 답하고, 다 쓰면 응답하지 않는다. */
function setup(...lists: Array<ListReply | Promise<ListReply> | 'hang'>) {
  const listAt: number[] = []
  const http = {
    list: vi.fn((signal: AbortSignal) => {
      listAt.push(Date.now())
      const reply = lists.shift() ?? 'hang'
      return reply === 'hang' ? hang(signal) : Promise.resolve(reply)
    }),
    put: vi.fn<BlockHttp['put']>(),
  }
  const store = createBlockStore(http)
  const states: string[] = []
  const changed = vi.fn(() => states.push(store.state()))
  store.onChange(changed)
  return { http, store, changed, states, listAt }
}

/** 받음 상태까지 — 이후 `onChange` 횟수만 센다. */
async function ready(blocked: string[] = []) {
  const ctx = setup(ok(blocked))
  ctx.store.start()
  await flush()
  ctx.changed.mockClear()
  return ctx
}

const flush = () => vi.advanceTimersByTimeAsync(0)

beforeEach(() => {
  vi.useFakeTimers({ now: 0 })
})
afterEach(() => {
  vi.useRealTimers()
})

describe('BlockStore 불러오기', () => {
  it('1 불러오기 성공', async () => {
    const { http, store, changed } = setup(ok(['U2']))
    store.start()
    await flush()
    expect(http.list).toHaveBeenCalledTimes(1)
    expect(store.state()).toBe('ready')
    expect(store.isBlocked('U2')).toBe(true)
    expect(store.isBlocked('U1')).toBe(false)
    expect(changed).toHaveBeenCalledTimes(1)
  })

  it('2 방 이동·재접속 — 받은 뒤엔 다시 부르지 않는다', async () => {
    const { http, store, changed } = await ready(['U2'])
    store.start()
    await vi.advanceTimersByTimeAsync(60_000)
    expect(http.list).toHaveBeenCalledTimes(1)
    expect(changed).not.toHaveBeenCalled()
    expect(store.isBlocked('U2')).toBe(true)
  })

  it('3 불러오기 재시도 — 0·5·10·15초, 첫 실패 뒤 retrying', async () => {
    const { store, states, listAt } = setup(
      unavailable,
      unavailable,
      unavailable,
      ok(['U2']),
    )
    store.start()
    await flush()
    expect(store.state()).toBe('retrying')
    await vi.advanceTimersByTimeAsync(15_000)
    expect(listAt).toEqual([0, 5_000, 10_000, 15_000])
    expect(states).toEqual(['retrying', 'ready'])
    expect(store.isBlocked('U2')).toBe(true)
  })

  it('4 형식 불일치 — 실패로 보고 5초 뒤 재시도', async () => {
    const { store, listAt } = setup(
      { status: 200, body: { userIds: 'x' } },
      ok(['U2']),
    )
    store.start()
    await flush()
    expect(store.state()).toBe('retrying')
    expect(store.isBlocked('x')).toBe(false)
    await vi.advanceTimersByTimeAsync(5_000)
    expect(listAt).toEqual([0, 5_000])
    expect(store.state()).toBe('ready')
  })

  it('4 시간 초과 — 10초에 요청을 끊고 5초 뒤 재시도', async () => {
    const { http, store, listAt } = setup('hang', ok(['U2']))
    store.start()
    await vi.advanceTimersByTimeAsync(9_999)
    expect(store.state()).toBe('loading')
    const signal = http.list.mock.lastCall?.[0]
    expect(signal?.aborted).toBe(false)
    await vi.advanceTimersByTimeAsync(1)
    expect(signal?.aborted).toBe(true)
    expect(store.state()).toBe('retrying')
    await vi.advanceTimersByTimeAsync(5_000)
    expect(listAt).toEqual([0, 15_000])
    expect(store.state()).toBe('ready')
  })

  it('5 닫은 뒤 도착한 응답 — GET 200은 버리고 재시도 0', async () => {
    const answer = deferred<ListReply>()
    const { http, store, changed } = setup(answer.promise)
    store.start()
    await flush()
    store.dispose()
    answer.resolve(ok(['U2']))
    await vi.advanceTimersByTimeAsync(60_000)
    expect(store.state()).toBe('loading')
    expect(store.isBlocked('U2')).toBe(false)
    expect(changed).not.toHaveBeenCalled()
    expect(http.list).toHaveBeenCalledTimes(1)
  })

  it('5 닫은 뒤 도착한 응답 — 재시도 대기 중 닫으면 재시도 0', async () => {
    const { http, store } = setup(unavailable, ok(['U2']))
    store.start()
    await flush()
    expect(store.state()).toBe('retrying')
    store.dispose()
    await vi.advanceTimersByTimeAsync(60_000)
    expect(http.list).toHaveBeenCalledTimes(1)
    expect(store.isBlocked('U2')).toBe(false)
  })

  it('5 닫은 뒤 도착한 응답 — PUT 200은 집합에 더하지 않는다', async () => {
    const { http, store, changed } = await ready()
    const answer = deferred<{ status: number }>()
    http.put.mockReturnValueOnce(answer.promise)
    const result = store.block('U3', 'R1')
    store.dispose()
    answer.resolve({ status: 200 })
    await result
    await vi.advanceTimersByTimeAsync(60_000)
    expect(store.isBlocked('U3')).toBe(false)
    expect(store.state()).toBe('ready')
    expect(changed).not.toHaveBeenCalled()
    expect(http.list).toHaveBeenCalledTimes(1)
  })
})

describe('BlockStore 차단', () => {
  it('6 차단 성공', async () => {
    const { http, store, changed } = await ready()
    http.put.mockResolvedValueOnce({ status: 200 })
    expect(await store.block('U3', 'R1')).toBe('blocked')
    expect(http.put).toHaveBeenCalledWith('U3', 'R1', expect.any(AbortSignal))
    expect(store.isBlocked('U3')).toBe(true)
    expect(changed).toHaveBeenCalledTimes(1)
  })

  it('7 가득 참', async () => {
    const { http, store, changed } = await ready(['U2'])
    http.put.mockResolvedValueOnce({ status: 409 })
    expect(await store.block('U3', 'R1')).toBe('full')
    expect(store.isBlocked('U3')).toBe(false)
    expect(store.isBlocked('U2')).toBe(true)
    expect(changed).not.toHaveBeenCalled()
  })

  it('8 실패 — 503 · 400 · 네트워크 오류 · 10초 초과', async () => {
    const { http, store, changed } = await ready(['U2'])
    http.put
      .mockResolvedValueOnce({ status: 503 })
      .mockResolvedValueOnce({ status: 400 })
      .mockRejectedValueOnce(new TypeError('Failed to fetch'))
      .mockImplementationOnce((_userId, _roomId, signal) => hang(signal))
    expect(await store.block('U3', 'R1')).toBe('failed')
    expect(await store.block('U3', 'R1')).toBe('failed')
    expect(await store.block('U3', 'R1')).toBe('failed')
    const late = store.block('U3', 'R1')
    await vi.advanceTimersByTimeAsync(10_000)
    expect(await late).toBe('failed')
    expect(http.put.mock.lastCall?.[2].aborted).toBe(true)
    expect(store.isBlocked('U3')).toBe(false)
    expect(store.isBlocked('U2')).toBe(true)
    expect(changed).not.toHaveBeenCalled()
  })
})

describe('createBlockHttp', () => {
  it('§3.1 경로 — list는 200일 때만 본문, put은 차단한 방을 본문에 싣는 PUT', async () => {
    const request = vi.fn<Parameters<typeof createBlockHttp>[0]>()
    request
      .mockResolvedValueOnce(Response.json({ userIds: ['U2'] }))
      .mockResolvedValueOnce(new Response(null, { status: 503 }))
      .mockResolvedValueOnce(new Response(null, { status: 409 }))
    const http = createBlockHttp(request)
    const signal = new AbortController().signal
    expect(await http.list(signal)).toEqual({
      status: 200,
      body: { userIds: ['U2'] },
    })
    expect(await http.list(signal)).toEqual({ status: 503, body: null })
    expect(await http.put('U3', 'R1', signal)).toEqual({ status: 409 })
    expect(request.mock.calls).toEqual([
      ['cowatch', '/v1/blocked-users', { signal }],
      ['cowatch', '/v1/blocked-users', { signal }],
      [
        'cowatch',
        '/v1/blocked-users/U3',
        {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: '{"roomId":"R1"}',
          signal,
        },
      ],
    ])
  })
})

const messageRow = (n: number, userId: string): Row => ({
  kind: 'message',
  key: `m:${n}`,
  state: 'confirmed',
  message: {
    messageId: `m_${n}`,
    userId,
    nickname: `닉${n}`,
    nicknameCode: '000123',
    text: `본문 ${n}`,
    requestId: null,
    moderation: 'clean',
    serverTimeMs: n,
    kind: 'chat',
  },
  mine: false,
  timeMs: n,
})

const isU2 = (userId: string) => userId === 'U2'

describe('visibleRows', () => {
  it('9 필터링 — 차단한 사람 메시지만 빼고 알림 줄은 남긴다', () => {
    const notice: Row = {
      kind: 'notice',
      key: 'n:1',
      notice: { type: 'ended' },
    }
    const rows = [
      messageRow(1, 'U1'),
      messageRow(2, 'U2'),
      notice,
      messageRow(3, 'U2'),
    ]
    expect(visibleRows(rows, isU2)).toEqual([rows[0], notice])
    expect(rows).toHaveLength(4)
  })

  it('10 최근 50개 중 10개', () => {
    const rows = Array.from({ length: 50 }, (_, i) =>
      messageRow(i, i % 5 === 0 ? 'U2' : 'U1'),
    )
    expect(visibleRows(rows, isU2)).toHaveLength(40)
  })

  it('11 알림 줄 유지 — 새 방장이 차단한 사람이어도', () => {
    const notice: Row = {
      kind: 'notice',
      key: 'n:1',
      notice: { type: 'host-changed', nickname: '닉2' },
    }
    const rows = [messageRow(2, 'U2'), notice]
    expect(visibleRows(rows, isU2)).toEqual([notice])
  })
})
