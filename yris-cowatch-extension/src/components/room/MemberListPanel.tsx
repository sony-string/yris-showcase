import { useEffect, useId, useLayoutEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { SECONDARY_BUTTON_SMALL } from '@/components/room/buttons'
import { KickConfirmDialog } from '@/components/room/KickConfirmDialog'
import { useAccount } from '@/hooks/use-account'
import { memberLabel, sortMembers } from '@/lib/room/apply'
import {
  closeMemberList,
  isListTrigger,
  openKickDialog,
} from '@/lib/room/panel-ui'
import { hasIdentity } from '@/schemas/account'
import { isKickDialogOpen, useRoomStateStore } from '@/stores/room-state-store'

/** Esc·바깥 누름으로 판을 닫는다. 확인 창이 열려 있으면 그 창이 Esc를 받는다. */
function useDismiss(panelRef: React.RefObject<HTMLElement | null>) {
  useEffect(() => {
    const isDialogOpen = () =>
      isKickDialogOpen(useRoomStateStore.getState().kickDialog)
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || event.defaultPrevented) return
      if (!isDialogOpen()) closeMemberList()
    }
    const handleClick = (event: MouseEvent) => {
      const target = event.target
      if (!(target instanceof Node) || isDialogOpen()) return
      // 누른 순간의 경로로 가린다 — 확인 창의 「취소」·딤은 누르는 사이 창이 닫혀 문서에서 빠진다.
      const panel = panelRef.current
      if (panel && event.composedPath().includes(panel)) return
      if (isListTrigger(target)) return
      closeMemberList()
    }
    document.addEventListener('keydown', handleKeyDown)
    document.addEventListener('click', handleClick)
    return () => {
      document.removeEventListener('keydown', handleKeyDown)
      document.removeEventListener('click', handleClick)
    }
  }, [panelRef])
}

/**
 * P27 참여자 목록 판(SPEC-FDH-234-ext-room §2 「참여자 목록」·「목록 판」 · §3.4·§3.5 · Figma FDH-234 P27).
 * 머리줄 아래 전체를 덮는다 — 싱크 바·채팅 목록·입력창 자리까지. 열린 채 목록이 바뀌어도 닫지 않고 다시
 * 그린다. 내보내기가 실패하면 제목 아래에 알림 상자를 둔다(P28e — 확인 창은 닫힌다).
 */
export function MemberListPanel({ roomId }: { roomId: string }) {
  const { t } = useTranslation()
  const account = useAccount()
  const record = useRoomStateStore((store) => store.rooms[roomId])
  const kickDialog = useRoomStateStore((store) => store.kickDialog)
  const slotRef = useRef<HTMLDivElement>(null)
  const panelRef = useRef<HTMLElement>(null)
  const kickOpener = useRef<HTMLElement | null>(null)
  const titleId = useId()
  useDismiss(panelRef)

  // `banner` 자리는 높이가 없다 — 그 윗변(머리줄 아랫변)을 재서 판을 패널 끝까지 편다.
  useLayoutEffect(() => {
    const slot = slotRef.current
    if (slot && panelRef.current)
      panelRef.current.style.top = `${slot.getBoundingClientRect().top}px`
  }, [])

  // 확인 창이 닫히면 창을 연 「내보내기」 버튼에, 그 줄이 빠졌으면 판에 포커스를 돌려준다.
  const isDialogOpen = isKickDialogOpen(kickDialog)
  useEffect(() => {
    if (isDialogOpen) return
    const opener = kickOpener.current
    kickOpener.current = null
    if (opener) (opener.isConnected ? opener : panelRef.current)?.focus()
  }, [isDialogOpen])

  const myUid = hasIdentity(account.state) ? account.uid : null
  const state = record?.state
  const rows = sortMembers(
    record?.members ?? [],
    state?.hostUserId ?? null,
    myUid,
  )
  const canKick = state?.amHost === true && !state.kicked && !state.ended

  return (
    <div ref={slotRef}>
      <section
        ref={panelRef}
        tabIndex={-1}
        aria-labelledby={titleId}
        className="bg-surface fixed inset-x-0 bottom-0 z-20 overflow-y-auto px-5 py-3 outline-none"
      >
        <div className="flex items-center gap-2 pb-2">
          <h2
            id={titleId}
            className="text-primary min-w-0 flex-1 text-[15px] leading-[18px] font-bold"
          >
            {t('panel.members.title', { count: rows.length })}
          </h2>
          <button
            type="button"
            onClick={closeMemberList}
            className="text-secondary hover:text-primary -m-2 shrink-0 p-2 text-[13px] leading-[16px] font-medium"
          >
            {t('panel.members.close')}
          </button>
        </div>
        {kickDialog?.status === 'failed' && (
          <p
            role="alert"
            className="bg-brand-coral-soft text-error mb-2 rounded-[8px] px-3 py-2.5 text-[13px] leading-[16px] font-medium"
          >
            {t('panel.kick.failed')}
          </p>
        )}
        {rows.length === 0 ? (
          <p className="text-secondary text-[13px] leading-[16px] font-medium">
            {t('panel.members.loading')}
          </p>
        ) : (
          <ul>
            {rows.map((member) => {
              const isHostRow = member.userId === state?.hostUserId
              const isMe = member.userId === myUid
              const hasKick = canKick && !isMe
              return (
                <li
                  key={member.userId}
                  className={`border-border flex items-center gap-2 border-b ${hasKick ? 'py-1.5' : 'py-3'}`}
                >
                  <span className="text-primary min-w-0 truncate text-[14px] leading-[17px] font-medium">
                    {member.nickname ?? t('panel.members.unknown')}
                  </span>
                  {member.nickname !== null && member.nicknameCode !== null && (
                    <span className="text-secondary shrink-0 text-[13px] leading-[16px] font-normal">
                      #{member.nicknameCode}
                    </span>
                  )}
                  {isHostRow && (
                    <span className="bg-brand-coral-soft text-brand-coral shrink-0 rounded-full px-2 py-0.5 text-[12px] leading-[14px] font-bold">
                      {t('panel.members.host')}
                    </span>
                  )}
                  {isMe && (
                    <span className="bg-body text-secondary ml-auto shrink-0 rounded-full px-2 py-0.5 text-[12px] leading-[14px] font-bold">
                      {t('panel.members.me')}
                    </span>
                  )}
                  {/* 줄 「내보내기」는 작게(사용자 지시 — 이슈 #32), Figma P27b는 44px. */}
                  {hasKick && (
                    <button
                      type="button"
                      aria-label={t('panel.members.kickLabel', {
                        name: memberLabel(member, t('panel.members.unknown')),
                      })}
                      onClick={(event) => {
                        kickOpener.current = event.currentTarget
                        openKickDialog(roomId, member)
                      }}
                      className={`${SECONDARY_BUTTON_SMALL} ml-auto`}
                    >
                      {t('panel.members.kick')}
                    </button>
                  )}
                </li>
              )
            })}
          </ul>
        )}
        <KickConfirmDialog />
      </section>
    </div>
  )
}
