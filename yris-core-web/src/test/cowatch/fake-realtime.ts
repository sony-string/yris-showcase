import type {
  Domain,
  RealtimeConnection,
  RoomConnection,
  StatusView,
} from '@/lib/cowatch/realtime/types'

/**
 * 화면 시험용 가짜 연결 — 소켓 없이 방 연결 값을 바꾸고, 방 메시지·오류를 넣고, `send`를 기록한다.
 * 연결 자체의 동작은 `realtime-harness`가 시험한다.
 */
export function createFakeRealtime() {
  const handlers = new Map<string, Set<(body: unknown) => void>>()
  const roomListeners = new Map<
    string,
    Set<(c: RoomConnection | null) => void>
  >()
  const roomValues = new Map<string, RoomConnection>()
  const sent: {
    roomId: string
    domain: string
    body: object
    requestId: string
  }[] = []

  const add = <T>(map: Map<string, Set<T>>, key: string, cb: T) => {
    const set = map.get(key) ?? new Set<T>()
    set.add(cb)
    map.set(key, set)
    return () => void set.delete(cb)
  }
  const fire = (key: string, body: unknown) =>
    handlers.get(key)?.forEach((cb) => cb(body))

  const status: StatusView = {
    status: 'connected',
    stopReason: null,
    since: 0,
    userId: null,
  }

  const connection: RealtimeConnection = {
    reconnect: () => undefined,
    getStatus: () => status,
    subscribeStatus: () => () => undefined,
    getRoomConnection: (roomId) => roomValues.get(roomId) ?? null,
    subscribeRoomConnection: (roomId, cb) => add(roomListeners, roomId, cb),
    getRooms: () => [],
    subscribeRooms: () => () => undefined,
    onMessage: (roomId, domain, cb) => add(handlers, `${roomId}/${domain}`, cb),
    onError: (roomId, domain, cb) =>
      add(handlers, `${roomId}/${domain}!`, cb as (body: unknown) => void),
    onRoomSnapshot: () => () => undefined,
    onRoomGone: () => () => undefined,
    requestSnapshot: () => undefined,
    send: (roomId, domain, body, requestId) => {
      if (roomValues.get(roomId) !== 'ready') return 'room-not-ready'
      sent.push({ roomId, domain, body, requestId })
      return 'sent'
    },
    dispose: () => undefined,
  }

  return {
    connection,
    sent,
    setRoom(roomId: string, value: RoomConnection) {
      roomValues.set(roomId, value)
      roomListeners.get(roomId)?.forEach((cb) => cb(value))
    },
    message(roomId: string, domain: Domain, body: unknown) {
      fire(`${roomId}/${domain}`, body)
    },
    error(roomId: string, domain: 'sync' | 'chat', problem: object) {
      fire(`${roomId}/${domain}!`, problem)
    },
  }
}

export type FakeRealtime = ReturnType<typeof createFakeRealtime>
