import { useAccount } from '@/hooks/use-account'
import { useRoomState } from '@/lib/room/room-state'

/**
 * 비회원에게 곧 끝남 안내를 보일 때인가 — 확장으로 보는 회원이 모두 나가 방이 끝나기를 기다리는 동안(방 상태에
 * 마감 시각이 있음)이고 아직 닫히지 않았다. 회원에게는 늘 거짓이다.
 */
export function useGuestClosing(roomId: string): boolean {
  const isGuest = useAccount().state === 'guest'
  const state = useRoomState(roomId)
  return (
    isGuest &&
    state !== null &&
    state.closingAt !== null &&
    !state.ended &&
    !state.kicked
  )
}
