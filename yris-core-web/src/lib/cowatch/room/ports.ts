import type { RealtimeConnection } from '@/lib/cowatch/realtime/types'

/**
 * ext-room이 실시간 연결에서 받는 것(SPEC-FDH-234-ext-room §3.2). 이름과 모양의 정본은
 * SPEC-FDH-234-ext-connection §3.2다. 시험과 ext-connection 전 개발은 `FakeRealtime`이 흉내 낸다.
 */
export type RoomRealtime = Pick<
  RealtimeConnection,
  | 'onMessage'
  | 'onRoomSnapshot'
  | 'onRoomGone'
  | 'requestSnapshot'
  | 'getRoomConnection'
  | 'subscribeRoomConnection'
>
