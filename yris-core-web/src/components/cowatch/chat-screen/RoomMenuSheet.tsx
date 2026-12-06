import { useEffect } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { Switch } from '@astryxdesign/core/Switch'
import { useChatRoomContext } from '@/components/cowatch/chat/ChatRoom'
import { useCowatchTheme } from '@/hooks/use-cowatch-theme'
import { ChatSheet } from './ChatSheet'
import { JoinIcon, LinkIcon, MoonIcon, ShieldIcon, ViewersIcon } from './icons'

const ROW = 'flex min-h-14 items-center gap-3 px-2'
/** 스위치 줄 — 라벨을 눌러도 켜고 끈다. 배치는 그대로 두고 라벨의 누르는 곳만 위아래 12px 넓혀 44px로 둔다. */
const SWITCH_ROW = `${ROW} [&_label]:-my-3 [&_label]:py-3`

/**
 * ⋯ 방 메뉴 시트(SPEC-FDH-344-chat-web §2 「화면 배치」, 시안 Main MoreMenu) — 맨 위에 「방 링크 복사」(방이 끝나면
 * 없음 — 누르면 시트를 닫고 누른 창을 `onCopyLink`에 넘긴다), 그 아래 확장 `ChatHeader` 설정 패널에 있던
 * 클린챗 스위치(저장 실패 줄 포함)와 「다크 모드」 스위치, 그리고 「시청자 목록 n명」(방이 끝나면 없음). 언어 선택과
 * 약관 링크는 웹 사이트에 따로 있어 두지 않는다.
 *
 * 내가 방장이고 방이 끝나지 않았으면 맨 위에 「입장 알림」 스위치 — 시트를 열 때 방 설정을 읽는다(확장 「방 설정」
 * 패널 자리, SPEC-FDH-237-join-ui §2 「방 설정」).
 */
export function RoomMenuSheet({
  onCopyLink,
  onViewers,
  onClose,
}: {
  /** 「방 링크 복사」 — 누른 창(띄운 창이면 그 창)을 넘긴다. */
  onCopyLink(view: Window): void
  onViewers(): void
  onClose(): void
}) {
  const { t } = useTranslation()
  const { ended, viewerCount, cleanbot, isHost, joinNotice } =
    useChatRoomContext()
  const { theme, setTheme } = useCowatchTheme()
  const roomSettings = isHost && !ended
  const { load: loadJoinNotice } = joinNotice
  // 시트를 열 때·방장이 될 때 읽는다.
  useEffect(() => {
    if (roomSettings) loadJoinNotice()
  }, [roomSettings, loadJoinNotice])
  const isDark = theme === 'dark'
  const hasShareLink = !ended

  function handleClose() {
    cleanbot.dismissFailure()
    joinNotice.dismissFailure()
    onClose()
  }

  return (
    <ChatSheet label={t('panel.room.menu')} onClose={handleClose}>
      {hasShareLink && (
        <button
          type="button"
          onClick={(event) =>
            onCopyLink(event.currentTarget.ownerDocument.defaultView ?? window)
          }
          className={`${ROW} text-primary text-left text-[15.5px]`}
        >
          <LinkIcon className="size-5 shrink-0" />
          <span className="flex-1">{t('panel.chat.shareLink.copy')}</span>
        </button>
      )}
      {roomSettings && (
        <>
          <div
            className={`${SWITCH_ROW} min-h-[60px] ${hasShareLink ? 'border-border border-t' : ''}`}
          >
            <Switch
              label={t('panel.chat.joinNotice.name')}
              description={t('panel.chat.joinNotice.description')}
              labelIcon={<JoinIcon className="text-primary size-5 shrink-0" />}
              labelPosition="start"
              labelSpacing="spread"
              value={joinNotice.value}
              isDisabled={joinNotice.busy}
              onChange={() => joinNotice.toggle()}
            />
          </div>
          {joinNotice.failed && (
            <p
              role="alert"
              className="text-brand-coral px-2 pb-1 text-[12px] leading-[18px] font-medium"
            >
              {t('panel.chat.cleanbot.saveFailed')}
            </p>
          )}
        </>
      )}
      <div
        className={`${SWITCH_ROW} min-h-[60px] ${roomSettings || hasShareLink ? 'border-border border-t' : ''}`}
      >
        <Switch
          label={t('panel.chat.cleanbot.name')}
          description={t('panel.chat.cleanbot.description')}
          labelIcon={<ShieldIcon className="text-primary size-5 shrink-0" />}
          labelPosition="start"
          labelSpacing="spread"
          value={cleanbot.value}
          isDisabled={cleanbot.busy}
          onChange={() => cleanbot.toggle()}
        />
      </div>
      {cleanbot.failed && (
        <p
          role="alert"
          className="text-brand-coral px-2 pb-1 text-[12px] leading-[18px] font-medium"
        >
          {t('panel.chat.cleanbot.saveFailed')}
        </p>
      )}
      <div className={`${SWITCH_ROW} border-border border-t`}>
        <Switch
          label={t('panel.chat.darkMode.name')}
          labelIcon={<MoonIcon className="text-primary size-5 shrink-0" />}
          labelPosition="start"
          labelSpacing="spread"
          value={isDark}
          onChange={() => void setTheme(isDark ? 'light' : 'dark')}
        />
      </div>
      {!ended && (
        <button
          type="button"
          onClick={onViewers}
          className={`${ROW} border-border text-primary border-t text-left text-[15.5px]`}
        >
          <ViewersIcon className="size-5 shrink-0" />
          <span className="flex-1">{t('panel.chat.viewers.title')}</span>
          {viewerCount !== null && (
            <span className="text-secondary text-[13.5px]">
              {t('panel.chat.header.count', { count: viewerCount })}
            </span>
          )}
          <Icon icon="chevronRight" size="sm" color="secondary" />
        </button>
      )}
    </ChatSheet>
  )
}
