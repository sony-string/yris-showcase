import { useEffect, useState, useSyncExternalStore } from 'react'
import { createPortal } from 'react-dom'
import { useTranslation } from 'react-i18next'
import { useChatRoomContext } from '@/components/cowatch/chat/ChatRoom'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { roomOtt } from '@/lib/cowatch-ott'
import { changedEpisodeText } from '@/lib/cowatch/chat-screen/playback-card'
import type { ChatSession } from '@/lib/cowatch/chat-screen/session'
import { startPlaybackNoticeFeed } from '@/lib/cowatch/chat-screen/sync-feed'
import { canOpenPip } from '@/lib/cowatch/popout'
import { useRoomState } from '@/lib/cowatch/room/room-state'
import {
  applyTheme,
  clearTheme,
  readInitialTheme,
  startThemeSync,
} from '@/lib/cowatch/theme'
import type { RoomSnapshot } from '@/schemas/cowatch'
import { ChatScreenContext } from './chat-screen-context'
import { PcChatLayout, PhoneChatLayout } from './ChatLayouts'
import { CowatchChatScreen } from './CowatchChatScreen'
import { KickedScreen } from './KickedScreen'
import { PopoutCard } from './PopoutCard'
import { PopoutNotice } from './PopoutNotice'
import { usePopout } from './use-popout'

/** 회차가 바뀐 뒤 강조하는 시간(SPEC-FDH-344-chat-web §2 「재생 카드」). */
export const HIGHLIGHT_MS = 60_000

const VIEWPORT_FIT = 'viewport-fit=cover'

/**
 * 채팅 화면이 떠 있는 동안 viewport에 `viewport-fit=cover`를 켠다 — 화면을 노치·홈 인디케이터 아래까지 그리고,
 * 머리줄·입력 영역이 `env(safe-area-inset-*)`만큼 비킨다. 떠나면 원래 값으로 돌린다.
 */
function useViewportFitCover(): void {
  useEffect(() => {
    const meta = document.querySelector<HTMLMetaElement>(
      'meta[name="viewport"]',
    )
    if (!meta || meta.content.includes(VIEWPORT_FIT)) return
    const original = meta.content
    meta.content = `${original}, ${VIEWPORT_FIT}`
    return () => {
      meta.content = original
    }
  }, [])
}

/** 채팅 화면이 떠 있는 동안 복사한 테마 규칙으로 고른 값을 `<html data-theme>`에 건다. 떠나면 지운다. */
function useChatTheme(): void {
  useEffect(() => {
    applyTheme(readInitialTheme())
    const stopThemeSync = startThemeSync()
    return () => {
      stopThemeSync()
      clearTheme()
    }
  }, [])
}

/**
 * 채팅 화면 라우트의 본문(SPEC-FDH-344-chat-web §3.2) — 방 컨텍스트(`ChatRoom`) 안에 한 번 두는 일: 회차 바뀜
 * 감지(알림 줄·강조 1분), 화면이 다시 보이거나 네트워크가 돌아오면 바로 다시 연결, 테마·viewport. 그 아래 휴대폰·PC
 * 배치 하나를 그리고, 강퇴되면 강퇴 안내가 화면 전체를 덮는다. `data-page=cowatch-chat`으로 셸이 휴대폰 배치에서
 * 사이트 헤더·푸터·상담 버튼을 숨긴다. PC 배치는 채팅을 PiP 창·새 창으로 띄울 수 있다(SPEC-FDH-344-popout).
 */
export function ChatScreenRoot({
  session,
  room,
}: {
  session: ChatSession
  room: RoomSnapshot
}) {
  const { t } = useTranslation()
  const { pushEpisodeChanged, pushPlayback } = useChatRoomContext()
  const { roomId, connection, feed } = session
  const isPhone = usePhoneLayout()
  const roomState = useRoomState(roomId)
  const [highlight, setHighlight] = useState<{ label: string } | null>(null)
  const { popout, open, restore } = usePopout(room.title)
  // 방 OTT — 스냅샷 값, 없으면 받은 상태의 `ott.provider`(재생 카드와 같은 규칙). 글자 하나만 구독해 상태가 올
  // 때마다 화면 전체를 다시 그리지 않는다.
  const feedProvider = useSyncExternalStore(
    feed.subscribe,
    () => feed.getState().position?.ott?.provider ?? null,
  )
  const provider = roomOtt(room.provider ?? feedProvider)

  useChatTheme()
  useViewportFitCover()

  useEffect(
    () =>
      feed.onEpisodeChange((next, previous) => {
        const label = changedEpisodeText(next, previous, t)
        pushEpisodeChanged(label)
        setHighlight({ label })
      }),
    [feed, pushEpisodeChanged, t],
  )

  // 방장 재생 조작 줄(SPEC-FDH-376) — 방장 본인·끝난 방은 만들지 않는다. 회차 줄은 위 `onEpisodeChange`가 넣는다.
  const amHost = roomState?.amHost === true
  const ended = roomState?.ended === true
  useEffect(() => {
    if (amHost || ended) return
    return startPlaybackNoticeFeed(connection, roomId, pushPlayback)
  }, [connection, roomId, amHost, ended, pushPlayback])

  useEffect(() => {
    if (highlight === null) return
    const timer = setTimeout(() => setHighlight(null), HIGHLIGHT_MS)
    return () => clearTimeout(timer)
  }, [highlight])

  // 앱·다른 탭에서 돌아오면 다음 시도를 기다리지 않는다. 멈춤(서버 거부)은 「다시 연결」로만 붙는다.
  useEffect(() => {
    const retry = () => {
      if (connection.getStatus().status === 'reconnecting') {
        connection.reconnect()
      }
    }
    const handleVisibility = () => {
      if (document.visibilityState === 'visible') retry()
    }
    document.addEventListener('visibilitychange', handleVisibility)
    window.addEventListener('online', retry)
    return () => {
      document.removeEventListener('visibilitychange', handleVisibility)
      window.removeEventListener('online', retry)
    }
  }, [connection])

  const value = {
    roomId,
    room,
    feed,
    highlight: highlight?.label ?? null,
    endHighlight: () => setHighlight(null),
    reconnect: () => connection.reconnect(),
  }

  const kicked = roomState?.kicked === true
  // 띄운 동안은 입력 방식이 터치로 바뀌어도(2-in-1의 태블릿 모드 등) PC 배치를 둔다 — 채팅은 띄운 창 한 곳에만 그린다.
  const phone = isPhone && popout === null
  let body = phone ? (
    <PhoneChatLayout />
  ) : (
    <PcChatLayout
      popoutCard={
        <PopoutCard
          provider={provider}
          canPip={canOpenPip()}
          isPoppedOut={popout !== null}
          onPopout={(kind) => void open(kind)}
        />
      }
      notice={popout && <PopoutNotice kind={popout.kind} onRestore={restore} />}
    />
  )
  if (kicked) {
    body = phone ? (
      <div className="fixed inset-0 z-30">
        <KickedScreen />
      </div>
    ) : (
      <KickedScreen />
    )
  }

  return (
    <ChatScreenContext value={value}>
      <div data-page="cowatch-chat">{body}</div>
      {/* 띄운 창에는 같은 화면만 그린다 — 방 컨텍스트는 이 탭에 있고 포털을 넘어 이어진다(SPEC-FDH-344-popout). */}
      {popout !== null &&
        createPortal(
          <div className="bg-surface text-primary fixed inset-0">
            {kicked ? (
              <KickedScreen />
            ) : (
              <CowatchChatScreen
                place="popout"
                card={popout.kind === 'pip' ? 'compact' : 'full'}
              />
            )}
          </div>,
          popout.window.document.body,
        )}
    </ChatScreenContext>
  )
}
