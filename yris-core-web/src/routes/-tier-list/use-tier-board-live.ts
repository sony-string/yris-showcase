import { useEffect, useEffectEvent, useMemo, useReducer, useRef } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { tierBoardKey } from '@/api/tier-list'
import { useVisitorId } from '@/lib/visitor-id'
import type {
  Lane,
  TierBoardEvent,
  TierBoardSnapshot,
  TierChatEvent,
  TierCommentEvent,
  TierMoveRejection,
} from '@/schemas/tier-list'
import { buildLanes, mergePositions } from './tier-board-state'
import {
  dragMarksByItem,
  initialLiveState,
  liveReducer,
  nextExpiryAt,
  type LiveStatus,
} from './tier-live'
import { connectTierRealtime, type TierRealtime } from './tier-realtime'

interface TierBoardLiveOptions {
  snapshot: TierBoardSnapshot
  displayName: string | null
  /** 세션이 확정됐는가 — 확정 전에는 표시 이름이 바뀔 수 있어 연결을 미룬다. */
  isReady: boolean
  /** 댓글·답글 이벤트 — 댓글 영역(SPEC-FDH-392-social-web)이 받는다. */
  onComment: (event: TierCommentEvent) => void
  /** 채팅 한 줄. */
  onChat: (event: TierChatEvent) => void
  /** 서버가 거절한 채팅의 슬러그. */
  onChatRejected: (type: string) => void
}

/**
 * 티어표 화면의 실시간 쪽 끝(SPEC-FDH-392-board-web §2 「실시간 반영」·「드래그 이동」).
 *
 * 연결을 열고 이벤트를 상태에 반영하며, 그리는 줄(확인한 배치 + 대기 배치)을 낸다. 스냅샷을 다시 받아야 할 때
 * (연결·epoch 변경·대기 초과)는 조회 캐시를 무효로 한다. 제목 이벤트는 스냅샷 캐시를 고친다.
 */
export function useTierBoardLive({
  snapshot,
  displayName,
  isReady,
  onComment,
  onChat,
  onChatRejected,
}: TierBoardLiveOptions) {
  const queryClient = useQueryClient()
  const visitorId = useVisitorId()
  const boardId = snapshot.boardId
  const [state, dispatch] = useReducer(liveReducer, snapshot, initialLiveState)
  const transportRef = useRef<TierRealtime | null>(null)

  const handleEvent = useEffectEvent((event: TierBoardEvent) => {
    const at = Date.now()
    if (event.t === 'move') {
      dispatch({ type: 'move', event, at, snapshot })
    } else if (event.t === 'drag') {
      const by = event.by ?? null
      dispatch({ type: 'drag', sid: event.sid, itemId: event.itemId, by, at })
    } else if (event.t === 'viewers') {
      dispatch({ type: 'viewers', count: event.count })
    } else if (event.t === 'title') {
      queryClient.setQueryData<TierBoardSnapshot>(
        tierBoardKey(boardId),
        (current) => current && { ...current, title: event.title },
      )
    } else if (event.t === 'settings') {
      queryClient.setQueryData<TierBoardSnapshot>(
        tierBoardKey(boardId),
        (current) =>
          current && {
            ...current,
            isPrivate: event.isPrivate,
            isLocked: event.isLocked,
          },
      )
    } else if (event.t === 'chat') {
      onChat(event)
    } else {
      onComment(event)
    }
  })
  const handleStatus = useEffectEvent((status: LiveStatus) =>
    dispatch({ type: 'status', status, snapshot }),
  )
  const handleRejected = useEffectEvent((rejection: TierMoveRejection) => {
    if (rejection.type.startsWith('chat-')) onChatRejected(rejection.type)
    else if (rejection.itemId != null) {
      dispatch({ type: 'rejected', itemId: rejection.itemId, snapshot })
    }
  })

  useEffect(() => {
    if (!isReady) return
    const transport = connectTierRealtime(
      { boardId, visitorId, displayName },
      {
        onEvent: (event) => handleEvent(event),
        onStatus: (status) => handleStatus(status),
        onRejected: (rejection) => handleRejected(rejection),
      },
    )
    transportRef.current = transport
    return () => {
      transport.close()
      transportRef.current = null
    }
  }, [boardId, visitorId, displayName, isReady])

  useEffect(() => {
    if (state.resync === 0) return
    void queryClient.invalidateQueries({
      queryKey: tierBoardKey(boardId),
      exact: true,
    })
  }, [state.resync, boardId, queryClient])

  const expiryAt = nextExpiryAt(state)
  useEffect(() => {
    if (expiryAt === null) return
    const timer = setTimeout(
      () => dispatch({ type: 'expire', at: Date.now() }),
      Math.max(0, expiryAt - Date.now()),
    )
    return () => clearTimeout(timer)
  }, [expiryAt])

  // 조회 캐시가 새 스냅샷을 주면 다음 액션이 합칠 때까지 그리는 값만 미리 합쳐 둔다.
  const positions = useMemo(
    () =>
      state.source === snapshot
        ? state.positions
        : mergePositions(state.positions, state.epoch, snapshot),
    [state.source, state.positions, state.epoch, snapshot],
  )
  const lanes = useMemo(
    () => buildLanes(snapshot.items, positions, state.pending),
    [snapshot.items, positions, state.pending],
  )
  const dragMarks = useMemo(() => dragMarksByItem(state), [state])

  /** 이동 한 번 — 바로 대기 상태로 그리고 보낸다. 보내지 못하면 되돌리고 `false`다. */
  function move(itemId: number, lane: Lane, key: string | null): boolean {
    const transport = transportRef.current
    if (transport === null || state.status !== 'connected') return false
    dispatch({ type: 'sent', itemId, lane, key, at: Date.now(), snapshot })
    const isSent = transport.send({
      kind: 'move',
      body:
        lane === 'U'
          ? { itemId, tier: 'U' }
          : { itemId, tier: lane, key: key ?? '' },
    })
    if (!isSent) dispatch({ type: 'rejected', itemId })
    return isSent
  }

  /** 채팅 한 줄 — 연결돼 있지 않으면 보내지 않고 `false`다. */
  function sendChat(text: string, nonce: string): boolean {
    return (
      transportRef.current?.send({ kind: 'chat', body: { text, nonce } }) ??
      false
    )
  }

  function sendDrag(itemId: number | null): void {
    transportRef.current?.send({ kind: 'drag', body: { itemId } })
  }

  return {
    lanes,
    status: state.status,
    viewerCount: state.viewerCount ?? snapshot.viewerCount,
    lastMove: state.lastMove,
    remoteMove: state.remoteMove,
    slide: state.slide,
    dragMarks,
    move,
    sendChat,
    sendDrag,
  }
}

export type TierBoardLive = ReturnType<typeof useTierBoardLive>
