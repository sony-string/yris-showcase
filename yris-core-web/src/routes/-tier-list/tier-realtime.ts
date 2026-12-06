import {
  Client,
  ReconnectionTimeMode,
  TickerStrategy,
  Versions,
  type IMessage,
} from '@stomp/stompjs'
import { COWATCH_API_BASE_URL } from '@/lib/cowatch-launch'
import { noTrackHeaders } from '@/lib/no-track'
import { VISITOR_ID_HEADER } from '@/lib/visitor-id'
import {
  tierBoardEventSchema,
  tierMoveRejectionSchema,
  type Lane,
  type TierBoardEvent,
  type TierMoveRejection,
} from '@/schemas/tier-list'
import type { LiveStatus } from './tier-live'

/**
 * 티어표 실시간 연결 하나(ARCH-FDH-392 §5 「실시간 (cowatch-api STOMP)」 · SD-1) — 같이보기 방 연결과 따로다.
 *
 * 토큰 없이 방문자 번호와 표시 이름만 싣고, 연결(재연결 포함)마다 티어표 목적지와 거절 큐를 구독한다. 재연결은
 * STOMP 클라이언트가 1초부터 두 배씩 30초까지 늘려 가며 한다. 받은 본문은 Zod로 읽고 모양이 다르면 버린다.
 */

export type TierSend =
  | { kind: 'move'; body: { itemId: number; tier: Lane; key?: string } }
  | { kind: 'drag'; body: { itemId: number | null } }
  | { kind: 'chat'; body: { text: string; nonce: string } }

export interface TierRealtimeOptions {
  boardId: string
  visitorId: string | null
  /** 이벤트 `by`에만 쓰는 이름 — 없으면 헤더를 싣지 않는다. */
  displayName: string | null
}

export interface MockTierSubscriber {
  onEvent(event: TierBoardEvent): void
  onRejected(rejection: TierMoveRejection): void
}

export interface TierRealtimeHandlers extends MockTierSubscriber {
  onStatus(status: LiveStatus): void
}

export interface TierRealtime {
  /** 연결돼 있지 않으면 보내지 않고 `false`다. */
  send(message: TierSend): boolean
  close(): void
}

/** 목 모드의 실시간 대역이 붙는 목 저장소(`mocks/tier-list.ts`). */
export interface MockTierServer {
  subscribe(boardId: string, subscriber: MockTierSubscriber): () => void
  receive(boardId: string, message: TierSend, by: string | null): void
}

const ERRORS_QUEUE = '/user/queue/errors'
/** 티어표 구독 RECEIPT를 이만큼 못 받으면 그래도 연결됨으로 본다(같이보기 방 연결과 같은 값). */
export const READY_TIMEOUT_MS = 5000

/** `https:`→`wss:`, `http:`→`ws:`, 경로 `/v1/tier-ws`. */
export function toTierSocketUrl(cowatchBaseUrl: string): string {
  const url = new URL(cowatchBaseUrl)
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
  url.pathname = '/v1/tier-ws'
  url.search = ''
  url.hash = ''
  return url.toString()
}

function parseJson(text: string): unknown {
  try {
    return JSON.parse(text) as unknown
  } catch {
    return undefined
  }
}

export function connectTierRealtime(
  options: TierRealtimeOptions,
  handlers: TierRealtimeHandlers,
): TierRealtime {
  // 목 모드(개발 서버·테스트 + 목 켬)는 서버 대신 목 저장소에 붙는다 — 배포 빌드에서는 이 갈래가 빠진다.
  if (import.meta.env.DEV && __YRIS_MOCKS_ENABLED__) {
    return connectMockTierRealtime(options, handlers)
  }
  return connectStompTierRealtime(options, handlers)
}

export function connectStompTierRealtime(
  { boardId, visitorId, displayName }: TierRealtimeOptions,
  handlers: TierRealtimeHandlers,
): TierRealtime {
  let closed = false
  // 연결(재연결 포함)마다 하나 오른다 — 끊긴 연결의 늦은 RECEIPT·대기 타이머가 새 연결을 연결됨으로 알리지 않게 한다.
  let connection = 0
  let readyConnection = 0
  let readyTimer: ReturnType<typeof setTimeout> | undefined
  const report = (status: LiveStatus) => {
    if (!closed) handlers.onStatus(status)
  }
  const client = new Client({
    // 주소가 비어 있으면(목 dev) 같은 오리진이다.
    brokerURL: toTierSocketUrl(COWATCH_API_BASE_URL || window.location.origin),
    connectHeaders: {
      ...(visitorId ? { [VISITOR_ID_HEADER]: visitorId } : {}),
      ...(displayName ? { 'x-display-name': displayName } : {}),
      ...noTrackHeaders(),
    },
    stompVersions: new Versions([Versions.V1_2]),
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    // 탭이 뒤에 숨으면 페이지 타이머가 늦어져 서버가 연결을 끊을 수 있다 — 같이보기 채팅과 같은 이유다.
    heartbeatStrategy: TickerStrategy.Worker,
    reconnectDelay: 1000,
    reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
    maxReconnectDelay: 30000,
    connectionTimeout: 10000,
    discardWebsocketOnCommFailure: true,
    onConnect: () => {
      connection += 1
      const current = connection
      const receipt = `tier-${boardId}-${current}`
      // 연결됨(→ 스냅샷 다시 받기)은 티어표 구독의 RECEIPT를 받은 뒤다 — 서버는 구독을 중계 브로커에 묶은 다음에
      // RECEIPT를 보내므로, 그 전에 스냅샷을 받으면 사이에 다른 서버로 들어온 이동을 놓친다.
      const ready = () => {
        if (current !== connection || readyConnection === current) return
        readyConnection = current
        clearTimeout(readyTimer)
        report('connected')
      }
      client.subscribe(ERRORS_QUEUE, (message: IMessage) => {
        const parsed = tierMoveRejectionSchema.safeParse(
          parseJson(message.body),
        )
        if (parsed.success && !closed) handlers.onRejected(parsed.data)
      })
      client.watchForReceipt(receipt, ready)
      client.subscribe(
        `/topic/tier-boards/${boardId}`,
        (message: IMessage) => {
          const parsed = tierBoardEventSchema.safeParse(parseJson(message.body))
          if (parsed.success && !closed) handlers.onEvent(parsed.data)
        },
        { receipt },
      )
      readyTimer = setTimeout(ready, READY_TIMEOUT_MS)
    },
    onWebSocketClose: () => {
      connection += 1
      clearTimeout(readyTimer)
      report('disconnected')
    },
  })
  report('connecting')
  client.activate()
  return {
    send({ kind, body }) {
      if (closed || !client.connected) return false
      try {
        client.publish({
          destination: `/app/tier-boards/${boardId}/${kind}`,
          body: JSON.stringify(body),
        })
        return true
      } catch {
        return false
      }
    },
    close() {
      closed = true
      clearTimeout(readyTimer)
      void client.deactivate()
    },
  }
}

/** 목 대역 — 목 저장소가 보낸 이동을 반영하고 이벤트를 되돌려 준다(SPEC-FDH-392-board-web §3). */
function connectMockTierRealtime(
  { boardId, displayName }: TierRealtimeOptions,
  handlers: TierRealtimeHandlers,
): TierRealtime {
  let closed = false
  let server: MockTierServer | null = null
  let unsubscribe = () => {}
  handlers.onStatus('connecting')
  void import('@/mocks/tier-list').then(({ mockTierServer }) => {
    if (closed) return
    server = mockTierServer
    unsubscribe = mockTierServer.subscribe(boardId, {
      onEvent: (event) => {
        if (!closed) handlers.onEvent(event)
      },
      onRejected: (rejection) => {
        if (!closed) handlers.onRejected(rejection)
      },
    })
    handlers.onStatus('connected')
  })
  return {
    send(message) {
      if (closed || server === null) return false
      server.receive(boardId, message, displayName)
      return true
    },
    close() {
      closed = true
      unsubscribe()
    },
  }
}
