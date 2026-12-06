import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useChatRoomContext } from '@/components/chat/ChatRoom'
import backIcon from '@/components/chat/back.svg'
import crownIcon from '@/components/chat/crown.svg'
import gearIcon from '@/components/chat/gear.svg'
import joinIcon from '@/components/chat/join.svg'
import linkIcon from '@/components/chat/link.svg'
import moonIcon from '@/components/chat/moon.svg'
import shieldOff from '@/components/chat/shield-off.svg'
import shieldOn from '@/components/chat/shield-on.svg'
import switchOff from '@/components/chat/switch-off.svg'
import switchOn from '@/components/chat/switch-on.svg'
import usersIcon from '@/components/chat/users.svg'
import { ViewerListModal } from '@/components/chat/ViewerListModal'
import { LanguageSelect } from '@/components/LanguageSelect'
import { PolicyLinks } from '@/components/PolicyLinks'
import { useTheme } from '@/hooks/use-theme'
import { roomShareUrl } from '@/lib/share-link'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'

/** 「방 링크 복사」 결과 안내를 보이는 시간(#52). */
const COPY_NOTICE_MS = 3000

/**
 * 채팅 패널 머리줄(Figma `FDH240/Header` Default · Active · `FDH240/HeaderMenu` · `FDH240/SettingsPanel`
 * On · Off). 방 제목(길면 말줄임 — FDH-234 SD-15)과 참여 인원, ⋮ → 「설정」 → 같은 자리의 설정 패널에 「클린챗」 스위치
 * (SPEC-FDH-240-cleanbot-ui §2 「설정 화면 위치」)와 그 아래 「다크 모드」 스위치(이 기기에만 저장 — `lib/theme.ts`),
 * 패널 언어 선택란, 구분선 아래 이용약관 · 개인정보처리방침 링크 줄(`PolicyLinks`).
 * 내가 방장이면 「설정」 아래 「방 설정」이 같은 자리에 입장 알림 스위치를 연다(SPEC-FDH-237-join-ui §3.3 ·
 * 시안 9rsoKvZ9as588HckXv9GpM 2-B). 열 때마다 서버 값을 읽고, 방장이 아니게 되면 닫힌다.
 * ⋮ 메뉴의 「설정」 아래 「시청자 목록」은 메뉴를 닫고 `ViewerListModal`을 띄운다(방이 끝나면 없다).
 * 메뉴 맨 위 「방 링크 복사」는 메뉴를 닫고 웹 방 화면 링크(`roomShareUrl`)만 클립보드에 넣은 뒤 패널 아래에
 * 결과를 3초 보인다 — 비번방이면 비밀번호는 따로 알리라는 줄을 더한다(#52, 방이 끝나면 없다).
 * 바깥을 누르거나 Esc면 닫힌다. `onViewerCountClick`이
 * 있으면 인원 수가 참여자 목록을 여는 버튼이다(PRD-FDH-234 US-12-1 · FDH-234 Figma P27).
 */
export function ChatHeader({
  title,
  onViewerCountClick,
}: {
  title: string
  onViewerCountClick?: () => void
}) {
  const { t } = useTranslation()
  const {
    roomId,
    ended,
    viewerCount,
    cleanbot,
    canEditRoomSettings,
    joinNotice,
  } = useChatRoomContext()
  const { theme, setTheme } = useTheme()
  const dark = theme === 'dark'
  const [open, setOpen] = useState<
    'menu' | 'settings' | 'room-settings' | null
  >(null)
  const [viewersOpen, setViewersOpen] = useState(false)
  // 누를 때마다 새 객체 — 같은 결과가 이어져도 3초를 처음부터 센다.
  const [copyNotice, setCopyNotice] = useState<{
    result: 'copied' | 'failed'
  } | null>(null)
  // 비번방 여부는 입장 스냅샷의 `visibility`(계약 4-1)에서 읽는다 — 골격 스키마가 모르는 칸도 통과시킨다.
  const privateRoom = useOpenRoomsStore(
    (state) =>
      state.rooms.find((room) => room.roomId === roomId)?.snapshot
        ?.visibility === 'PRIVATE',
  )
  const root = useRef<HTMLElement>(null)
  const menuButton = useRef<HTMLButtonElement>(null)

  const close = () => {
    setOpen(null)
    cleanbot.dismissFailure()
    joinNotice.dismissFailure()
  }

  // 클립보드 쓰기는 누른 처리기 안에서 바로 부른다(첫 `await` 전). 권한(`clipboardWrite`)을 더하지 않는다 —
  // 스토어 배포 뒤 권한이 늘면 확장이 꺼진다.
  const copyLink = async () => {
    close()
    menuButton.current?.focus()
    try {
      await navigator.clipboard.writeText(roomShareUrl(roomId))
      setCopyNotice({ result: 'copied' })
    } catch {
      setCopyNotice({ result: 'failed' })
    }
  }

  useEffect(() => {
    if (!copyNotice) return
    const timer = setTimeout(() => setCopyNotice(null), COPY_NOTICE_MS)
    return () => clearTimeout(timer)
  }, [copyNotice])

  // 방장이 넘어가거나 방이 끝나면 열린 「방 설정」을 닫는다(§2 「방 설정」).
  if (open === 'room-settings' && !canEditRoomSettings) setOpen(null)

  const back = () => {
    setOpen('menu')
    cleanbot.dismissFailure()
    joinNotice.dismissFailure()
  }

  const panelHead = (label: string) => (
    <div className="border-border flex items-center gap-1.5 border-b px-1.5 pt-1 pb-2">
      <button
        type="button"
        aria-label={t('panel.chat.header.back')}
        onClick={back}
        className="hover:bg-hover flex items-center rounded-[8px] px-1 py-0.5"
      >
        <img src={backIcon} alt="" className="size-[15px] dark:invert" />
      </button>
      <span className="text-secondary text-[12px] leading-[1.5] font-medium tracking-[0.36px]">
        {label}
      </span>
    </div>
  )

  useEffect(() => {
    if (!open) return
    const onDown = (event: PointerEvent) => {
      if (!root.current?.contains(event.target as Node)) close()
    }
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') close()
    }
    document.addEventListener('pointerdown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('pointerdown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  })

  return (
    <header
      ref={root}
      className="bg-surface border-border relative flex h-11 shrink-0 items-center justify-between gap-2 border-b pr-2 pl-5"
    >
      <h1 className="flex min-w-0 items-baseline gap-2 leading-[1.5] whitespace-nowrap">
        <span className="text-primary truncate text-[13.5px] font-bold tracking-[-0.135px]">
          {title}
        </span>
        {viewerCount !== null &&
          (onViewerCountClick ? (
            <button
              type="button"
              aria-label={t('panel.room.members')}
              onClick={onViewerCountClick}
              className="text-secondary hover:text-primary shrink-0 text-[12px] font-medium"
            >
              {t('panel.chat.header.count', { count: viewerCount })}
            </button>
          ) : (
            <span className="text-secondary shrink-0 text-[12px] font-medium">
              {t('panel.chat.header.count', { count: viewerCount })}
            </span>
          ))}
      </h1>
      <button
        ref={menuButton}
        type="button"
        aria-label={t('panel.chat.header.menu')}
        aria-haspopup="menu"
        aria-expanded={open !== null}
        onClick={() => (open ? close() : setOpen('menu'))}
        className={`flex size-[30px] shrink-0 items-center justify-center rounded-[8px] text-[18px] leading-[30px] font-medium ${
          open
            ? 'bg-hover text-primary'
            : 'text-secondary hover:bg-hover hover:text-primary'
        }`}
      >
        ⋮
      </button>
      {open && (
        <div className="bg-elevated border-border-elevated absolute top-10 right-2 z-20 flex w-[200px] flex-col gap-1 rounded-[12px] border p-1.5 shadow-[0_1px_0_rgba(0,0,0,0.04),0_10px_15px_rgba(0,0,0,0.13)]">
          {open === 'menu' ? (
            <div role="menu">
              {!ended && (
                <button
                  type="button"
                  role="menuitem"
                  onClick={() => void copyLink()}
                  className="text-primary hover:bg-hover flex w-full items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-left text-[13.5px] leading-[1.5] font-medium"
                >
                  <img
                    src={linkIcon}
                    alt=""
                    className="size-[15px] dark:invert"
                  />
                  {t('panel.chat.shareLink.copy')}
                </button>
              )}
              <button
                type="button"
                role="menuitem"
                onClick={() => setOpen('settings')}
                className="text-primary hover:bg-hover flex w-full items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-left text-[13.5px] leading-[1.5] font-medium"
              >
                <img
                  src={gearIcon}
                  alt=""
                  className="size-[15px] dark:invert"
                />
                {t('panel.chat.header.settings')}
              </button>
              {canEditRoomSettings && (
                <button
                  type="button"
                  role="menuitem"
                  onClick={() => {
                    setOpen('room-settings')
                    joinNotice.load()
                  }}
                  className="text-primary hover:bg-hover flex w-full items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-left text-[13.5px] leading-[1.5] font-medium"
                >
                  <img src={crownIcon} alt="" className="size-[15px]" />
                  {t('panel.chat.roomSettings.title')}
                </button>
              )}
              {!ended && (
                <button
                  type="button"
                  role="menuitem"
                  onClick={() => {
                    close()
                    setViewersOpen(true)
                  }}
                  className="text-primary hover:bg-hover flex w-full items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-left text-[13.5px] leading-[1.5] font-medium"
                >
                  <span
                    aria-hidden="true"
                    className="bg-secondary size-[15px] shrink-0 [mask-size:100%_100%]"
                    style={{ maskImage: `url("${usersIcon}")` }}
                  />
                  {t('panel.chat.viewers.title')}
                </button>
              )}
            </div>
          ) : open === 'room-settings' ? (
            <>
              {panelHead(t('panel.chat.roomSettings.title'))}
              <div className="flex items-center gap-2.5 rounded-[8px] px-2.5 py-2">
                <span
                  aria-hidden="true"
                  className="bg-primary size-3.5 shrink-0 [mask-size:100%_100%]"
                  style={{ maskImage: `url("${joinIcon}")` }}
                />
                <span className="flex min-w-0 flex-1 flex-col leading-[1.3] font-medium">
                  <span className="text-primary text-[13.5px]">
                    {t('panel.chat.joinNotice.name')}
                  </span>
                  <span className="text-secondary text-[11.5px]">
                    {t('panel.chat.joinNotice.description')}
                  </span>
                </span>
                <button
                  type="button"
                  role="switch"
                  aria-checked={joinNotice.value}
                  aria-label={t('panel.chat.joinNotice.name')}
                  disabled={joinNotice.busy}
                  onClick={joinNotice.toggle}
                  className="shrink-0 disabled:cursor-default"
                >
                  <img
                    src={joinNotice.value ? switchOn : switchOff}
                    alt=""
                    className="h-[18px] w-[30px] dark:invert"
                  />
                </button>
              </div>
              {joinNotice.failed && (
                <p
                  role="alert"
                  className="text-brand-coral px-2.5 pb-1 text-[12px] leading-[18px] font-medium"
                >
                  {t('panel.chat.cleanbot.saveFailed')}
                </p>
              )}
              <p className="text-secondary px-2.5 pt-0.5 pb-1.5 text-[11.5px] leading-[1.5]">
                {t('panel.chat.roomSettings.scope')}
              </p>
            </>
          ) : (
            <>
              {panelHead(t('panel.chat.header.settings'))}
              <div className="flex items-center gap-2.5 rounded-[8px] px-2.5 py-2">
                <img
                  src={cleanbot.value ? shieldOn : shieldOff}
                  alt=""
                  className="size-3.5 shrink-0 dark:invert"
                />
                <span className="flex min-w-0 flex-1 flex-col leading-[1.3] font-medium whitespace-nowrap">
                  <span className="text-primary text-[13.5px]">
                    {t('panel.chat.cleanbot.name')}
                  </span>
                  <span className="text-secondary text-[11.5px]">
                    {t('panel.chat.cleanbot.description')}
                  </span>
                </span>
                <button
                  type="button"
                  role="switch"
                  aria-checked={cleanbot.value}
                  aria-label={t('panel.chat.cleanbot.name')}
                  disabled={cleanbot.busy}
                  onClick={cleanbot.toggle}
                  className="shrink-0 disabled:cursor-default"
                >
                  <img
                    src={cleanbot.value ? switchOn : switchOff}
                    alt=""
                    className="h-[18px] w-[30px] dark:invert"
                  />
                </button>
              </div>
              {cleanbot.failed && (
                <p
                  role="alert"
                  className="text-brand-coral px-2.5 pb-1 text-[12px] leading-[18px] font-medium"
                >
                  {t('panel.chat.cleanbot.saveFailed')}
                </p>
              )}
              <div className="flex items-center gap-2.5 rounded-[8px] px-2.5 py-2">
                <span
                  aria-hidden="true"
                  className={`size-3.5 shrink-0 [mask-size:100%_100%] ${dark ? 'bg-primary' : 'bg-secondary'}`}
                  style={{ maskImage: `url("${moonIcon}")` }}
                />
                <span className="text-primary min-w-0 flex-1 text-[13.5px] leading-[1.3] font-medium whitespace-nowrap">
                  {t('panel.chat.darkMode.name')}
                </span>
                <button
                  type="button"
                  role="switch"
                  aria-checked={dark}
                  aria-label={t('panel.chat.darkMode.name')}
                  onClick={() => void setTheme(dark ? 'light' : 'dark')}
                  className="shrink-0"
                >
                  <img
                    src={dark ? switchOn : switchOff}
                    alt=""
                    className="h-[18px] w-[30px] dark:invert"
                  />
                </button>
              </div>
              <LanguageSelect />
              <hr className="border-border" />
              <PolicyLinks className="px-2.5 py-2" />
            </>
          )}
        </div>
      )}
      {/* 패널은 제 문서라 `fixed`는 패널 기준이다. 입력창(높이 94px) 위에 띄운다. */}
      {copyNotice && (
        <div className="pointer-events-none fixed inset-x-4 bottom-[104px] z-30 flex justify-center">
          <p
            role="status"
            className="bg-elevated border-border flex max-w-full flex-col items-center rounded-[14px] border px-3.5 py-2 text-center text-[13.5px] leading-[1.5] font-medium shadow-[0_1px_0_rgba(0,0,0,0.04),0_10px_15px_rgba(0,0,0,0.08)]"
          >
            {copyNotice.result === 'copied' ? (
              <>
                <span className="text-primary">
                  {t('panel.chat.shareLink.copied')}
                </span>
                {privateRoom && (
                  <span className="text-secondary text-[12px] leading-[18px]">
                    {t('panel.chat.shareLink.password')}
                  </span>
                )}
              </>
            ) : (
              <span className="text-brand-coral">
                {t('panel.chat.shareLink.failed')}
              </span>
            )}
          </p>
        </div>
      )}
      {viewersOpen && (
        <ViewerListModal
          roomId={roomId}
          onClose={() => {
            setViewersOpen(false)
            menuButton.current?.focus()
          }}
        />
      )}
    </header>
  )
}
