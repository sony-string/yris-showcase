import { useRef, useState, type FocusEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { Link } from '@tanstack/react-router'
import { ChatPanel } from '@/components/cowatch/chat/ChatPanel'
import { useChatRoomContext } from '@/components/cowatch/chat/ChatRoom'
import type { MessageAction } from '@/components/cowatch/chat/MessageList'
import { ViewerListModal } from '@/components/cowatch/chat/ViewerListModal'
import { CowatchCover } from '@/components/CowatchCover'
import { NoticeSnackbarBand } from '@/components/notice-snackbar/NoticeSnackbarBand'
import { useAnimeTitle } from '@/lib/anime-title'
import { useChatScreen } from './chat-screen-context'
import { CopyLinkNotice } from './CopyLinkNotice'
import { GuestBand } from './GuestBand'
import { MessageSheet } from './MessageSheet'
import { PlaybackCard } from './PlaybackCard'
import { RoomMenuSheet } from './RoomMenuSheet'
import { useCopyRoomLink } from './use-copy-room-link'

/** `phone` 휴대폰 배치 · `tab` PC 배치의 오른쪽 채팅 열 · `popout` 띄운 창(SPEC-FDH-344-popout). */
export type ChatPlace = 'phone' | 'tab' | 'popout'

const ICON_BUTTON =
  'text-secondary hover:text-primary flex size-11 shrink-0 items-center justify-center rounded-md'

/** 입력창 쪽 포커스인가 — 띄운 창의 요소는 이 창의 `Element`가 아니라서 `instanceof`로 가르지 않는다. */
function isComposerFocus(event: FocusEvent<HTMLElement>): boolean {
  return event.target.closest('[data-chat-composer]') !== null
}

/**
 * 채팅 화면(SPEC-FDH-344-chat-web §2 「화면 배치」·§3.2, 시안 Main) — 머리줄, 복사한 채팅 목록·입력 영역(⋯ 방 메뉴·
 * 입력창·보내기), 재생 카드(PC 채팅 열에는 없다 — 왼쪽 열에 큰 카드), 시트, 시청자 목록 모달. 신고·차단 모달은
 * 이 화면이 정한 자리(`setDialogHost`)에 뜬다 — 띄운 창에 그려져도 그 창 안에 뜬다.
 *
 * 휴대폰 배치는 입력창에 포커스가 있는 동안 재생 카드를 한 줄로 접는다. 휴대폰 머리줄에는 작품 포스터(없으면 배너)를
 * 작게 두고, 비회원이면 채팅 목록 맨 위에 닫을 수 있는 안내 카드(로그인)를 둔다 — 띄운 창에도 둔다(로그인 창은 원래 탭에
 * 뜬다, `GuestBand`).
 *
 * 휴대폰 배치는 머리줄 바로 아래에 설문 공지 띠(#237)를 끼운다 — 화면 전체를 이 채팅이 덮어 셸의 떠 있는 카드가 설
 * 자리가 없다. 띠는 흐름 안이라 채팅 목록이 그만큼 아래로 밀린다. PC 배치는 셸 카드(왼쪽 아래)가 맡는다(`PcChatLayout`).
 */
export function CowatchChatScreen({
  place,
  card = 'full',
}: {
  place: ChatPlace
  /** 띄운 창의 카드 모양 — 휴대폰 배치는 입력 중인지로 정한다. */
  card?: 'full' | 'compact'
}) {
  const { t } = useTranslation()
  const { viewerCount, setDialogHost } = useChatRoomContext()
  const { roomId, room } = useChatScreen()
  const animeTitle = useAnimeTitle(room.anime.title)
  const [sheet, setSheet] = useState<'menu' | MessageAction | null>(null)
  const [viewersOpen, setViewersOpen] = useState(false)
  const [isTyping, setIsTyping] = useState(false)
  const menuButton = useRef<HTMLButtonElement>(null)
  const shareLink = useCopyRoomLink(roomId)
  const isPhone = place === 'phone'
  // PC 배치는 왼쪽 열의 방 제목이 페이지 제목이다.
  const Heading = place === 'tab' ? 'h2' : 'h1'

  const cardVariant = isPhone ? (isTyping ? 'compact' : 'full') : card
  const count =
    viewerCount === null
      ? null
      : t('panel.chat.header.count', { count: viewerCount })

  function handleFocus(event: FocusEvent<HTMLElement>) {
    if (isComposerFocus(event)) setIsTyping(true)
  }

  function handleBlur(event: FocusEvent<HTMLElement>) {
    if (isComposerFocus(event)) setIsTyping(false)
  }

  function handleViewers() {
    setSheet(null)
    setViewersOpen(true)
  }

  // 시트를 닫으면 ⋯ 버튼으로 포커스가 돌아간다(`ChatSheet`). 클립보드 쓰기는 이 처리기 안에서 바로 부른다.
  function handleCopyLink(view: Window) {
    setSheet(null)
    void shareLink.copy(view)
  }

  return (
    <div className="bg-surface relative flex h-full min-h-0 flex-col">
      <div
        inert={sheet !== null}
        onFocus={handleFocus}
        onBlur={handleBlur}
        className="flex min-h-0 flex-1 flex-col"
      >
        <header
          className={`border-border box-content flex h-12 shrink-0 items-center gap-0.5 border-b pt-[env(safe-area-inset-top)] ${isPhone ? 'px-1' : 'pr-2 pl-4'}`}
        >
          {isPhone && (
            <Link
              to="/cowatch"
              aria-label={t('panel.toLobby')}
              className={`${ICON_BUTTON} text-primary`}
            >
              <Icon icon="chevronLeft" size="md" />
            </Link>
          )}
          {isPhone && (
            <CowatchCover
              url={room.anime.coverAssetUrl ?? room.anime.bannerAssetUrl}
              animeTitle={animeTitle}
              className="mr-2 h-9 w-6 shrink-0 rounded-sm"
              isEager
              hasPlaceholderLabel={false}
            />
          )}
          <Heading className="flex min-w-0 items-baseline gap-2 text-[15px] font-bold whitespace-nowrap">
            <span data-clarity-mask="true" className="text-primary truncate">
              {place === 'tab' ? t('panel.tabs.chat') : room.title}
            </span>
            {count !== null && (
              <span className="text-secondary shrink-0 text-xs font-medium">
                {count}
              </span>
            )}
          </Heading>
        </header>
        {isPhone && <NoticeSnackbarBand />}
        <GuestBand isPopout={place === 'popout'} />
        <div className="min-h-0 flex-1">
          <ChatPanel
            onMessageLongPress={isPhone ? setSheet : undefined}
            beforeComposer={
              <>
                {shareLink.notice && (
                  <CopyLinkNotice
                    result={shareLink.notice.result}
                    isPrivate={room.visibility === 'PRIVATE'}
                  />
                )}
                {place === 'tab' ? null : (
                  <PlaybackCard variant={cardVariant} />
                )}
              </>
            }
            composerLeading={
              <button
                ref={menuButton}
                type="button"
                aria-label={t('panel.room.menu')}
                aria-haspopup="dialog"
                onClick={() => setSheet('menu')}
                className={ICON_BUTTON}
              >
                <Icon icon="moreHorizontal" size="md" />
              </button>
            }
          />
        </div>
      </div>
      {sheet === 'menu' && (
        <RoomMenuSheet
          onCopyLink={handleCopyLink}
          onViewers={handleViewers}
          onClose={() => setSheet(null)}
        />
      )}
      {sheet !== null && sheet !== 'menu' && (
        <MessageSheet action={sheet} onClose={() => setSheet(null)} />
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
      <div ref={setDialogHost} />
    </div>
  )
}
