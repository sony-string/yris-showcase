import type { RoomRealtime } from '@/lib/cowatch/room/ports'
import type {
  Domain,
  Off,
  RoomConnection,
  RoomGoneEvent,
  RoomSnapshotEvent,
} from '@/lib/cowatch/realtime/types'
import type { RoomSnapshot } from '@/schemas/room-snapshot'

type Listeners<T> = Map<string, Set<T>>

function add<T>(map: Listeners<T>, roomId: string, cb: T): Off {
  const set = map.get(roomId) ?? new Set<T>()
  set.add(cb)
  map.set(roomId, set)
  return () => {
    map.get(roomId)?.delete(cb)
  }
}

function each<T>(map: Listeners<T>, roomId: string, call: (cb: T) => void) {
  for (const cb of [...(map.get(roomId) ?? [])]) call(cb)
}

/**
 * 가짜 실시간 신호(SPEC-FDH-234-ext-room §3.2) — `RoomRealtime`을 흉내 낸다.
 *
 * 서버도 소켓도 없이 방 알림·스냅샷·닫힘·방 연결 값을 곧바로(동기로) 내고, `requestSnapshot`
 * 호출을 기록한다. 시험과 ext-connection(FDH-278) 전 패널 개발이 쓴다.
 */
export class FakeRealtime implements RoomRealtime {
  /** `requestSnapshot`을 부른 방 ID를 부른 순서대로. */
  readonly requestSnapshotCalls: string[] = []

  private readonly messageListeners: Listeners<(body: unknown) => void> =
    new Map()
  private readonly snapshotListeners: Listeners<
    (e: RoomSnapshotEvent) => void
  > = new Map()
  private readonly goneListeners: Listeners<(e: RoomGoneEvent) => void> =
    new Map()
  private readonly connectionListeners: Listeners<
    (c: RoomConnection | null) => void
  > = new Map()
  private readonly connections = new Map<string, RoomConnection | null>()

  onMessage(roomId: string, domain: Domain, cb: (body: unknown) => void): Off {
    // 이 가짜는 방 알림(`room`)만 낸다. `sync`·`chat`은 FDH-233·237 몫이다.
    if (domain !== 'room') return () => {}
    return add(this.messageListeners, roomId, cb)
  }

  onRoomSnapshot(roomId: string, cb: (e: RoomSnapshotEvent) => void): Off {
    return add(this.snapshotListeners, roomId, cb)
  }

  onRoomGone(roomId: string, cb: (e: RoomGoneEvent) => void): Off {
    return add(this.goneListeners, roomId, cb)
  }

  requestSnapshot(roomId: string): void {
    this.requestSnapshotCalls.push(roomId)
  }

  getRoomConnection(roomId: string): RoomConnection | null {
    return this.connections.get(roomId) ?? null
  }

  subscribeRoomConnection(
    roomId: string,
    cb: (c: RoomConnection | null) => void,
  ): Off {
    return add(this.connectionListeners, roomId, cb)
  }

  /** 방 토픽·개인 큐에서 온 봉투 하나를 `onMessage(roomId, 'room')`에 넘긴다. */
  emit(roomId: string, body: unknown): void {
    each(this.messageListeners, roomId, (cb) => cb(body))
  }

  emitSnapshot(
    roomId: string,
    snapshot: RoomSnapshot | null,
    reason: RoomSnapshotEvent['reason'] = 'watch',
  ): void {
    const sync = (snapshot as { sync?: unknown } | null)?.sync ?? null
    const event: RoomSnapshotEvent = {
      reason,
      snapshot,
      sync,
      receivedAtMs: performance.now(),
    }
    each(this.snapshotListeners, roomId, (cb) => cb(event))
  }

  emitGone(roomId: string, event: RoomGoneEvent): void {
    each(this.goneListeners, roomId, (cb) => cb(event))
  }

  setRoomConnection(roomId: string, connection: RoomConnection | null): void {
    this.connections.set(roomId, connection)
    each(this.connectionListeners, roomId, (cb) => cb(connection))
  }

  /** 그 방에 걸린 구독 수(알림·스냅샷·닫힘·연결 값 넷의 합). */
  subscriptionCount(roomId: string): number {
    return [
      this.messageListeners,
      this.snapshotListeners,
      this.goneListeners,
      this.connectionListeners,
    ].reduce((sum, map) => sum + (map.get(roomId)?.size ?? 0), 0)
  }
}
