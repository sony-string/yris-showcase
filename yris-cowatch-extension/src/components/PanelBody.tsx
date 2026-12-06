import { useEffect, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Spinner } from '@astryxdesign/core/Spinner'
import {
  EntryEndedSlot,
  EntryErrorSlot,
  IntroSlot,
  ReconsentSlot,
  RetrySlot,
  SignInSlot,
} from '@/components/HandoffSlots'
import { ChatHeader } from '@/components/chat/ChatHeader'
import { ChatPanel } from '@/components/chat/ChatPanel'
import { ChatRoom } from '@/components/chat/ChatRoom'
import { ChatbotTab } from '@/components/chatbot/ChatbotTab'
import { GuestBand, GuestClosingNotice } from '@/components/GuestNotices'
import { KickedSlot } from '@/components/KickedSlot'
import { NoticeSnackbarBand } from '@/components/notice-snackbar/NoticeSnackbarBand'
import { PanelTabs, type PanelTab } from '@/components/PanelTabs'
import { RoomScreen } from '@/components/handoff/RoomScreen'
import { useAccount } from '@/hooks/use-account'
import { useGuestClosing } from '@/hooks/use-guest-closing'
import { onAccountChange } from '@/lib/account'
import { chatbotQueryClient } from '@/lib/chatbot/query-client'
import { openWebRoomLogin } from '@/lib/handoff/web-lobby'
import { useWatching } from '@/lib/chatbot/watching'
import { selectPanelScreen, type PanelScreen } from '@/lib/panel-screen'
import { resetChatbotStore } from '@/stores/chatbot-store'
import { useOpenRoomsStore, useVisibleRoom } from '@/stores/open-rooms-store'

/** 패널 본문 — 계정 상태와 연 방 목록으로 §5.2 화면 하나를 고른다. 패널을 다시 열지 않고 바뀐다. */
export function PanelBody() {
  const { t } = useTranslation()
  const account = useAccount()
  const visibleRoom = useVisibleRoom()
  const picked = useOpenRoomsStore((state) => state.picked)
  const entryResult = useOpenRoomsStore((state) => state.entryResult)
  // 신고 기록은 패널에 둔다 — 방을 옮겼다 돌아와도 「신고함」이 남고(PRD-FDH-239 US-2-5) 계정이 바뀌면 비운다.
  const [reported, setReported] = useState(() => ({
    uid: account.uid,
    log: new Set<string>(),
  }))
  if (reported.uid !== account.uid)
    setReported({ uid: account.uid, log: new Set<string>() })
  // 다른 계정이 로그인하면 챗봇의 화면 상태와 조회 캐시를 비운다 — 지난 계정의 대화 id · 쓰던 질문 ·
  // 받아 둔 대화가 새지 않게(SPEC-ext-chatbot-tab §2). 같은 계정으로 다시 로그인하면 둔다.
  useEffect(
    () =>
      onAccountChange(() => {
        resetChatbotStore()
        chatbotQueryClient.clear()
      }),
    [],
  )

  const screen = selectPanelScreen({
    account: account.state,
    visibleRoom,
    picked,
    entryResult,
  })

  switch (screen) {
    case 'loading':
      return (
        <div className="flex h-full items-center justify-center p-8">
          <Spinner label={t('panel.loading')} />
        </div>
      )
    case 'P01':
      return (
        visibleRoom && (
          <ChatRoom
            key={visibleRoom.roomId}
            roomId={visibleRoom.roomId}
            reportedLog={reported.log}
          >
            <RoomTabsScreen roomId={visibleRoom.roomId} />
          </ChatRoom>
        )
      )
    default:
      return <OutsideRoomScreen screen={screen} />
  }
}

/**
 * 방 밖 화면(P00 소개 · 로그인 · 동의 · 다시 시도 · 강퇴 · 입장 결과) — 맨 위에 설문 공지 띠(core-web #237)를 두고
 * 그 아래에 화면 하나를 그린다. 띠는 흐름 안이라 화면이 그만큼 아래로 밀린다. 화면은 남은 높이를 채우는 칸에
 * 넣는다 — 패널 높이를 채우는 화면(`h-full`인 P29)이 띠 높이만큼 넘치지 않게. 로딩 중에는 띠를 두지 않는다
 * (곧 다른 화면으로 바뀐다).
 */
function OutsideRoomScreen({
  screen,
}: {
  screen: Exclude<PanelScreen, 'loading' | 'P01'>
}) {
  return (
    <>
      <NoticeSnackbarBand />
      <div className="flex flex-1 flex-col">{outsideRoomContent(screen)}</div>
    </>
  )
}

function outsideRoomContent(
  screen: Exclude<PanelScreen, 'loading' | 'P01'>,
): ReactNode {
  switch (screen) {
    case 'entry-ended':
      return <EntryEndedSlot />
    case 'entry-error':
      return <EntryErrorSlot />
    case 'P00':
      return <IntroSlot />
    case 'P24':
      return <SignInSlot />
    case 'P25':
      return <ReconsentSlot />
    case 'P26':
      return <RetrySlot />
    case 'P29':
      return <KickedSlot />
  }
}

/**
 * P01 방 화면 조립 — 채팅 머리줄 바로 아래에 「채팅」 · 「챗봇」 탭 줄을 두고, 그 아래(종료 띠 · 싱크 바
 * 다음)에 고른 탭의 본문을 그린다(SPEC-ext-chatbot-tab §2 · ARCH-ext-chatbot LD-3).
 *
 * - 채팅 본문은 늘 마운트돼 있고, 챗봇 본문은 「챗봇」 탭을 처음 열 때 마운트한다 — 그 전에는 챗봇
 *   서버를 부르지 않는다(NFR-3). 한 번 연 뒤로는 안 보이는 쪽을 `hidden`으로 숨기기만 해서 채팅 수신 ·
 *   답변 스트림 · 두 입력창의 글이 탭을 오가도 남는다.
 * - 「챗봇」 탭은 판정(`useWatching`)이 `ready`일 때만 열린다. 보는 중에 `ready`가 아니게 되면 「채팅」으로
 *   돌아가고 챗봇 본문을 내린다.
 * - `ChatRoom`(방마다 새로 만들어진다) 안이라 방이 바뀌면 「채팅」을 고른 처음 상태로 돌아간다.
 * - 비회원이면 「채팅」 본문 맨 위에 안내 카드를 둔다(문구가 채팅 닉네임 이야기라 채팅 탭에만). 회원이 모두
 *   나가 방이 곧 끝나는 동안은 그 자리에 곧 끝남 안내를 두고 카드는 숨긴다. 챗봇은
 *   비회원도 쓴다 — 챗봇 서버의 방문자 한도로 묻고, 다 쓰면 입력창 자리에 로그인 안내가 뜬다.
 *   「로그인」은 둘 다 보던 방의 웹 페이지를 로그인 창과 함께 연다.
 */
function RoomTabsScreen({ roomId }: { roomId: string }) {
  const { t } = useTranslation()
  const isGuest = useAccount().state === 'guest'
  const isClosing = useGuestClosing(roomId)
  const watching = useWatching()
  const [selected, setSelected] = useState<PanelTab>('chat')
  const [chatbotOpened, setChatbotOpened] = useState(false)
  const ready = watching.status === 'ready'
  if (!ready && chatbotOpened) {
    setSelected('chat')
    setChatbotOpened(false)
  }

  return (
    <RoomScreen
      header={(frame) => (
        <>
          <ChatHeader
            title={frame.title}
            onViewerCountClick={frame.onViewerCountClick}
          />
          <PanelTabs
            selected={selected}
            chatbot={
              ready
                ? { enabled: true }
                : {
                    enabled: false,
                    reason: t(`panel.tabs.reason.${watching.status}`),
                  }
            }
            onSelect={(tab) => {
              setSelected(tab)
              if (tab === 'chatbot') setChatbotOpened(true)
            }}
          />
        </>
      )}
    >
      <div
        role="tabpanel"
        id="panel-tab-body-chat"
        aria-labelledby="panel-tab-chat"
        hidden={selected !== 'chat'}
        className="h-full"
      >
        <div className="flex h-full flex-col">
          {isClosing && <GuestClosingNotice roomId={roomId} />}
          {isGuest && <GuestBand roomId={roomId} hidden={isClosing} />}
          <div className="min-h-0 flex-1">
            <ChatPanel visible={selected === 'chat'} />
          </div>
        </div>
      </div>
      {ready && chatbotOpened && (
        <div
          role="tabpanel"
          id="panel-tab-body-chatbot"
          aria-labelledby="panel-tab-chatbot"
          hidden={selected !== 'chatbot'}
          className="h-full"
        >
          <ChatbotTab
            animeId={watching.animeId}
            current={watching.current}
            animeTitle={watching.animeTitle}
            onLogin={() => openWebRoomLogin(roomId)}
          />
        </div>
      )}
    </RoomScreen>
  )
}
