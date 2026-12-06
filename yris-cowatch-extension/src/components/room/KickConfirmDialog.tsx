import { KickConfirmModal } from '@/components/chat/KickConfirmModal'
import { confirmKick } from '@/lib/room/kick'
import { cancelKickDialog } from '@/lib/room/panel-ui'
import { isKickDialogOpen, useRoomStateStore } from '@/stores/room-state-store'

/**
 * P28 내보내기 확인 창(SPEC-FDH-234-ext-room §2 「내보내기」 · Figma FDH-234 P28). 채팅 닉네임 메뉴가 쓰는
 * `KickConfirmModal`을 그대로 띄운다 — 모양과 문구가 한 벌이다. 첫 포커스는 「취소」, 요청 중에는 두 버튼을
 * 잠그고 Esc·딤 누름으로 닫히지 않는다. 실패하면 창을 닫고 목록 판이 알림 상자를 보인다(P28e).
 */
export function KickConfirmDialog() {
  const dialog = useRoomStateStore((store) => store.kickDialog)
  if (!isKickDialogOpen(dialog)) return null

  return (
    <KickConfirmModal
      target={dialog}
      phase={dialog.status === 'pending' ? 'kicking' : 'confirm'}
      onConfirm={() => void confirmKick()}
      onClose={cancelKickDialog}
    />
  )
}
