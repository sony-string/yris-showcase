import { browser } from 'wxt/browser'
import { env } from '@/lib/env'
import { i18n } from '@/lib/i18n'
import type { Member } from '@/schemas/room-events'
import { useRoomStateStore } from '@/stores/room-state-store'

/**
 * 목록 판(P27)·확인 창(P28)의 화면 상태와 「같이보기 목록으로」(SPEC-FDH-234-ext-room §2 「목록 판」·
 * 「내보내기」 · §3.5). 화면 부품은 이 함수들로만 저장소를 바꾼다.
 */

/** 목록 판을 연 순간 포커스가 있던 요소 — 인원 수 버튼. 닫을 때 포커스를 돌려준다. */
let trigger: HTMLElement | null = null

/** 화면이 다시 그려진 뒤 포커스를 돌려줄 예약(`closeMemberList`). */
let pendingRefocus: ReturnType<typeof setTimeout> | null = null

function cancelRefocus(): void {
  if (pendingRefocus !== null) clearTimeout(pendingRefocus)
  pendingRefocus = null
}

/** 지금 DOM의 인원 수 버튼 — 골격 `RoomFrame`·채팅 `ChatHeader` 둘 다 이 이름을 단다. */
function findCountButton(): HTMLElement | null {
  const label = i18n.t('panel.room.members')
  for (const button of document.querySelectorAll('button')) {
    if (button.getAttribute('aria-label') === label) return button
  }
  return null
}

const store = () => useRoomStateStore.getState()

/** `RoomFrame`의 `onViewerCountClick` — 판을 열고, 열려 있으면 닫는다. */
export function toggleMemberList(): void {
  if (store().listOpen) {
    closeMemberList()
    return
  }
  cancelRefocus()
  const active = document.activeElement
  trigger =
    active instanceof HTMLElement && active !== document.body ? active : null
  store().setListOpen(true)
}

/** 판을 연 인원 수 버튼(이나 그 안)인가 — 바깥 누름에서 뺀다. 버튼은 스스로 판을 여닫는다. */
export function isListTrigger(node: Node): boolean {
  return trigger?.contains(node) ?? false
}

/**
 * 판과 확인 창을 닫고 포커스를 인원 수 버튼에 돌려준다(버튼이 남아 있을 때). 보이는 방이 바뀌면
 * `PanelBody`의 `ChatRoom`(`key=roomId`)이 머리줄을 새로 그려 연 버튼이 사라진다 — 그래서 화면이
 * 다시 그려진 뒤 포커스가 빠져 있으면 그때 DOM의 인원 수 버튼에 준다(SD-20 · 케이스 32).
 */
export function closeMemberList(): void {
  const { listOpen, kickDialog } = store()
  if (!listOpen && kickDialog === null) return
  store().setListOpen(false)
  store().setKickDialog(null)
  const target = trigger
  trigger = null
  if (target === null) return
  if (target.isConnected) target.focus()
  cancelRefocus()
  pendingRefocus = setTimeout(() => {
    pendingRefocus = null
    const active = document.activeElement
    if (active !== null && active !== document.body) return
    findCountButton()?.focus()
  }, 0)
}

/** 「내보내기」 — 그 사람의 확인 창을 연다. */
export function openKickDialog(roomId: string, member: Member): void {
  store().setKickDialog({
    roomId,
    userId: member.userId,
    nickname: member.nickname,
    nicknameCode: member.nicknameCode,
    status: 'idle',
  })
}

/** 「취소」·Esc·바깥 누름 — 요청 중이면 닫지 않는다. */
export function cancelKickDialog(): void {
  const dialog = store().kickDialog
  if (dialog === null || dialog.status === 'pending') return
  store().setKickDialog(null)
}

/** 「같이보기 목록으로」 — W01을 새 탭으로 연다(LD-5와 같음). 패널은 그대로 둔다. */
export function openLobby(): void {
  void Promise.resolve(
    browser.tabs.create({ url: `${env.webBaseUrl}/cowatch` }),
  ).catch(() => {})
}

/** 시험용 — 기억한 인원 수 버튼과 포커스 예약을 지운다. */
export function resetPanelUi(): void {
  trigger = null
  cancelRefocus()
}
