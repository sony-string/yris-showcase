/* eslint-disable react-refresh/only-export-components -- 방 컨텍스트 Provider와 그 훅을 한 파일에 둔다. */
import {
  createContext,
  use,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
  type ReactNode,
} from 'react'
import { createPortal } from 'react-dom'
import {
  BlockConfirmModal,
  type BlockTarget,
} from '@/components/cowatch/chat/BlockConfirmModal'
import {
  useBlockState,
  useBlockStore,
} from '@/components/cowatch/chat/BlockStoreProvider'
import {
  KickConfirmModal,
  type KickTarget,
} from '@/components/cowatch/chat/KickConfirmModal'
import { ReportModal } from '@/components/cowatch/chat/ReportModal'
import { promptChatLogin } from '@/components/cowatch/chat-screen/chat-login'
// 웹: 방문 분석(GA) — 확장에는 없다.
import { track } from '@/lib/analytics'
import { useAccount } from '@/lib/cowatch/use-account'
import { apiFetch } from '@/lib/cowatch/api-fetch'
import { visibleRows, type BlockState } from '@/lib/cowatch/chat/block'
import type { ChatMessage } from '@/lib/cowatch/chat/chat-codec'
import {
  isMasked,
  type Rejection,
  type Row,
} from '@/lib/cowatch/chat/chat-store'
import { createCleanbotSetting } from '@/lib/cowatch/chat/cleanbot'
import { createJoinNoticeSetting } from '@/lib/cowatch/chat/room-setting'
import { createKickClient } from '@/lib/cowatch/chat/kick'
import type { PlaybackLine } from '@/lib/cowatch/chat/playback-notice'
import {
  createReportClient,
  createReportModalState,
  reportItemState,
  type ModalView,
  type ReportReason,
} from '@/lib/cowatch/chat/report'
import { useChatRoom, type ChatProblem } from '@/lib/cowatch/chat/use-chat-room'
import { useRoomConnection } from '@/lib/cowatch/realtime/react'

/**
 * 방 하나의 채팅 상태를 머리줄(`ChatHeader`)과 본문(`ChatPanel`)에 나눠 준다. 같이보기 채팅 Figma
 * 페이지의 기능 다섯(237 채팅 · 238 도배 안내 · 239 신고 · 243 차단 · 240 클린챗)이 여기서 만난다.
 * 신고·차단 모달도 여기서 그린다 — 모달은 패널 전체를 덮는다.
 *
 * 웹 채팅 화면(SPEC-FDH-344-chat-web §3.1·§3.2): 라우트 컴포넌트가 이 방 컨텍스트를 한 번 두고 그 아래 채팅
 * 화면을 그린다. 채팅 화면은 띄운 창(PiP·새 창)으로 포털될 수 있어, 모달은 채팅 화면이 정한 자리
 * (`setDialogHost` — 지금 채팅 화면이 그려진 문서의 요소)에 포털로 그린다. 방장 전용 「내보내기」는 웹 채팅
 * 참여자에게 없다(`KICK_ENABLED` — `canKick`·`canKickUser` 늘 거짓, PRD-FDH-344 §2 비목표).
 */

type MessageRow = Extract<Row, { kind: 'message' }> & { message: ChatMessage }

export interface ChatRoomValue {
  roomId: string
  /** 차단한 사람을 뺀 표시 목록. */
  rows: Row[]
  ended: boolean
  myNickname: string | null
  viewerCount: number | null
  blockState: BlockState
  send(text: string): Rejection | null
  onProblem(listener: (problem: ChatProblem) => void): () => void
  isMasked(row: Row): boolean
  /** 방장이 쓴 메시지 행인가 — 닉네임 앞에 왕관을 그린다. 방장이 바뀌면 지난 행도 따라 바뀐다. */
  isHostRow(row: Row): boolean
  reveal(messageId: string): void
  reportState(row: Row): 'hidden' | 'enabled' | 'reported'
  /** 남의 확정 메시지면 「차단」이 있다 — 방이 끝난 뒤에도(SD-1). */
  canBlock(row: Row): row is MessageRow
  openReport(row: MessageRow, opener: HTMLElement | null): void
  openBlock(row: MessageRow, opener: HTMLElement | null): void
  /** 내가 방장이고 방이 끝나지 않았고 남의 확정 메시지면 「내보내기」가 있다(PRD-FDH-253 US-3-2). */
  canKick(row: Row): row is MessageRow
  openKick(row: MessageRow, opener: HTMLElement | null): void
  /** 메시지 없이 사람을 고른 차단·내보내기 — 시청자 목록 줄 메뉴가 쓴다. 규칙은 메시지 메뉴와 같다. */
  canBlockUser(userId: string): boolean
  /**
   * 비회원이면 회원에게 「차단」이 있는 같은 자리(남의 확정 메시지 · 남의 시청자 줄)에 잠긴 「차단」이 있다 —
   * 누르면 로그인 안내만 하고 차단 확인 창 · 차단 요청은 없다.
   */
  canBlockLocked(row: Row): row is MessageRow
  canBlockUserLocked(userId: string): boolean
  /** 잠긴 「차단」의 「로그인」 — 비회원 안내 카드의 「로그인」과 같은 흐름. */
  loginToBlock(): void
  canKickUser(userId: string): boolean
  openBlockUser(target: BlockTarget, opener: HTMLElement | null): void
  openKickUser(target: KickTarget, opener: HTMLElement | null): void
  cleanbot: {
    value: boolean
    busy: boolean
    failed: boolean
    toggle(): void
    dismissFailure(): void
  }
  /** 내가 지금 방장인가 — 「방 설정」을 보인다(SPEC-FDH-237-join-ui §2). */
  isHost: boolean
  /** 방 설정의 입장 알림 스위치 — 열 때마다 `load`로 읽는다. */
  joinNotice: {
    value: boolean
    busy: boolean
    failed: boolean
    load(): void
    toggle(): void
    dismissFailure(): void
  }
  /** 모달을 그릴 자리 — 채팅 화면이 자기 문서 안의 요소를 준다. 없으면 이 컴포넌트 자리에 그린다. */
  setDialogHost(host: HTMLElement | null): void
  /** 알림 줄 「방장이 <회차>로 넘어갔어요」를 넣는다 — 웹 채팅 화면의 회차 바뀜 감지가 부른다. */
  pushEpisodeChanged(label: string): void
  /** 방장 재생 조작 알림 줄을 넣는다(SPEC-FDH-376) — 웹 채팅 화면의 동기화 상태 방송 받기가 부른다. */
  pushPlayback(line: PlaybackLine): void
}

const ChatRoomContext = createContext<ChatRoomValue | null>(null)

export function useChatRoomContext(): ChatRoomValue {
  const value = use(ChatRoomContext)
  if (!value) throw new Error('ChatRoom 안에서만 쓸 수 있습니다.')
  return value
}

const notBlocked = () => false

/** 웹 채팅 참여자는 방장이어도 「내보내기」가 없다(SPEC-FDH-344-chat-web §2 「복사한 코드」 — 비목표). */
const KICK_ENABLED = false

export function ChatRoom({
  roomId,
  reportedLog,
  children,
}: {
  roomId: string
  /** 패널 단위 신고 기록 — 방을 옮겨도 「신고함」이 남는다. */
  reportedLog?: Set<string>
  children: ReactNode
}) {
  const chat = useChatRoom(roomId, reportedLog)
  const { store } = chat
  const [dialogHost, setDialogHost] = useState<HTMLElement | null>(null)
  const connection = useRoomConnection(roomId)
  const blockStore = useBlockStore()
  const isGuest = useAccount().state === 'guest'
  const { state: blockState, version: blockVersion } = useBlockState(blockStore)

  // ── 클린챗 설정 — 첫 방 연결 뒤 한 번 읽는다(SPEC-FDH-240-cleanbot-ui §2 「설정 읽기」).
  const [cleanbot] = useState(() => createCleanbotSetting(apiFetch))
  useSyncExternalStore(cleanbot.subscribe, cleanbot.version)
  useEffect(
    () => cleanbot.onChange((enabled) => store.setCleanbot(enabled)),
    [cleanbot, store],
  )
  const loaded = useRef(false)
  useEffect(() => {
    if (connection !== 'ready' || loaded.current) return
    loaded.current = true
    void cleanbot.load()
  }, [connection, cleanbot])

  // ── 방 설정 입장 알림(SPEC-FDH-237-join-ui §3.3) — 방장이 방 설정을 열 때 읽는다.
  const [joinNotice] = useState(() => createJoinNoticeSetting(apiFetch, roomId))
  useSyncExternalStore(joinNotice.subscribe, joinNotice.version)

  // ── 신고 모달(SPEC-FDH-239-report-ui §3.4).
  const [reportModal] = useState(createReportModalState)
  const [reportClient] = useState(() => createReportClient(apiFetch))
  const [reportView, setReportView] = useState<ModalView | null>(null)
  const syncReport = useCallback(
    () => setReportView(reportModal.view()),
    [reportModal],
  )
  const opener = useRef<HTMLElement | null>(null)
  const restoreFocus = () => opener.current?.focus()

  // ── 차단 확인 모달(SPEC-FDH-243-block-ui §2 「확인 모달」).
  const [blockModal, setBlockModal] = useState<{
    target: BlockTarget
    phase: 'confirm' | 'blocking' | 'failed' | 'full'
  } | null>(null)

  // ── 내보내기 확인 모달(PRD-FDH-253 US-3 수용기준 2 · FDH-234 Figma P28).
  const [kickClient] = useState(() => createKickClient(apiFetch))
  const [kickModal, setKickModal] = useState<{
    target: KickTarget
    phase: 'confirm' | 'kicking' | 'failed'
  } | null>(null)

  // 방이 끝나면 완료 화면이 아닌 신고 모달을 닫는다(LD-7). 이전 렌더 값과 견줘 렌더 중에 고친다.
  const [wasEnded, setWasEnded] = useState(chat.ended)
  if (chat.ended !== wasEnded) {
    setWasEnded(chat.ended)
    if (chat.ended) {
      reportModal.onRoomEnded()
      setReportView(reportModal.view())
    }
  }

  const rows = useMemo(
    () =>
      visibleRows(chat.rows, blockStore ? blockStore.isBlocked : notBlocked),
    // blockVersion — 차단이 성공하면 같은 행 배열도 다시 거른다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [chat.rows, blockStore, blockVersion],
  )

  const personOf = (row: MessageRow) => ({
    userId: row.message.userId,
    nickname: row.message.nickname,
    nicknameCode: row.message.nicknameCode,
  })

  const toTarget = (row: MessageRow) => ({
    roomId,
    messageId: row.message.messageId,
    userId: row.message.userId,
    nickname: row.message.nickname,
    nicknameCode: row.message.nicknameCode,
    text: row.message.text,
    serverTimeMs: row.message.serverTimeMs,
  })

  const value: ChatRoomValue = {
    roomId,
    rows,
    ended: chat.ended,
    myNickname: chat.myNickname,
    viewerCount: chat.viewerCount,
    blockState,
    send: (text) => {
      const rejection = chat.send(text)
      // 웹: 방문 분석(GA) — 입력 검사를 지나 보낸 메시지만 센다. 글은 싣지 않는다.
      if (rejection === null) {
        track('cowatch_chat_send', {
          participant: isGuest ? 'guest' : 'member',
        })
      }
      return rejection
    },
    onProblem: chat.onProblem,
    isMasked: (row) =>
      isMasked(row, {
        myUserId: chat.myUserId,
        cleanbot: chat.cleanbot,
        revealed: chat.revealed,
      }),
    reveal: store.reveal,
    pushEpisodeChanged: store.pushEpisodeChanged,
    pushPlayback: store.pushPlayback,
    reportState: (row) =>
      reportItemState(row, {
        myUserId: chat.myUserId,
        roomEnded: chat.ended,
        isReported: (id) => chat.reported.has(id),
      }),
    canBlock: (row): row is MessageRow =>
      blockStore !== null &&
      row.kind === 'message' &&
      !row.mine &&
      'messageId' in row.message &&
      row.message.userId !== chat.myUserId,
    openReport(row, from) {
      opener.current = from
      reportModal.open(toTarget(row), blockStore !== null)
      syncReport()
    },
    openBlock(row, from) {
      value.openBlockUser(personOf(row), from)
    },
    canBlockUser: (userId) =>
      blockStore !== null &&
      userId !== chat.myUserId &&
      !blockStore.isBlocked(userId),
    openBlockUser(target, from) {
      opener.current = from
      setBlockModal({ target, phase: 'confirm' })
    },
    canBlockLocked: (row): row is MessageRow =>
      isGuest &&
      row.kind === 'message' &&
      !row.mine &&
      'messageId' in row.message &&
      row.message.userId !== chat.myUserId,
    canBlockUserLocked: (userId) => isGuest && userId !== chat.myUserId,
    // 웹: 로그인 창을 띄우고 로그인하면 지금 채팅 화면으로 돌아와 다시 참여한다(확장은 웹 방 주소를 새 탭으로 연다). 띄운
    // 창에서 눌렀으면 원래 탭을 앞으로 가져온다. 주소는 누른 때의 것을 읽는다 — 이 컴포넌트는 라우터 밖(패널 시험
    // 받침)에서도 그려진다.
    loginToBlock: () =>
      promptChatLogin(
        roomId,
        window.location.pathname + window.location.search,
      ),
    isHostRow: (row) =>
      row.kind === 'message' &&
      (row.mine
        ? chat.isHost
        : 'userId' in row.message && row.message.userId === chat.hostUserId),
    canKick: (row): row is MessageRow =>
      KICK_ENABLED &&
      chat.isHost &&
      !chat.ended &&
      row.kind === 'message' &&
      !row.mine &&
      'messageId' in row.message &&
      row.message.userId !== chat.myUserId,
    openKick(row, from) {
      value.openKickUser(personOf(row), from)
    },
    canKickUser: (userId) =>
      KICK_ENABLED && chat.isHost && !chat.ended && userId !== chat.myUserId,
    openKickUser(target, from) {
      opener.current = from
      setKickModal({ target, phase: 'confirm' })
    },
    cleanbot: {
      value: cleanbot.value(),
      busy: cleanbot.busy(),
      failed: cleanbot.failed(),
      toggle: () => void cleanbot.toggle(),
      dismissFailure: cleanbot.dismissFailure,
    },
    isHost: chat.isHost,
    joinNotice: {
      value: joinNotice.value(),
      busy: joinNotice.busy(),
      failed: joinNotice.failed(),
      // 같은 함수를 넘긴다 — 시트가 의존 배열에 넣는다.
      load: joinNotice.load,
      toggle: () => void joinNotice.toggle(),
      dismissFailure: joinNotice.dismissFailure,
    },
    setDialogHost,
  }

  const report = {
    pick(reason: ReportReason) {
      reportModal.pick(reason)
      syncReport()
    },
    typeOther(text: string) {
      reportModal.typeOther(text)
      syncReport()
    },
    submit() {
      const view = reportModal.view()
      const body = reportModal.submit()
      if (!view || !body) return
      syncReport()
      const target = view.target
      void reportClient.send(target, body).then((result) => {
        if (result === 'ok') {
          store.markReported(target.messageId)
          // 웹: 방문 분석(GA).
          track('cowatch_chat_report', {})
        }
        // 제출 중에 닫았거나 다른 대상을 열었으면 그 모달은 건드리지 않는다.
        if (reportModal.view()?.target !== target) return
        reportModal.onSubmitResult(result)
        syncReport()
      })
    },
    startBlock() {
      const userId = reportModal.startBlock()
      if (!userId || !blockStore) return
      syncReport()
      void blockStore.block(userId, roomId).then((result) => {
        // 웹: 방문 분석(GA).
        if (result === 'blocked') track('cowatch_chat_block', {})
        reportModal.onBlockResult(result)
        syncReport()
        if (!reportModal.view()) restoreFocus()
      })
    },
    close() {
      reportModal.close()
      syncReport()
      restoreFocus()
    },
  }

  const block = {
    confirm() {
      if (!blockModal || !blockStore) return
      const { target } = blockModal
      setBlockModal({ target, phase: 'blocking' })
      void blockStore.block(target.userId, roomId).then((result) => {
        // 웹: 방문 분석(GA).
        if (result === 'blocked') track('cowatch_chat_block', {})
        setBlockModal((current) =>
          current?.target !== target
            ? current
            : result === 'blocked'
              ? null
              : { target, phase: result === 'full' ? 'full' : 'failed' },
        )
        if (result === 'blocked') restoreFocus()
      })
    },
    close() {
      setBlockModal(null)
      restoreFocus()
    },
  }

  const kick = {
    confirm() {
      if (!kickModal) return
      const { target } = kickModal
      setKickModal({ target, phase: 'kicking' })
      void kickClient.kick(roomId, target.userId).then((result) => {
        setKickModal((current) =>
          current?.target !== target
            ? current
            : result === 'failed'
              ? { target, phase: 'failed' }
              : null,
        )
        if (result !== 'failed') restoreFocus()
      })
    },
    close() {
      setKickModal(null)
      restoreFocus()
    },
  }

  const dialogs = (
    <>
      {reportView && (
        <ReportModal
          view={reportView}
          canSubmit={reportModal.canSubmit()}
          otherCount={reportModal.otherCount()}
          onPick={report.pick}
          onTypeOther={report.typeOther}
          onSubmit={report.submit}
          onBlock={report.startBlock}
          onClose={report.close}
        />
      )}
      {blockModal && (
        <BlockConfirmModal
          target={blockModal.target}
          phase={blockModal.phase}
          onConfirm={block.confirm}
          onClose={block.close}
        />
      )}
      {kickModal && (
        <KickConfirmModal
          target={kickModal.target}
          phase={kickModal.phase}
          onConfirm={kick.confirm}
          onClose={kick.close}
        />
      )}
    </>
  )

  return (
    <ChatRoomContext value={value}>
      {children}
      {dialogHost ? createPortal(dialogs, dialogHost) : dialogs}
    </ChatRoomContext>
  )
}
