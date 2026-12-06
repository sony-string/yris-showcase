import { useState } from 'react'
import {
  Navigate,
  createFileRoute,
  redirect,
  useNavigate,
} from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { BlockStoreProvider } from '@/components/cowatch/chat/BlockStoreProvider'
import { ChatRoom } from '@/components/cowatch/chat/ChatRoom'
import { ChatScreenRoot } from '@/components/cowatch/chat-screen/ChatScreenRoot'
import { SyncNoticeDialog } from '@/components/cowatch/chat-screen/SyncNoticeDialog'
import { useCowatchIdentity } from '@/hooks/use-cowatch-identity'
import { useDocumentHead } from '@/hooks/use-document-head'
import { track } from '@/lib/analytics'
import { ensureBootSession } from '@/lib/boot-session'
import { isSupportedBrowser } from '@/lib/cowatch-extension'
import { endedRoute } from '@/lib/cowatch-handoff-routes'
import {
  ensureCowatchIdentity,
  readCowatchIdentity,
} from '@/lib/cowatch-identity'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { isRoomIdFormat } from '@/lib/cowatch-room-input'
import { apiFetch } from '@/lib/cowatch/api-fetch'
import { useChatSession } from '@/lib/cowatch/chat-screen/session'
import { RealtimeProvider } from '@/lib/cowatch/realtime/react'
import {
  roomSnapshotSchema as copiedSnapshotSchema,
  type RoomSnapshot as CopiedSnapshot,
} from '@/schemas/room-snapshot'
import { roomSnapshotSchema, type RoomSnapshot } from '@/schemas/cowatch'
import { chatOnlySearchSchema } from './-cowatch-room-search'

/**
 * `/cowatch/rooms/$roomId/chat` — 확장을 쓸 수 없는 환경의 채팅 화면(SPEC-FDH-344-chat-web §3.2). 로비 레이아웃
 * 밖이다.
 *
 * 들어오면 위에서부터 첫 맞는 줄로 보낸다(§2 「채팅 화면에 들어오기」): 데스크톱 크롬 계열 → 방 모달(그 환경은
 * 확장 설치 흐름, 설치 안내의 「채팅방만 이용하기」로 온 `chatOnly=1`이면 통과) · 회원도 비회원도 아님(비회원
 * 쿠키도 없음) → 방 모달 · 방이 404이거나 끝남 → 끝난 방 안내(W12) · 그 방 참여자가 아님 → 방 모달 · 방을
 * 받지 못함 → 방 모달(오류 화면과 「다시 시도」는 방 모달 것). 방 모달로는 교체 이동하고 `chatOnly`를 잇는다.
 *
 * 방은 복사한 요청 함수로 한 번 받아 웹 스키마로 판단하고, 복사한 스키마(모르는 칸을 지우지 않는다)로 검사한 값을
 * 열린 방 목록에 넣는다 — 웹 스키마는 복사한 방 상태가 읽는 칸(참여자 목록·위치 상태)을 지운다. 이 화면의 서버
 * 데이터는 TanStack Query를 거치지 않는다(§5 — 복사한 코드가 실시간 수신과 REST 응답을 한 저장소에서 합친다).
 */
export const Route = createFileRoute('/cowatch_/rooms/$roomId/chat')({
  validateSearch: chatOnlySearchSchema,
  beforeLoad: async ({ params, search, preload }) => {
    if (!isCowatchEnabled()) throw redirect({ to: '/cowatch', replace: true })
    const { chatOnly } = search
    if (isSupportedBrowser() && chatOnly !== 1) throw toRoomModal(params.roomId)
    await ensureBootSession(search.auth === undefined)
    // 미리 불러오기는 비회원 쿠키를 묻지 않는다 — 들어오지도 않은 화면이 비회원 토큰을 받는다.
    if (!preload) await ensureCowatchIdentity()
    if (readCowatchIdentity() === null) {
      throw toRoomModal(params.roomId, chatOnly)
    }
  },
  loaderDeps: ({ search }) => ({ chatOnly: search.chatOnly }),
  loader: ({ params, deps }) => loadChatRoom(params.roomId, deps.chatOnly),
  component: CowatchChatRoute,
})

function toRoomModal(roomId: string, chatOnly?: 1) {
  return redirect({
    to: '/cowatch/rooms/$roomId',
    params: { roomId },
    search: chatOnly === 1 ? { chatOnly } : {},
    replace: true,
  })
}

async function loadChatRoom(
  roomId: string,
  chatOnly: 1 | undefined,
): Promise<{ room: RoomSnapshot; snapshot: CopiedSnapshot }> {
  if (!isRoomIdFormat(roomId)) throw toRoomModal(roomId, chatOnly)
  let response: Response
  try {
    response = await apiFetch(
      'cowatch',
      `/v1/rooms/${encodeURIComponent(roomId)}`,
    )
  } catch {
    throw toRoomModal(roomId, chatOnly)
  }
  if (response.status === 404) {
    throw redirect({ ...endedRoute(roomId), replace: true })
  }
  if (!response.ok) throw toRoomModal(roomId, chatOnly)
  const body: unknown = await response.json().catch(() => null)
  const room = roomSnapshotSchema.safeParse(body)
  const snapshot = copiedSnapshotSchema.safeParse(body)
  if (!room.success || !snapshot.success) throw toRoomModal(roomId, chatOnly)
  if (room.data.status === 'ENDED') {
    throw redirect({ ...endedRoute(roomId), replace: true })
  }
  if (room.data.me === null) throw toRoomModal(roomId, chatOnly)
  return { room: room.data, snapshot: snapshot.data }
}

function CowatchChatRoute() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.cowatchRoom.title'), isIndexable: false })
  const { roomId } = Route.useParams()
  const { chatOnly } = Route.useSearch()
  const { room, snapshot } = Route.useLoaderData()
  const navigate = useNavigate()
  // 방에 들어올 때마다 영상 동기화 안내를 먼저 띄우고, 「확인」을 누르면 연결한다(§2 「채팅 화면에 들어오기」).
  const [confirmedFor, setConfirmedFor] = useState<string | null>(null)
  // 설치 안내의 「채팅방만 이용하기」로 온 길은 「영상은 맞춰지지 않아요」를 이미 보고 골랐다 — 같은 안내를
  // 다시 띄우지 않는다(주소에 남아 새로고침해도 같다).
  const isNoticeSeen = chatOnly === 1 || confirmedFor === roomId

  if (!isNoticeSeen) {
    return (
      <SyncNoticeDialog
        onConfirm={() => {
          track('cowatch_sync_notice', { result_status: 'confirm' })
          setConfirmedFor(roomId)
        }}
        onBack={() => {
          track('cowatch_sync_notice', { result_status: 'back' })
          void navigate({ to: '/cowatch' })
        }}
      />
    )
  }
  // 다른 방의 채팅 화면으로 곧장 옮기면 세션을 닫고 새로 연다.
  return <ChatRouteSession key={roomId} room={room} snapshot={snapshot} />
}

function ChatRouteSession({
  room,
  snapshot,
}: {
  room: RoomSnapshot
  snapshot: CopiedSnapshot
}) {
  const session = useChatSession(room.roomId, snapshot)
  // 신고 기록은 화면 단위다 — 같은 방 화면 안에서 「신고함」이 남는다.
  const [reportedLog] = useState(() => new Set<string>())
  const { chatOnly } = Route.useSearch()
  // 로그아웃하거나 재발급이 실패해 세션을 잃으면(비회원은 쿠키가 없어지면) 방 모달로 보낸다(연결은 복사한
  // 코드가 멈춘다, §8).
  const hasSession = useCowatchIdentity() !== null
  if (!hasSession) {
    return (
      <Navigate
        to="/cowatch/rooms/$roomId"
        params={{ roomId: room.roomId }}
        search={chatOnly === 1 ? { chatOnly } : {}}
        replace
      />
    )
  }

  if (session === null) return null
  return (
    <RealtimeProvider connection={session.connection}>
      <BlockStoreProvider>
        <ChatRoom roomId={room.roomId} reportedLog={reportedLog}>
          <ChatScreenRoot session={session} room={room} />
        </ChatRoom>
      </BlockStoreProvider>
    </RealtimeProvider>
  )
}
