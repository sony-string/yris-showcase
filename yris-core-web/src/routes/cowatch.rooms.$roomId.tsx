import { useEffect, useState } from 'react'
import {
  createFileRoute,
  redirect,
  useNavigate,
  useRouter,
} from '@tanstack/react-router'
import { useSuspenseQuery } from '@tanstack/react-query'
import { ZodError } from 'zod'
import { roomQueryOptions, shouldRetryCowatchQuery } from '@/api/cowatch-rooms'
import { RoomAgeQuestion } from '@/components/cowatch/RoomAgeQuestion'
import {
  RoomJoinModal,
  type AutoJoin,
} from '@/components/cowatch/RoomJoinModal'
import {
  RoomFailureScreen,
  RoomNotFoundScreen,
} from '@/components/cowatch/RoomStatusScreen'
import { useCloseCowatchModal } from '@/hooks/use-close-cowatch-modal'
import { useCowatchIdentity } from '@/hooks/use-cowatch-identity'
import {
  isSessionLost,
  promptCowatchLoginToJoin,
  type ModalJoinResult,
} from '@/hooks/use-room-join'
import { isApiError } from '@/lib/api-client'
import { ensureBootSession } from '@/lib/boot-session'
import { takeAutoJoinIntent } from '@/lib/cowatch-auto-join'
import { endedRoute } from '@/lib/cowatch-handoff-routes'
import {
  ensureCowatchIdentity,
  readCowatchIdentity,
} from '@/lib/cowatch-identity'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { isRoomIdFormat } from '@/lib/cowatch-room-input'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useDocumentHead } from '@/hooks/use-document-head'
import { useTranslation } from 'react-i18next'
import { roomSearchSchema } from './-cowatch-room-search'

/**
 * `/cowatch/rooms/$roomId` — 로비 위에 뜨는 방 모달. 링크로 받은 방 주소의 착지이기도 하다.
 *
 * 도착만으로는 입장하지 않는다. 회원이 아니면 비회원 쿠키로 비회원 토큰을 받아 보고(확인 화면 없이), 그것도
 * 없으면 방을 읽지 않고 나이 질문(「만 14세 이상인가요?」 — 「네」면 비회원으로 참여)을 띄운다. 판정은
 * `beforeLoad`·`loader`가 하되 부수 효과(기록·로그인 창)는 컴포넌트가 한다 — 라우터가 링크 hover에도 미리
 * 불러오므로 거기 두면 hover만으로 로그인 창이 뜬다. 같은 이유로 미리 불러오기는 비회원 쿠키를 묻지 않는다.
 *
 * `login=1`이면 방 모달 위에 로그인 창을 띄운다(확장의 비회원 안내 띠 「로그인」). 창을 닫거나 로그인하면
 * 주소에서 걷고, 그 로그인으로 돌아온 회원은 공개방에 「참여하기」 없이 한 번 참여한다(`cowatch-auto-join`의 일회용
 * 표시 — 주소 값은 믿지 않는다). `chatOnly=1`이면 채팅으로만 참여한다(`RoomJoinModal`).
 */
export const Route = createFileRoute('/cowatch/rooms/$roomId')({
  validateSearch: roomSearchSchema,
  beforeLoad: async ({ search, preload }) => {
    if (!isCowatchEnabled()) throw redirect({ to: '/cowatch', replace: true })
    await ensureBootSession(search.auth === undefined)
    if (!preload) await ensureCowatchIdentity()
    return { hasIdentity: readCowatchIdentity() !== null }
  },
  loader: async ({ context, params }) => {
    if (!context.hasIdentity) return { isIdValid: true }
    if (!isRoomIdFormat(params.roomId)) return { isIdValid: false }
    const options = roomQueryOptions(params.roomId)
    // 다시 보내도 같은 실패(4xx·응답 모양)는 캐시의 실패를 그대로 쓴다 — 라우터가 첫 진입에 로더를 한 번
    // 더 돌리는데, 그때마다 없는 방을 다시 묻지 않는다. 5xx는 「다시 시도」가 새로 받는다.
    const cached = context.queryClient.getQueryState(options.queryKey)
    // 401은 빼고 — 재발급 뒤에는 다시 물어야 한다.
    if (
      cached?.status === 'error' &&
      !shouldRetryCowatchQuery(0, cached.error) &&
      !(isApiError(cached.error) && cached.error.status === 401)
    ) {
      throw cached.error
    }
    const room = await context.queryClient.ensureQueryData(options)
    if (room.status === 'ENDED') {
      throw redirect({ ...endedRoute(params.roomId), replace: true })
    }
    return { isIdValid: true }
  },
  errorComponent: RoomRouteError,
  component: RoomRoute,
})

/** 회원도 비회원도 아니다 — 세션이 확정됐는데 같이보기 신원이 없다. */
function useHasNoIdentity(): boolean {
  return useCowatchIdentity() === null
}

function RoomRoute() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.cowatchRoom.title'), isIndexable: false })
  const { roomId } = Route.useParams()
  const { isIdValid } = Route.useLoaderData()
  const hasNoIdentity = useHasNoIdentity()
  const onClose = useCloseCowatchModal()
  // 나이 질문에 「네」라고 답했거나 확장 띠·채팅 화면 「로그인」에서 로그인하고 돌아왔다 — 방을 읽은 뒤 「참여하기」를 다시
  // 누르지 않게 참여를 한 번 잇는다(공개방만, `RoomJoinModal`).
  const [autoJoinFor, setAutoJoinFor] = useState<{
    roomId: string
    source: AutoJoin
  } | null>(null)
  useRoomLoginParam()
  useLoginReturnAutoJoin(setAutoJoinFor)

  if (hasNoIdentity) {
    return (
      <RoomGuestPrompt
        onGuestReady={() => setAutoJoinFor({ roomId, source: 'afterAgeCheck' })}
      />
    )
  }
  if (!isIdValid) return <RoomNotFoundScreen onClose={onClose} />
  // 방 주소에서 다른 방 주소로 곧장 옮기면 라우트 컴포넌트가 그대로 남는다 — 방마다 새로 그려
  // 앞 방의 결과(인계 완료·거절)와 치던 비밀번호가 따라오지 않게 한다.
  return (
    <RoomModal
      key={roomId}
      autoJoin={autoJoinFor?.roomId === roomId ? autoJoinFor.source : undefined}
      onAutoJoinConsumed={() => setAutoJoinFor(null)}
      onClose={onClose}
    />
  )
}

/**
 * `login=1` — 회원이 아니면 방 모달 위에 로그인 창(같이보기 맥락)을 한 번 띄우고, 창이 닫히면 주소에서 걷는다.
 * 로그인하면 돌아오는 주소에는 처음부터 `login`이 없다. 이미 회원이면 띄우지 않고 걷는다.
 *
 * 창을 띄울 때 그 방의 일회용 자동 참여 표시를 남기고, 로그인 없이 창이 닫히면 지운다(`promptCowatchLoginToJoin`).
 */
function useRoomLoginParam(): void {
  const { roomId } = Route.useParams()
  const { login, chatOnly } = Route.useSearch()
  const navigate = useNavigate()
  const identity = useCowatchIdentity()

  useEffect(() => {
    if (login !== 1 || identity === 'checking') return
    const dropLogin = () =>
      void navigate({
        to: '.',
        search: (prev) => ({ ...prev, login: undefined }),
        replace: true,
        resetScroll: false,
      })
    if (identity === 'member') {
      dropLogin()
      return
    }
    // 이미 떠 있으면 다시 열지 않는다(개발 모드 `StrictMode`가 효과를 두 번 돌린다).
    if (!useAuthModalStore.getState().isManuallyOpened) {
      promptCowatchLoginToJoin(roomId, roomReturnPath(roomId, chatOnly))
    }
    return useAuthModalStore.subscribe((state, previous) => {
      if (previous.isManuallyOpened && !state.isManuallyOpened) dropLogin()
    })
  }, [login, chatOnly, identity, navigate, roomId])
}

/**
 * 확장 띠·채팅 화면 「로그인」의 복귀 — 회원으로 이 방에 왔고 그 로그인이 남긴 일회용 표시가 이 방 것이면 한 번
 * 참여하도록 알린다. 채팅 화면에서 왔으면 채팅 화면이 `chatOnly`를 이어 방 모달로 보내 채팅으로 참여한다. 표시는 읽자마자 지워 새로고침·뒤로 가기로 다시 참여하지 않는다. 회원이 아니면 읽지 않는다(로그인 창이
 * 아직 떠 있을 수 있다).
 */
function useLoginReturnAutoJoin(
  requestAutoJoin: (request: { roomId: string; source: AutoJoin }) => void,
): void {
  const { roomId } = Route.useParams()
  const identity = useCowatchIdentity()

  useEffect(() => {
    if (identity !== 'member') return
    if (takeAutoJoinIntent(roomId)) {
      requestAutoJoin({ roomId, source: 'afterLogin' })
    }
  }, [identity, requestAutoJoin, roomId])
}

/** 로그인 뒤 돌아올 방 주소 — 채팅으로만 참여하던 것이면 그 표시를 남긴다. */
function roomReturnPath(roomId: string, chatOnly: 1 | undefined): string {
  const path = `/cowatch/rooms/${roomId}`
  return chatOnly === 1 ? `${path}?chatOnly=1` : path
}

/** 진행 중인 방만 참여 모달이다 — 알 수 없는 상태는 모달 안 실패 화면. */
function RoomModal({
  autoJoin,
  onAutoJoinConsumed,
  onClose,
}: {
  autoJoin: AutoJoin | undefined
  onAutoJoinConsumed: () => void
  onClose: () => void
}) {
  const { roomId } = Route.useParams()
  const { chatOnly } = Route.useSearch()
  const router = useRouter()
  const { data: room } = useSuspenseQuery(roomQueryOptions(roomId))
  const initialResult = useConsumedJoinResult(roomId)

  if (room.status !== 'LIVE') {
    return (
      <RoomFailureScreen
        onClose={onClose}
        onRetry={() => void router.invalidate()}
      />
    )
  }
  return (
    <RoomJoinModal
      room={room}
      initialResult={initialResult}
      isChatOnly={chatOnly === 1}
      autoJoin={autoJoin}
      onAutoJoinConsumed={onAutoJoinConsumed}
      onClose={onClose}
    />
  )
}

/**
 * 모달 밖에서 끝난 참여 결과를 한 번 읽고 기록에서 지운다 — 새로고침·뒤로·앞으로 온 방 주소는 처음
 * 화면으로 연다.
 */
function useConsumedJoinResult(roomId: string): ModalJoinResult | null {
  const router = useRouter()
  const navigate = useNavigate()
  const [initial] = useState(() => {
    const carried = router.state.location.state.cowatchJoin
    return carried?.roomId === roomId ? carried : undefined
  })

  useEffect(() => {
    if (initial === undefined) return
    void navigate({
      to: '.',
      search: (prev) => prev,
      state: (prev) => ({ ...prev, cowatchJoin: undefined }),
      replace: true,
      resetScroll: false,
    })
  }, [initial, navigate])

  if (initial === undefined) return null
  if (initial.outcome === 'rejected') {
    return { kind: 'rejected', errorType: initial.errorType ?? 'unknown' }
  }
  return { kind: initial.outcome, ottUrl: initial.ottUrl }
}

/**
 * 회원도 비회원도 아님 — 방을 읽지 않고 나이 질문을 띄운다. 비회원 토큰을 받으면 이 주소를 다시 판정해
 * (끝난 방이면 끝난 방 안내로) 방 모달을 연다.
 */
function RoomGuestPrompt({ onGuestReady }: { onGuestReady?: () => void }) {
  const { roomId } = Route.useParams()
  const { chatOnly } = Route.useSearch()
  const router = useRouter()
  const onClose = useCloseCowatchModal()

  function handleGuestReady() {
    onGuestReady?.()
    void router.invalidate()
  }

  return (
    <RoomAgeQuestion
      returnTo={roomReturnPath(roomId, chatOnly)}
      onGuestReady={handleGuestReady}
      onClose={onClose}
    />
  )
}

/** 셸과 로비는 살아 있다 — 모달 자리에서만 실패를 보인다. */
function RoomRouteError({ error }: { error: unknown }) {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.error.title'), isIndexable: false })
  const router = useRouter()
  const hasNoIdentity = useHasNoIdentity()
  const onClose = useCloseCowatchModal()

  // 401이어도 토큰이 남아 있으면(재발급은 됐는데 다시 401) 회원·비회원 신원이 있다 — 일반 실패로 둔다.
  if (hasNoIdentity || isSessionLost(error)) {
    return <RoomGuestPrompt />
  }
  if (
    error instanceof ZodError ||
    (isApiError(error) && error.status === 404)
  ) {
    return <RoomNotFoundScreen onClose={onClose} />
  }
  return (
    <RoomFailureScreen
      onClose={onClose}
      onRetry={() => void router.invalidate()}
    />
  )
}
