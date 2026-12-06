import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import {
  ChatDialog,
  DialogHeader,
  WarnLine,
} from '@/components/cowatch/chat/ChatDialog'
import { useChatRoomContext } from '@/components/cowatch/chat/ChatRoom'
import crownIcon from '@/components/cowatch/chat/crown.svg'
import {
  ProfileMenuContent,
  type MenuItem,
} from '@/components/cowatch/chat/ProfileMenu'
import refreshIcon from '@/components/cowatch/chat/refresh.svg'
import { useAccount } from '@/lib/cowatch/use-account'
import { apiFetch } from '@/lib/cowatch/api-fetch'
import { env } from '@/lib/cowatch/env'
import { loadViewers, type Viewers } from '@/lib/cowatch/chat/viewers'
import { memberLabel, sortMembers } from '@/lib/cowatch/room/apply'
import { hasIdentity } from '@/schemas/account'
import type { Member } from '@/schemas/room-events'

/** 접힌 목록에 보이는 줄 수 — 방장·나 포함. 넘으면 「더보기」로 전원을 펼친다. */
const COLLAPSED_ROWS = 5

/**
 * 시청자 목록 모달 — 채팅 ⋮ 메뉴의 「시청자 목록」이 연다. 뜨는 순간과 「새로고침」을 누른 순간에만 읽고,
 * 열어 둔 동안의 입장·퇴장은 따라가지 않는다. 줄 순서는 ext-room 참여자 목록과 같다(방장 · 나 · 이름순).
 * 남의 줄 「•••」는 채팅 닉네임 메뉴와 같은 메뉴를 띄운다. 뒤 화면은 어둡게 하지 않는다.
 */
export function ViewerListModal({
  roomId,
  onClose,
}: {
  roomId: string
  onClose(): void
}) {
  const { t } = useTranslation()
  const room = useChatRoomContext()
  const account = useAccount()
  const myUid = hasIdentity(account.state) ? account.uid : null
  const [viewers, setViewers] = useState<Viewers | 'loading' | 'failed'>(
    'loading',
  )
  const [reloads, setReloads] = useState(0)
  const [expanded, setExpanded] = useState(false)
  const [menu, setMenu] = useState<{ member: Member; anchor: DOMRect } | null>(
    null,
  )
  const opener = useRef<HTMLButtonElement | null>(null)

  useEffect(() => {
    let alive = true
    void loadViewers(apiFetch, roomId).then((loaded) => {
      if (alive) setViewers(loaded ?? 'failed')
    })
    return () => {
      alive = false
    }
  }, [roomId, reloads])

  const loading = viewers === 'loading'
  const sorted =
    typeof viewers === 'string'
      ? []
      : sortMembers(viewers.members, viewers.hostUserId, myUid)
  const hostUserId = typeof viewers === 'string' ? null : viewers.hostUserId

  const menuItems = (member: Member) => {
    const target = {
      userId: member.userId,
      nickname: member.nickname,
      nicknameCode: member.nicknameCode,
    }
    const items: MenuItem[] = room.canBlockUser(member.userId)
      ? [
          {
            id: 'block',
            label: t('panel.chat.block.menu'),
            tone: 'danger',
            onSelect: (from) => room.openBlockUser(target, from),
          },
        ]
      : room.canBlockUserLocked(member.userId)
        ? [
            {
              id: 'block',
              label: t('panel.chat.block.menu'),
              tone: 'danger',
              onSelect: () => {},
              locked: {
                hint: t('panel.chat.block.locked'),
                loginLabel: t('panel.guest.login'),
                onLogin: room.loginToBlock,
              },
            },
          ]
        : []
    const hostItems: MenuItem[] = room.canKickUser(member.userId)
      ? [
          {
            id: 'kick',
            label: t('panel.chat.kick.menu'),
            tone: 'danger',
            onSelect: (from) => room.openKickUser(target, from),
          },
        ]
      : []
    return { items, hostItems }
  }
  /** 메뉴에 머리 말고 띄울 것이 있는가 — 없으면 줄에 「•••」를 두지 않는다. */
  const hasMenu = (member: Member) => {
    const { items, hostItems } = menuItems(member)
    return env.profileMenuEnabled || items.length + hostItems.length > 0
  }

  return (
    <ChatDialog
      label={t('panel.chat.viewers.title')}
      top="6vh"
      dim={false}
      closeOnBackdrop
      // 줄 메뉴가 열려 있으면 Esc는 메뉴부터 닫는다.
      onClose={() => (menu ? setMenu(null) : onClose())}
    >
      <DialogHeader
        title={t('panel.chat.viewers.title')}
        closeLabel={t('panel.chat.viewers.close')}
        onClose={onClose}
        actions={
          <button
            type="button"
            aria-label={t('panel.chat.viewers.refresh')}
            disabled={loading}
            onClick={() => {
              setMenu(null)
              setViewers('loading')
              setReloads((count) => count + 1)
            }}
            className="text-secondary hover:bg-hover flex size-[26px] items-center justify-center rounded-[7px] disabled:cursor-default"
          >
            <span
              aria-hidden="true"
              className={`size-3.5 bg-current [mask-size:100%_100%] ${loading ? 'motion-safe:animate-spin' : ''}`}
              style={{ maskImage: `url("${refreshIcon}")` }}
            />
          </button>
        }
      />
      {loading ? (
        <p
          role="status"
          className="text-secondary text-[13.5px] leading-[1.5] font-medium"
        >
          {t('panel.chat.loading')}
        </p>
      ) : viewers === 'failed' ? (
        <WarnLine>{t('panel.chat.viewers.failed')}</WarnLine>
      ) : (
        <>
          <ul
            className={`flex flex-col ${expanded ? 'max-h-[60vh] overflow-y-auto' : ''}`}
          >
            {(expanded ? sorted : sorted.slice(0, COLLAPSED_ROWS)).map(
              (member) => {
                const name = memberLabel(member, t('panel.chat.unknown'))
                return (
                  <li
                    key={member.userId}
                    className="flex min-h-9 items-center gap-1.5"
                  >
                    <span className="text-primary min-w-0 truncate text-[13.5px] leading-[1.5] font-medium">
                      {name}
                    </span>
                    {member.userId === hostUserId && (
                      <img
                        src={crownIcon}
                        alt={t('panel.chat.host')}
                        title={t('panel.chat.host')}
                        className="size-[13px] shrink-0"
                      />
                    )}
                    {member.userId === myUid ? (
                      <span className="bg-hover text-secondary shrink-0 rounded-[6px] px-1.5 py-px text-[11.5px] leading-[1.5] font-medium">
                        {t('panel.chat.viewers.me')}
                      </span>
                    ) : !hasMenu(member) ? null : (
                      <button
                        type="button"
                        data-viewer-trigger=""
                        aria-label={t('panel.chat.viewers.menu', { name })}
                        aria-haspopup="menu"
                        aria-expanded={menu?.member.userId === member.userId}
                        onClick={(event) => {
                          opener.current = event.currentTarget
                          setMenu(
                            menu?.member.userId === member.userId
                              ? null
                              : {
                                  member,
                                  anchor:
                                    event.currentTarget.getBoundingClientRect(),
                                },
                          )
                        }}
                        className={`hover:bg-hover hover:text-primary ml-auto flex size-[26px] shrink-0 items-center justify-center rounded-[7px] text-[15px] leading-[26px] ${menu?.member.userId === member.userId ? 'bg-hover text-primary' : 'text-secondary'}`}
                      >
                        •••
                      </button>
                    )}
                  </li>
                )
              },
            )}
          </ul>
          {!expanded && sorted.length > COLLAPSED_ROWS && (
            <button
              type="button"
              onClick={() => {
                setMenu(null)
                setExpanded(true)
              }}
              className="border-border-strong text-primary hover:bg-hover flex h-9 items-center justify-center rounded-[10px] border text-[13.5px] font-bold"
            >
              {t('panel.chat.viewers.more')}
            </button>
          )}
        </>
      )}
      {menu && (
        <RowMenu anchor={menu.anchor} onClose={() => setMenu(null)}>
          <ProfileMenuContent
            label={menu.member.nickname ?? t('panel.chat.unknown')}
            nicknameCode={menu.member.nicknameCode}
            {...menuItems(menu.member)}
            opener={opener}
            onClose={() => setMenu(null)}
          />
        </RowMenu>
      )}
    </ChatDialog>
  )
}

/**
 * 줄 「•••」 아래에 여는 메뉴. 목록이 스크롤 상자라 안에 두면 잘리므로 화면 기준(fixed)으로 놓고,
 * 아래 공간이 모자라면 위로 연다. 바깥 누름으로 닫힌다(Esc는 모달이 받아 넘긴다).
 */
function RowMenu({
  anchor,
  onClose,
  children,
}: {
  anchor: DOMRect
  onClose(): void
  children: React.ReactNode
}) {
  const ref = useRef<HTMLDivElement>(null)
  const [up, setUp] = useState(false)
  // 웹 — 띄운 창에 그려져도 그 창 크기로 자리를 잡고 그 창에서 닫힌다(SPEC-FDH-344-popout §3.2). 첫 그리기 전에는
  // 요소가 없어 이 탭 창이고, 자리는 그린 뒤 그 창 값으로 다시 잡는다.
  const [view, setView] = useState<Window>(window)

  useLayoutEffect(() => {
    const el = ref.current
    const owner = el?.ownerDocument.defaultView ?? window
    setView(owner)
    if (!el) return
    const measure = () =>
      setUp(anchor.bottom + 4 + el.offsetHeight > owner.innerHeight)
    measure()
    // 잠긴 「차단」을 펼치면 메뉴가 늘어난다 — 화면 기준으로 놓은 메뉴라 스크롤로 닿지 않으니 다시 잰다.
    if (typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(measure)
    observer.observe(el)
    return () => observer.disconnect()
  }, [anchor])

  useEffect(() => {
    const doc = ref.current?.ownerDocument ?? document
    const onDown = (event: PointerEvent) => {
      const target = event.target as Element
      if (ref.current?.contains(target)) return
      if (target.closest('[data-viewer-trigger]')) return
      onClose()
    }
    doc.addEventListener('pointerdown', onDown)
    return () => doc.removeEventListener('pointerdown', onDown)
  }, [onClose])

  return (
    <div
      ref={ref}
      role="menu"
      style={{
        right: view.innerWidth - anchor.right,
        ...(up
          ? { bottom: view.innerHeight - anchor.top + 4 }
          : { top: anchor.bottom + 4 }),
      }}
      className="bg-elevated border-border-elevated fixed z-10 w-[190px] rounded-[12px] border p-1.5 shadow-[0_1px_0_rgba(0,0,0,0.04),0_10px_15px_rgba(0,0,0,0.13)]"
    >
      {children}
    </div>
  )
}
