import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { ChatCodec, type ChatMessage } from '@/lib/chat/chat-codec'
import { createChatStore, type ChatStore } from '@/lib/chat/chat-store'
import { roomSnapshotSchema } from '@/schemas/room-snapshot'
import {
  resetOpenRoomsStore,
  useOpenRoomsStore,
} from '@/stores/open-rooms-store'
import { createRealtimeConnection } from '@/realtime/connection'
import { newRequestId } from '@/realtime/request-id'
import type { RealtimeConnection } from '@/realtime/types'
import { createFakeAccount } from '@/test/realtime-harness'

/**
 * SPEC-FDH-237-chat-ui §7 작업 6 — cowatch-api `stub`(계약 9-1)에 진짜 연결 둘(U1·U2)을 붙여 채팅
 * 모듈(`ChatCodec`·`ChatStore`)이 서버 원소·REST 모양과 맞는지, 같은 방에서 중복 0·누락 0인지 본다.
 * `use-chat-room`이 하는 순서(`ready` → 최근 50개 → 합치기 → 대기분 보내기)를 그대로 따라 한다.
 * `npm run test:integration` — README 「통합 시험」.
 */

const BASE = process.env.COWATCH_STUB_URL ?? 'http://localhost:18082'
const USERS = {
  U1: '00000000-0000-7000-8000-000000000001',
  U2: '00000000-0000-7000-8000-000000000002',
} as const
type User = keyof typeof USERS
const R1 = 'r_00000000000070008000000000000101'

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))

async function waitFor(check: () => boolean, ms: number, label: string) {
  const deadline = Date.now() + ms
  while (Date.now() < deadline) {
    if (check()) return
    await sleep(50)
  }
  throw new Error(`${ms}ms 안에 ${label}이(가) 되지 않았습니다`)
}

const post = (path: string, body?: unknown, token?: string) =>
  fetch(`${BASE}${path}`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })

const tokens = new Map<User, string>()
async function tokenOf(user: User): Promise<string> {
  const cached = tokens.get(user)
  if (cached) return cached
  const response = await post('/stub/tokens', { user })
  const { accessToken } = (await response.json()) as { accessToken: string }
  tokens.set(user, accessToken)
  return accessToken
}

interface Client {
  connection: RealtimeConnection
  store: ChatStore
  rejected: string[]
  send(text: string): void
}

const clients: Client[] = []

function startClient(user: User): Client {
  const account = createFakeAccount()
  account.set({ state: 'signed-in', uid: USERS[user] })
  const connection = createRealtimeConnection({
    cowatchBaseUrl: BASE,
    clientVersion: '0.1.0',
    getAccessToken: () => tokenOf(user),
    getVisitorId: async () => null,
    subscribeAccount: account.subscribeAccount,
    onAccountChange: account.onAccountChange,
    apiFetch: async (_target, path, init = {}) =>
      fetch(`${BASE}${path}`, {
        ...init,
        headers: { Authorization: `Bearer ${await tokenOf(user)}` },
      }),
    openRooms: useOpenRoomsStore,
    webSocketFactory: (url) => new WebSocket(url, ['v12.stomp']),
  })
  const store = createChatStore({ myUserId: USERS[user], newRequestId })
  const rejected: string[] = []
  const flush = () => {
    for (const { requestId, text } of store.due(Date.now()).resend)
      connection.send(R1, 'chat', { text }, requestId)
  }
  connection.onMessage(R1, 'chat', (body) => {
    if (Array.isArray(body))
      store.applyRealtime(
        body
          .map(ChatCodec.fromWire)
          .filter((m): m is ChatMessage => m !== null),
      )
  })
  connection.onError(R1, 'chat', (problem) => {
    const reason = store.applyError(problem)
    if (reason) rejected.push(reason)
  })
  connection.subscribeRoomConnection(R1, (value) => {
    if (value !== 'ready') return store.beginSubscribe()
    void (async () => {
      const response = await fetch(`${BASE}/v1/rooms/${R1}/messages`, {
        headers: { Authorization: `Bearer ${await tokenOf(user)}` },
      })
      const body = (await response.json()) as { messages: unknown[] }
      store.applyRecent(
        body.messages
          .map(ChatCodec.fromRest)
          .filter((m): m is ChatMessage => m !== null),
      )
      store.setConnected(true)
      flush()
    })()
  })
  const client: Client = {
    connection,
    store,
    rejected,
    send(text) {
      const result = store.send(text, Date.now())
      if ('requestId' in result)
        connection.send(R1, 'chat', { text }, result.requestId)
    },
  }
  clients.push(client)
  return client
}

const ids = (client: Client) =>
  client.store
    .rows()
    .flatMap((row) =>
      row.kind === 'message' && 'messageId' in row.message
        ? [row.message.messageId]
        : [],
    )

const confirmedTexts = (client: Client) =>
  client.store
    .rows()
    .flatMap((row) =>
      row.kind === 'message' && row.state === 'confirmed'
        ? [row.message.text]
        : [],
    )

beforeEach(async () => {
  const deadline = Date.now() + 120_000
  while (
    !(await post('/stub/tokens', { user: 'U1' }).then(
      (r) => r.ok,
      () => false,
    ))
  ) {
    if (Date.now() > deadline) throw new Error('stub 서버가 뜨지 않았습니다')
    await sleep(500)
  }
  const reset = await post('/stub/reset')
  expect(reset.ok).toBe(true)
  // 두 사람 모두 R1 참여자로 — 입장은 멱등이다(계약 4-2).
  for (const user of ['U1', 'U2'] as const)
    expect(
      (await post(`/v1/rooms/${R1}/join`, {}, await tokenOf(user))).ok,
    ).toBe(true)
  const response = await fetch(`${BASE}/v1/rooms/${R1}`, {
    headers: { Authorization: `Bearer ${await tokenOf('U1')}` },
  })
  const snapshot = roomSnapshotSchema.parse(await response.json())
  useOpenRoomsStore.setState({
    rooms: [
      {
        roomId: R1,
        snapshot,
        viewerCount: snapshot.viewerCount,
        closed: null,
      },
    ],
  })
})

afterEach(() => {
  for (const client of clients.splice(0)) client.connection.dispose()
  resetOpenRoomsStore()
})

describe('채팅 — stub 서버 교차 확인', () => {
  it('두 사람이 주고받으면 양쪽 목록이 같고 중복·누락이 없다', async () => {
    const u1 = startClient('U1')
    const u2 = startClient('U2')
    await waitFor(
      () =>
        [u1, u2].every((c) => c.connection.getRoomConnection(R1) === 'ready'),
      15_000,
      '두 연결 ready',
    )
    await sleep(500)

    // /stub/reset은 채팅 기록을 지우지 않는다 — 이번 실행의 글만 표식으로 센다.
    const tag = newRequestId()
    const texts = [
      `${tag} 안녕 <b>굵게</b>`,
      `${tag} 연속 1`,
      `${tag} 연속 2`,
      `${tag} 연속 3`,
      `${tag} 👨‍👩‍👧 ZWJ 보존`,
    ]
    u1.send(texts[0] ?? '')
    for (const text of texts.slice(1, 4)) u2.send(text)
    u1.send(texts[4] ?? '')

    const mine = (client: Client) =>
      confirmedTexts(client).filter((text) => text.startsWith(tag))
    await waitFor(
      () => [u1, u2].every((c) => mine(c).length === 5),
      10_000,
      '양쪽 5개 확정',
    )
    expect(new Set(mine(u1))).toEqual(new Set(texts))
    expect(new Set(ids(u1))).toEqual(new Set(ids(u2)))
    expect(ids(u1)).toHaveLength(new Set(ids(u1)).size)

    // 닉네임은 서버가 채운다 — 내 행도 확정되면 서버 값
    expect(
      u2.store
        .rows()
        .every(
          (row) =>
            row.kind !== 'message' ||
            !('nickname' in row.message) ||
            row.message.nickname !== null,
        ),
    ).toBe(true)

    // 패널을 다시 연 것처럼 새 모듈 — 최근 50개 조회만으로 같은 5개, 중복 없음
    const reopened = startClient('U1')
    await waitFor(() => mine(reopened).length === 5, 10_000, '재열기 5개')
    expect(ids(reopened)).toHaveLength(new Set(ids(reopened)).size)
    // 순서는 다를 수 있다 — 보낸 화면은 내 글 자리를 고정하고(LD-9) 재열기는 messageId 순이다.
    expect(new Set(ids(u1))).toEqual(new Set([...ids(u1), ...ids(reopened)]))
  })

  it('서버 검증 거부는 사유로 돌아오고 행이 빠진다', async () => {
    const u1 = startClient('U1')
    await waitFor(
      () => u1.connection.getRoomConnection(R1) === 'ready',
      15_000,
      'ready',
    )
    await sleep(300)
    // 사전 판정을 건너뛴 것처럼 — 대기 행을 만들고 서버에는 빈 본문을 보낸다
    const result = u1.store.send('보일 글', Date.now())
    if (!('requestId' in result)) throw new Error('사전 판정에 걸림')
    u1.connection.send(R1, 'chat', { text: '   ' }, result.requestId)
    await waitFor(() => u1.rejected.length === 1, 5_000, '거부 수신')
    expect(u1.rejected).toEqual(['chat-empty'])
    expect(confirmedTexts(u1)).not.toContain('보일 글')
    expect(
      u1.store
        .rows()
        .some(
          (row) => row.kind === 'message' && row.message.text === '보일 글',
        ),
    ).toBe(false)
  })
})
