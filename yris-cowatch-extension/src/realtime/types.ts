import type { RoomSnapshot } from '@/schemas/room-snapshot'

/**
 * 실시간 연결 모듈 계약(SPEC-FDH-234-ext-connection §3.2). SPEC 코드 블록을 그대로 옮긴다 —
 * 바꿔야 하면 SPEC을 먼저 고친다(ext-room·FDH-233·채팅이 같은 이름을 쓴다).
 */

export type Domain = 'room' | 'sync' | 'chat'
export type StatusView = {
  status: 'idle' | 'connecting' | 'connected' | 'reconnecting' | 'stopped'
  stopReason: 'server-protection' | 'client-error' | null
  since: number // 이 status가 된 단조 시각(ms)
  userId: string | null // CONNECTED user-name
}
export type RoomConnection =
  'subscribing' | 'ready' | 'reconnecting' | 'stopped' | 'failed' | 'closed'
export type RoomEntry = { roomId: string; visible: boolean }
export type RoomSnapshotEvent = {
  reason: 'watch' | 'resubscribed' | 'rejoined' | 'requested'
  snapshot: RoomSnapshot | null // 계약 4-1 그대로(Zod looseObject)
  sync: unknown | null // snapshot?.sync ?? null
  receivedAtMs: number // 스냅샷을 받은 단조 시각
}
export type RoomGoneEvent = {
  reason: 'kicked' | 'ended'
  source: 'event' | 'subscribe' | 'rejoin' | 'refetch'
}
export type Off = () => void

export interface RealtimeConnection {
  reconnect(): void
  getStatus(): StatusView
  subscribeStatus(cb: (s: StatusView) => void): Off
  getRoomConnection(roomId: string): RoomConnection | null
  subscribeRoomConnection(
    roomId: string,
    cb: (c: RoomConnection | null) => void,
  ): Off
  getRooms(): RoomEntry[]
  subscribeRooms(cb: (rooms: RoomEntry[]) => void): Off
  onMessage(roomId: string, domain: Domain, cb: (body: unknown) => void): Off
  onError(
    roomId: string,
    domain: 'sync' | 'chat',
    cb: (problem: Record<string, unknown>) => void,
  ): Off
  onRoomSnapshot(roomId: string, cb: (e: RoomSnapshotEvent) => void): Off
  onRoomGone(roomId: string, cb: (e: RoomGoneEvent) => void): Off
  requestSnapshot(roomId: string): void
  send(
    roomId: string,
    domain: 'sync' | 'chat',
    body: object,
    requestId: string,
  ): 'sent' | 'not-connected' | 'room-not-ready'
  dispose(): void
}
