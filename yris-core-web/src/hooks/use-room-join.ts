import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate, useRouter, useRouterState } from '@tanstack/react-router'
import type { HistoryState } from '@tanstack/react-router'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { joinRoom, roomQueryOptions } from '@/api/cowatch-rooms'
import {
  track,
  type CowatchJoinMode,
  type CowatchJoinSource,
  type LoginEntryPoint,
} from '@/lib/analytics'
import { isApiError } from '@/lib/api-client'
import { ensureBootSession } from '@/lib/boot-session'
import {
  handOffRoom,
  probeForRoom,
  type ProbeResult,
} from '@/lib/cowatch-extension'
import {
  endedRoute,
  installReasonFor,
  installRoute,
} from '@/lib/cowatch-handoff-routes'
import { saveAutoJoinIntent } from '@/lib/cowatch-auto-join'
import { ensureCowatchIdentity } from '@/lib/cowatch-identity'
import { gaLinkProvider, roomOtt } from '@/lib/cowatch-ott'
import { isValidJoinCode } from '@/lib/cowatch-room-input'
import { saveLoginReturn } from '@/lib/login-return'
import { pickLobbySearch } from '@/routes/-cowatch-lobby-search'
import { ERROR_TYPES } from '@/schemas/problem-detail'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useAuthStore } from '@/stores/auth-store'
import { useGuestSessionStore } from '@/stores/guest-session-store'

/** 참여를 부른 자리 — 방 모달, 로비 카드, 로비 밖 화면(메인 블록·확장 복귀 화면 등). */
export type JoinFrom = 'modal' | 'lobby' | 'external'

export interface JoinTarget {
  roomId: string
  /** 열거값을 닫지 않는다 — `'PRIVATE'`만 비번방으로 본다. */
  visibility: string
  /** 비번방 모달에서만 싣는다. */
  joinCode?: string
  /**
   * 방 OTT — 방 요약·스냅샷의 `provider` 그대로다(없음·null은 넷플릭스). TVING 방이면 확장이 규약 3 이상,
   * 쿠팡플레이 방이면 4 이상이어야 한다(LD-17).
   */
  provider?: string | null
}

export interface JoinOptions {
  /**
   * 확장 없이 채팅으로만 참여한다 — 확장 확인을 건너뛰고 채팅 화면으로 간다. 확장을 쓸 수 있는 PC 크롬에서도
   * 설치 안내의 「채팅방만 이용하기」가 고른다.
   */
  chatOnly?: boolean
  /**
   * 사용자 활성화 없이도 확장에 방을 넘긴다 — 로그인에서 돌아온 자동 참여만 쓴다(확장 띠 「로그인」이면 패널이 이미
   * 열려 있다. 채팅 화면 「로그인」은 채팅 참여라 넘김이 없다).
   * 그 밖의 참여는 활성화가 식었으면 넘기지 않고 「<방 OTT>에서 열기」를 보인다.
   */
  sendWithoutActivation?: boolean
}

/** 방 모달이 받는 결과 — 모달 밖에서 부른 참여는 결과를 방 주소 모달로 옮겨 보인다. */
export type ModalJoinResult =
  | { kind: 'done' | 'expired'; ottUrl: string | null }
  | { kind: 'rejected'; errorType: string; retryAfterMs?: number }
  | { kind: 'invalidCode' }

/** 모든 오류가 슬러그를 갖지는 않는다(응답 모양 불일치) — 그런 실패는 일반 실패로 본다. */
const UNKNOWN_ERROR_TYPE = 'unknown'

/**
 * 401이 재발급 실패로 세션을 잃은 것인가 — 공용 래퍼는 재발급이 거절되면 토큰을 비운다(비회원은 비회원 쿠키가
 * 없어졌을 때). 재발급은 됐는데 다시 보낸 요청이 또 401이면 회원·비회원 신원이 있으므로 일반 실패다.
 */
export function isSessionLost(error: unknown): boolean {
  return (
    isApiError(error) &&
    error.status === 401 &&
    useAuthStore.getState().accessToken === null &&
    useGuestSessionStore.getState().accessToken === null
  )
}

/**
 * 로그인 창을 연다 — 로그인 뒤 `returnTo`(방 주소·채팅 화면)로 돌아온다.
 *
 * @param entry 방문 분석의 진입점 — 없으면 같이보기
 */
export function promptCowatchLogin(
  returnTo: string,
  entry?: LoginEntryPoint,
): void {
  saveLoginReturn(returnTo)
  useAuthModalStore.getState().open({ context: 'cowatch', entry })
}

/**
 * 로그인하고 그 방으로 돌아오면 클릭 없이 한 번 참여하는 로그인 — 확장 띠 「로그인」(방 주소 `login=1`), 웹 채팅
 * 화면의 「로그인」, 방 모달·채팅 화면에서 누른 헤더 「로그인」이 쓴다. 같은 탭 일회용 자동 참여 표시를 남기고 로그인 창을 연다 — 창이 로그인 없이 닫히면 창이
 * 복귀 기록과 함께 지운다(`auth-modal-store`). 확장으로 넘길지 채팅으로 참여할지는 돌아올 주소가 정한다.
 */
export function promptCowatchLoginToJoin(
  roomId: string,
  returnTo: string,
  entry?: LoginEntryPoint,
): void {
  saveAutoJoinIntent(roomId)
  promptCowatchLogin(returnTo, entry)
}

/**
 * 같이보기 참여 동작 — 로비 카드·방 모달·확장 복귀 화면이 모두 이 한 훅을 부른다.
 *
 * 순서: 세션 확정 → 신원(회원, 아니면 비회원 쿠키로 비회원) → (신원이 없으면) 방 주소 모달의 나이 질문으로
 * → (비번방인데 비밀번호가 없으면) 방 주소 모달로 → 확장 확인 결과 → 입장 요청 → 넘김. 클릭부터 끝날
 * 때까지 진행 중이라 부른 쪽 버튼을 막는다. 확장을 쓸 수 없는 환경(확인 결과 `unsupported`)이거나 채팅으로만
 * 참여하면(`chatOnly`) 넘김 대신 채팅 화면으로 간다(SPEC-FDH-344-chat-web).
 *
 * 입장 뒤 처리는 `mutate` 호출 쪽 콜백에 둔다. 부른 화면이 응답 전에 닫히면 콜백이 불리지 않아
 * 넘김·이동이 없다 — 닫은 화면이 뒤늦게 확장을 여는 일이 없어야 한다.
 *
 * @param awaitProbe 그 화면이 뜰 때 시작한 확장 확인의 결과(진행 중이면 기다린다)
 * @param onModalResult 방 모달이 결과를 그리는 자리 — 모달에서만 준다
 */
export function useRoomJoin(
  awaitProbe: () => Promise<ProbeResult>,
  onModalResult?: (result: ModalJoinResult) => void,
) {
  const navigate = useNavigate()
  const router = useRouter()
  const queryClient = useQueryClient()
  const search = useRouterState({ select: (state) => state.location.search })
  const [isPending, setIsPending] = useState(false)
  const inFlight = useRef(false)
  const isMounted = useRef(true)
  // 비밀번호는 mutation 변수에 싣지 않는다 — 변수는 mutation 캐시에 남아(개발 도구에 평문으로 보인다)
  // 시도마다 쌓인다. 호출 직전에 이 자리에 두고 요청이 끝나면 비운다.
  const joinCode = useRef<string | undefined>(undefined)
  const { mutate } = useMutation({
    mutationFn: ({ roomId }: { roomId: string }) =>
      joinRoom(roomId, joinCode.current),
    gcTime: 0,
    onSettled: () => {
      joinCode.current = undefined
    },
  })

  useEffect(() => {
    isMounted.current = true
    return () => {
      isMounted.current = false
    }
  }, [])

  const join = useCallback(
    (target: JoinTarget, from: JoinFrom, options: JoinOptions = {}) => {
      const chatOnly = options.chatOnly === true
      if (inFlight.current) return
      inFlight.current = true
      setIsPending(true)
      const finish = () => {
        inFlight.current = false
        if (isMounted.current) setIsPending(false)
      }

      const joinFrom = joinSourceOf(router.state.location)
      // 로비 밖(메인 블록·확장 복귀 화면)에서 부르면 실을 로비 조건이 없다 — 부른 화면의 search를 옮겨
      // 싣지 않는다.
      const lobbySearch = from === 'external' ? {} : pickLobbySearch(search)
      const fromLobbyState = {
        ...(from === 'lobby' ? { cowatchFromLobby: true as const } : {}),
        // 모달에서 나이 질문·비밀번호를 지나 참여해도 처음 누른 곳을 참여 경로로 남긴다.
        cowatchJoinFrom: joinFrom,
      }
      /** 방 주소 모달로 옮긴다 — 결과가 있으면 모달이 그 화면으로 연다. */
      const goToRoom = (
        cowatchJoin?: Omit<NonNullable<HistoryState['cowatchJoin']>, 'roomId'>,
      ) => {
        void navigate({
          to: '/cowatch/rooms/$roomId',
          params: { roomId: target.roomId },
          // 채팅으로만 참여하던 것이면 방 모달도 채팅 참여로 연다(나이 질문·비밀번호를 지나 채팅 화면으로).
          search: chatOnly
            ? { ...lobbySearch, chatOnly: 1 as const }
            : lobbySearch,
          state: {
            ...fromLobbyState,
            ...(cowatchJoin === undefined
              ? {}
              : { cowatchJoin: { roomId: target.roomId, ...cowatchJoin } }),
          },
          resetScroll: false,
        })
      }

      void (async () => {
        if (!useAuthStore.getState().isSessionResolved) {
          await ensureBootSession(true)
        }
        if (!isMounted.current) return finish()
        const identity = await ensureCowatchIdentity()
        if (!isMounted.current) return finish()
        if (identity !== 'member' && identity !== 'guest') {
          // 비회원 쿠키가 없다 — 방 모달이 「만 14세 이상인가요?」를 묻는다. 모달 안에서 부른
          // 참여면 모달이 이미 그 화면으로 바뀌었다.
          if (from !== 'modal') goToRoom()
          return finish()
        }

        const isPrivate = target.visibility === 'PRIVATE'
        if (isPrivate && target.joinCode === undefined) {
          goToRoom()
          return finish()
        }
        if (isPrivate && !isValidJoinCode(target.joinCode ?? '')) {
          onModalResult?.({ kind: 'invalidCode' })
          return finish()
        }

        const provider = roomOtt(target.provider)
        const probe = chatOnly
          ? 'unsupported'
          : probeForRoom(await awaitProbe(), provider)
        if (!isMounted.current) return finish()
        const isChatJoin = probe === 'unsupported'
        if (!isChatJoin && probe !== 'ready') {
          void navigate(
            installRoute(
              { roomId: target.roomId },
              installReasonFor(probe),
              provider,
            ),
          )
          return finish()
        }

        joinCode.current = isPrivate ? target.joinCode : undefined
        mutate(
          { roomId: target.roomId },
          {
            onSuccess: (snapshot) => {
              finish()
              queryClient.setQueryData(
                roomQueryOptions(target.roomId).queryKey,
                snapshot,
              )
              track('cowatch_room_join', {
                cowatch_title_id: snapshot.anime.cowatchTitleId,
                anime_id: snapshot.anime.animeId ?? undefined,
                visibility:
                  snapshot.visibility === 'PRIVATE' ? 'private' : 'public',
                join_from: joinFrom,
                is_host: snapshot.me?.isHost ?? false,
                participant: identity,
                join_mode: joinModeOf(isChatJoin, chatOnly),
                link_provider: gaLinkProvider(roomOtt(snapshot.provider)),
              })
              if (isChatJoin) {
                void navigate({
                  to: '/cowatch/rooms/$roomId/chat',
                  params: { roomId: target.roomId },
                  // 확장을 쓸 수 있는 환경에서 고른 채팅 참여 — 채팅 화면이 방 모달로 돌려보내지 않는다.
                  search: chatOnly ? { chatOnly: 1 as const } : {},
                })
                return
              }
              const ottUrl = snapshot.sync?.ott?.url ?? null
              const outcome = handOffRoom(target.roomId, ottUrl, {
                skipActivation: options.sendWithoutActivation === true,
              })
              if (onModalResult !== undefined && from === 'modal') {
                onModalResult({ kind: outcome, ottUrl })
                return
              }
              goToRoom({ outcome, ottUrl })
            },
            onError: (error) => {
              finish()
              const errorType = isApiError(error)
                ? error.type
                : UNKNOWN_ERROR_TYPE
              if (isSessionLost(error)) {
                // 재발급까지 실패해 신원이 비었다 — 방 모달이 나이 질문을 띄운다(모달 안이면 이미 바뀌었다).
                if (from !== 'modal') goToRoom()
                return
              }
              if (errorType === ERROR_TYPES.roomEnded) {
                // 모달에서 난 거절이면 끝난 방 주소를 기록에서 지운다 — 뒤로 가면 다시 끝난 방으로 온다.
                void navigate({
                  ...endedRoute(target.roomId),
                  replace: from === 'modal',
                })
                return
              }
              if (onModalResult !== undefined && from === 'modal') {
                onModalResult({
                  kind: 'rejected',
                  errorType,
                  retryAfterMs: isApiError(error)
                    ? error.problem.retryAfterMs
                    : undefined,
                })
                return
              }
              goToRoom({ outcome: 'rejected', ottUrl: null, errorType })
            },
          },
        )
      })()
    },
    [awaitProbe, mutate, navigate, onModalResult, queryClient, search],
  )

  return { join, isPending }
}

/**
 * 참여를 부른 화면 — 방문 분석의 참여 경로. 방 주소 모달에서의 참여는 모달로 넘겨 준 화면이 남긴 표시를 따른다 —
 * 로비에서 연 비번방 모달, 메인·설치 안내에서 누른 처음 온 비회원의 나이 질문은 주소가 방 주소여도 그 화면의 참여다.
 * 표시 없이 온 방 주소(공유 링크·새로고침)만 `room_link`다.
 */
function joinSourceOf(location: {
  pathname: string
  state: HistoryState
}): CowatchJoinSource {
  const { pathname } = location
  if (pathname === '/') return 'home'
  if (pathname === '/cowatch') return 'lobby'
  if (pathname === '/cowatch/install') return 'install'
  if (pathname === '/cowatch/ended') return 'ended'
  if (location.state.cowatchJoinFrom !== undefined) {
    return location.state.cowatchJoinFrom
  }
  return location.state.cowatchFromLobby === true ? 'lobby' : 'room_link'
}

/** 참여 방식 — 확장으로 넘김, 아니면 채팅 화면(확장을 쓸 수 없는 환경 · 「채팅방만 이용하기」). */
function joinModeOf(isChatJoin: boolean, chatOnly: boolean): CowatchJoinMode {
  if (!isChatJoin) return 'extension'
  return chatOnly ? 'chat_only' : 'chat_web'
}
