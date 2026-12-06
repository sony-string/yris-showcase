import { EndedBand } from '@/components/room/EndedBand'
import { useAccount } from '@/hooks/use-account'
import { MemberListPanel } from '@/components/room/MemberListPanel'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { useRoomStateStore } from '@/stores/room-state-store'

/**
 * `RoomFrame` `banner` 자리(SPEC-FDH-234-ext-room §3.5) — P30 종료 띠, 또는 머리줄 아래를 덮는 P27 목록
 * 판. 닫힌 방에는 목록 판을 그리지 않는다.
 */
export function RoomBanner({ roomId }: { roomId: string }) {
  const closed = useOpenRoomsStore(
    (store) =>
      store.rooms.find((room) => room.roomId === roomId)?.closed ?? null,
  )
  const state = useRoomStateStore((store) => store.rooms[roomId]?.state)
  const listOpen = useRoomStateStore((store) => store.listOpen)
  const isGuest = useAccount().state === 'guest'

  const isEnded = closed === 'ended' || state?.ended === true
  // 비회원이 회원이 모두 나가 끝난 방을 보면 그 사유로 알린다.
  const membersLeft = isGuest && state?.endReason === 'EMPTY_TIMEOUT'
  const isClosed = closed !== null || state?.kicked === true || isEnded

  return (
    <div>
      {isEnded && <EndedBand membersLeft={membersLeft} />}
      {listOpen && !isClosed && <MemberListPanel roomId={roomId} />}
    </div>
  )
}
