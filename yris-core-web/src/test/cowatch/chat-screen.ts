import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse, type JsonBodyType } from 'msw'
import { expect, vi } from 'vitest'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_REQUESTER, toMockSnapshot } from '@/mocks/cowatch-catalog'
import { getMockCowatchRooms, MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { i18n, type Language } from '@/lib/i18n'
import type { SyncPosition, SyncStateFull } from '@/lib/cowatch/sync/schemas'
import { latestSocket } from '@/test/cowatch/fake-sockets'
import type { FakeWebSocket } from '@/test/cowatch/realtime-harness'
import { makeAccessToken } from '@/test/cowatch/tokens'
import { renderApp } from '@/test/test-utils'

/**
 * 웹 채팅 화면 페이지 테스트 받침(SPEC-FDH-344-chat-web §4) — 방 R1의 참여자 「의현」(목 요청자)으로 채팅 화면
 * 주소를 열고, 전역 가짜 소켓(`fake-sockets.ts`)으로 실시간 연결을 붙인다. 요청은 MSW로 덮는다 — 방 스냅샷·
 * 동기화 상태·최근 메시지, 그리고 재발급이 JWT를 주게(기본 목 토큰은 JWT가 아니라 복사한 계정 신호가 로그인으로
 * 읽지 않는다).
 */

export const ROOM = MOCK_ROOM_R1_ID

/** 방 참여자 한 사람 — 스냅샷 `members[]`·메시지 보낸 사람 모양(계약 4-1·1-2). */
export interface Person {
  userId: string
  nickname: string
  nicknameCode: string
}

export const ME: Person = {
  userId: MOCK_REQUESTER.userId,
  nickname: MOCK_REQUESTER.nickname,
  nicknameCode: MOCK_REQUESTER.nicknameCode,
}
/** R1의 방장(목 `HOSTS.u1`). */
export const HOST: Person = {
  userId: '00000000-0000-7000-8000-000000000001',
  nickname: '민우',
  nicknameCode: '001233',
}
export const OTHER: Person = {
  userId: '00000000-0000-7000-8000-000000000002',
  nickname: '준호',
  nicknameCode: '000077',
}

export const NETFLIX_URL = 'https://www.netflix.com/watch/81004131'
/** TVING 방(T1)의 지금 회차 5101 주소(SPEC-FDH-409-web §4 케이스 45). */
export const TVING_URL = 'https://www.tving.com/player/E003275101'

/** 쿠팡플레이 방(C1)의 지금 회차 5101 주소(cowatch-extension#66 계약 §2). */
export const COUPANG_PLAY_URL =
  'https://www.coupangplay.com/play/00000000-0000-4000-8000-000000005101/episode'

/** 피드 `ott`의 방 OTT — 기본은 넷플릭스(SPEC-FDH-409-web §4 「고칠 지금 시험」). */
export type FeedProvider = 'NETFLIX' | 'TVING' | 'COUPANG_PLAY'

const FEED_OTT: Record<FeedProvider, SyncPosition['ott']> = {
  NETFLIX: {
    provider: 'NETFLIX',
    videoId: '81004131',
    url: NETFLIX_URL,
    urlStatus: 'OK',
  },
  TVING: {
    provider: 'TVING',
    videoId: 'E003275101',
    url: TVING_URL,
    urlStatus: 'OK',
  },
  COUPANG_PLAY: {
    provider: 'COUPANG_PLAY',
    videoId: '00000000-0000-4000-8000-000000005101',
    url: COUPANG_PLAY_URL,
    urlStatus: 'OK',
  },
}

/** 위치 상태(계약 4-1 `sync`) — 시즌 1 · 5화 12:14 재생 중. `ott`는 그 OTT의 링크다. */
export function position(
  overrides: Partial<SyncPosition> = {},
  provider: FeedProvider = 'NETFLIX',
): SyncPosition {
  return {
    episode: { cowatchEpisodeId: 4105, season: 1, episode: 5 },
    playing: true,
    positionMs: 734_000,
    referenceAt: '2026-10-25T12:30:00Z',
    syncVersion: 10,
    ott: FEED_OTT[provider],
    ...overrides,
  }
}

/** 전체 상태(계약 6-2 B 본문) — 기본은 방장이 보고 중인 재생 중. */
export function fullState(
  overrides: Partial<SyncStateFull> = {},
  provider: FeedProvider = 'NETFLIX',
): SyncStateFull {
  return {
    ...position({}, provider),
    status: 'PLAYING',
    completed: false,
    finalEpisode: false,
    changeVersion: null,
    reportSeq: 3,
    reportIntervalMs: 5_000,
    hostReporting: true,
    hostGraceMs: 60_000,
    cause: null,
    ...overrides,
  }
}

/** 전체 상태의 위치 상태 칸 — 스냅샷 `sync`를 같은 상태로 맞출 때. */
export function positionOf(state: SyncStateFull): SyncPosition {
  const { episode, playing, positionMs, referenceAt, syncVersion, ott } = state
  return { episode, playing, positionMs, referenceAt, syncVersion, ott }
}

/** 방 R1 스냅샷 — 참여자 셋(방장 민우·준호·나), 위치 상태는 `position()`. */
export function chatSnapshot(overrides: Record<string, unknown> = {}) {
  const room = getMockCowatchRooms().find(
    (candidate) => candidate.roomId === ROOM,
  )
  if (room === undefined) throw new Error('목에 방 R1이 없다')
  return {
    ...toMockSnapshot(room, { isMember: true }),
    host: HOST,
    hostVersion: 1,
    viewerCount: 3,
    members: [HOST, OTHER, ME],
    memberVersion: 1,
    sync: position(),
    ...overrides,
  }
}

const BASE_MS = Date.parse('2026-10-25T12:00:00Z')

/** n번째 메시지 ID — 앞 48비트는 BASE_MS + n초(계약 2-1). */
export const messageId = (n: number) =>
  `m_${(BASE_MS + n * 1000).toString(16).padStart(12, '0')}${n.toString(16).padStart(20, '0')}`

/** REST `messages[]` 항목(ARCH-FDH-237 §5.3). */
export function restMessage(n: number, sender: Person, text: string) {
  return {
    messageId: messageId(n),
    sender,
    text,
    requestId: null,
    moderation: 'clean',
  }
}

/** 실시간 원소(계약 1-2) — `c`는 보낸 쪽의 요청 ID. */
export function wireMessage(
  n: number,
  sender: Person,
  text: string,
  requestId?: string,
) {
  return {
    i: messageId(n),
    u: sender.userId,
    n: sender.nickname,
    k: sender.nicknameCode,
    b: text,
    ...(requestId === undefined ? {} : { c: requestId }),
  }
}

/** 방 알림 봉투(계약 4-4). */
export function envelope(
  type: string,
  eventId: string,
  payload: Record<string, unknown> = {},
) {
  return { eventId, type, roomId: ROOM, at: '2026-10-25T12:31:00Z', payload }
}

type Reply<T> = T | ((call: number) => T | Response)

function reply<T extends JsonBodyType>(
  value: Reply<T>,
  call: number,
): Response {
  const resolved =
    typeof value === 'function'
      ? (value as (call: number) => T | Response)(call)
      : value
  return resolved instanceof Response ? resolved : HttpResponse.json(resolved)
}

export interface OpenChatOptions {
  /** 방 스냅샷 덮기 — 함수면 n번째 호출(1부터)의 응답. */
  snapshot?: Reply<Record<string, unknown>>
  sync?: Reply<SyncStateFull>
  messages?: Reply<{ messages: unknown[] }>
  /** 재발급이 차례로 주는 토큰 — 마지막 것을 되풀이한다. 기본은 10분짜리 토큰 하나. */
  tokens?: string[]
  signedIn?: boolean
  language?: Language
  /** 영상 동기화 안내를 「확인」으로 닫는다(기본) — 채팅 화면에 이르지 않는 가드 시험과 안내 자체를 보는 시험은 끈다. */
  closeSyncNotice?: boolean
}

export interface ChatRequests {
  room: number
  sync: number
  messages: number
  refresh: number
}

/** 채팅 화면 주소를 연다. 요청 수를 함께 돌려준다. */
export async function openChat({
  snapshot = chatSnapshot(),
  sync = fullState(),
  messages = { messages: [] },
  tokens = [makeAccessToken({ sub: ME.userId })],
  signedIn = true,
  language,
  closeSyncNotice = true,
}: OpenChatOptions = {}) {
  setMockSignedIn(signedIn)
  const requests: ChatRequests = { room: 0, sync: 0, messages: 0, refresh: 0 }
  server.use(
    http.post('*/auth/refresh', () => {
      requests.refresh += 1
      const token = tokens[Math.min(requests.refresh, tokens.length) - 1]
      return HttpResponse.json({ accessToken: token })
    }),
    http.get('*/v1/rooms/:roomId', () => {
      requests.room += 1
      return reply(snapshot, requests.room)
    }),
    http.get('*/v1/rooms/:roomId/sync', () => {
      requests.sync += 1
      return reply(sync, requests.sync)
    }),
    http.get('*/v1/rooms/:roomId/messages', () => {
      requests.messages += 1
      return reply(messages, requests.messages)
    }),
  )
  const app = await renderApp({
    initialPath: `/cowatch/rooms/${ROOM}/chat`,
    language,
  })
  if (closeSyncNotice) {
    const notice = await screen.findByRole('dialog', {
      name: i18n.t('cowatch.chat.syncNotice.title'),
    })
    await userEvent.click(
      within(notice).getByRole('button', {
        name: i18n.t('cowatch.chat.syncNotice.ok'),
      }),
    )
  }
  return { ...app, requests }
}

/** 채팅 화면이 만든 소켓 — 아직 없으면 만들 때까지 기다린다. */
export function waitForSocket(): Promise<FakeWebSocket> {
  return waitFor(() => latestSocket())
}

/**
 * 연결을 붙인다 — 소켓을 열고 CONNECTED를 보낸 뒤 방 목적지 셋(room·sync·chat)의 SUBSCRIBE에 답한다. 소켓을
 * 주지 않으면 가장 최근 소켓이다. CONNECTED의 사용자는 기본이 나(목 요청자)이고, 비회원이면 비회원 번호를 준다.
 */
export async function connectChat(
  given?: FakeWebSocket,
  heartBeat = '0,0',
  userName = ME.userId,
): Promise<FakeWebSocket> {
  const socket = given ?? (await waitForSocket())
  act(() => {
    socket.open()
    socket.connected(userName, heartBeat)
  })
  await waitFor(() =>
    expect(
      socket
        .commands('SUBSCRIBE')
        .filter((frame) =>
          frame.headers.destination?.startsWith(`/topic/rooms/${ROOM}/`),
        ),
    ).toHaveLength(3),
  )
  act(() => {
    socket.ackRoom(ROOM)
  })
  return socket
}

/** 실시간 메시지를 보낸다 — 방 목적지(`room`·`sync`·`chat`)나 개인 큐. */
export function push(
  socket: FakeWebSocket,
  destination: 'room' | 'sync' | 'chat' | '/user/queue/room',
  body: unknown,
): void {
  act(() => {
    socket.message(
      destination.startsWith('/')
        ? destination
        : `/topic/rooms/${ROOM}/${destination}`,
      body,
    )
  })
}

/** `sync.state` 방송(ARCH-FDH-233 §5.2). */
export function pushSyncState(socket: FakeWebSocket, state: SyncStateFull) {
  push(socket, 'sync', { type: 'sync.state', payload: state })
}

/**
 * 방 재생 위치의 시계를 멈춘다 — 카드가 읽는 `performance.now()`를 지금 값에 묶고, `advance`만큼만 흐르게 한다.
 * 1초 타이머는 진짜라서 다음 그리기까지 1초 안쪽을 기다린다.
 */
export function freezeClock() {
  const base = performance.now()
  let offset = 0
  vi.spyOn(performance, 'now').mockImplementation(() => base + offset)
  return {
    advance(ms: number) {
      offset += ms
    },
  }
}

/** 화면이 다시 보인 것처럼 `visibilitychange`를 낸다(jsdom은 늘 보이는 상태다). */
export function showPage(): void {
  act(() => {
    document.dispatchEvent(new Event('visibilitychange'))
  })
}

export function goOnline(): void {
  act(() => {
    window.dispatchEvent(new Event('online'))
  })
}
