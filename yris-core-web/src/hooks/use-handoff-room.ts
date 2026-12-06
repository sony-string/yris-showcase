import { useQuery } from '@tanstack/react-query'
import { roomQueryOptions } from '@/api/cowatch-rooms'
import { isApiError } from '@/lib/api-client'
import { useCowatchIdentity } from '@/hooks/use-cowatch-identity'
import type { RoomSnapshot } from '@/schemas/cowatch'

/**
 * `none` 대상 칸 없음(방 대상 아님·회원도 비회원도 아님) · `loading` 받는 중(세션 확정 대기 포함) ·
 * `ready` 진행 중인 방 · `gone` 끝났거나 없는 방 · `failed` 그 밖의 실패(5xx·네트워크·응답 모양·모르는 상태)
 */
export type HandoffRoomState = 'none' | 'loading' | 'ready' | 'gone' | 'failed'

export interface HandoffRoom {
  state: HandoffRoomState
  /** 마지막으로 받은 방 — `ready`와 끝난 방(`gone`)일 때만 있다. */
  snapshot: RoomSnapshot | null
  retry: () => void
}

/**
 * 설치 안내 셋의 대상 방 — 방 카드 칸의 상태와 스냅샷.
 *
 * 방 단건은 회원·비회원 토큰이 있어야 받을 수 있다. 세션이 미확정이면 확정을 기다렸다 받고, 신원이 없으면
 * 받지 않는다.
 * 화면이 뜰 때와 이 화면에서 로그인할 때마다 새로 받고, 받기 전의 캐시는 쓰지 않는다 — 입장이
 * 「끝난 방」으로 거절된 직후처럼 캐시가 진행 중이라고 말하는 때가 있다. 설치 확인 때의
 * 방확인(`useInstallFlow`)도 같은 캐시를 다시 받으므로, 그 결과가 이 칸에 그대로 보인다.
 *
 * @param roomId 대상 방 ID, 방 대상이 아니면 null
 */
export function useHandoffRoom(roomId: string | null): HandoffRoom {
  const identity = useCowatchIdentity()
  const isSessionResolved = identity !== 'checking'
  const isSignedIn = identity === 'member' || identity === 'guest'
  const query = useQuery({
    ...roomQueryOptions(roomId ?? ''),
    enabled: roomId !== null && isSessionResolved && isSignedIn,
    refetchOnMount: 'always',
    // 마운트 뒤 켜질 때(이 화면에서 로그인)도 캐시가 새것이라며 건너뛰지 않게 한다 — 건너뛰면
    // 마운트 뒤 받은 적이 없어 칸이 받는 중에서 멈춘다.
    staleTime: 0,
  })
  const state = roomStateOf(roomId, isSessionResolved, isSignedIn, query)
  const hasSnapshot = state === 'ready' || state === 'gone'

  return {
    state,
    snapshot: hasSnapshot ? (query.data ?? null) : null,
    retry: () => void query.refetch(),
  }
}

function roomStateOf(
  roomId: string | null,
  isSessionResolved: boolean,
  isSignedIn: boolean,
  query: {
    isError: boolean
    isFetching: boolean
    isFetchedAfterMount: boolean
    error: unknown
    data: RoomSnapshot | undefined
  },
): HandoffRoomState {
  if (roomId === null) return 'none'
  if (!isSessionResolved) return 'loading'
  if (!isSignedIn) return 'none'
  if (!query.isFetchedAfterMount) return 'loading'
  if (query.isError) {
    if (isApiError(query.error) && query.error.status === 404) return 'gone'
    // 「다시 시도」로 다시 받는 동안은 받는 중으로 보인다.
    return query.isFetching ? 'loading' : 'failed'
  }
  if (query.data === undefined) return 'loading'
  if (query.data.status === 'LIVE') return 'ready'
  return query.data.status === 'ENDED' ? 'gone' : 'failed'
}
