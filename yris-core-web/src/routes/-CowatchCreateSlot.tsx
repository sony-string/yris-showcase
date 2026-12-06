import { CreateRoomModal } from '@/components/cowatch/CreateRoomModal'
import { useCloseCowatchModal } from '@/hooks/use-close-cowatch-modal'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 만들기 모달 자리(`/cowatch?create=1`) — 세션이 미확정이면 아무것도 하지 않고, 확정되면 회원이든 아니든 모달을
 * 연다. 회원이 아니면 모달 안 「방 만들기」를 누를 때 로그인 창이 뜬다.
 */
export function CowatchCreateSlot() {
  const isResolved = useAuthStore((state) => state.isSessionResolved)
  const onClose = useCloseCowatchModal()

  if (!isResolved) return null
  return <CreateRoomModal onClose={onClose} />
}
