import { KickedSlot } from '@/components/KickedSlot'
import { RoomFrame } from '@/components/RoomFrame'
import { useRoomFrameProps } from '@/lib/room/room-state'
import { useVisibleRoom } from '@/stores/open-rooms-store'

function RoomScreenStandIn({ roomId }: { roomId: string }) {
  const frameProps = useRoomFrameProps(roomId)
  return (
    <RoomFrame menuItems={[]} syncBar={<p>싱크 바 자리</p>} {...frameProps}>
      <p>채팅 자리</p>
    </RoomFrame>
  )
}

/**
 * 패널 본문 대역 — 보이는 방이 강퇴로 닫히면 골격 P29 자리(`KickedSlot`), 아니면 ext-handoff
 * `RoomScreen`처럼 `RoomFrame`에 `useRoomFrameProps`를 펼친다(ext-handoff SPEC §2 「화면 버튼」).
 */
export function PanelStandIn() {
  const visible = useVisibleRoom()
  if (!visible) return null
  if (visible.closed === 'kicked') return <KickedSlot />
  return <RoomScreenStandIn roomId={visible.roomId} />
}
