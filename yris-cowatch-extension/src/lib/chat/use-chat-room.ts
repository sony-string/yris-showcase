import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
} from 'react'
import { useTranslation } from 'react-i18next'
import { useAccount } from '@/hooks/use-account'
import { apiFetch } from '@/lib/api-fetch'
import { ChatCodec, type ChatMessage } from '@/lib/chat/chat-codec'
import {
  createChatStore,
  type Rejection,
  type Row,
} from '@/lib/chat/chat-store'
import { createPlaybackNotices } from '@/lib/chat/playback-notice'
import { useRoomState } from '@/lib/room/room-state'
import { useRealtime, useRoomConnection } from '@/realtime/react'
import { newRequestId } from '@/realtime/request-id'
import { useOpenRoomsStore, type OpenRoom } from '@/stores/open-rooms-store'
import { episodeLabel, type EpisodeRef } from '@/sync/bar/format'
import { parseSyncBroadcast } from '@/sync/engine/schemas'

/**
 * 채팅 화면과 ext-connection을 잇는다(SPEC-FDH-237-chat-ui §2 · §6).
 *
 * 방 연결 값이 `ready`가 아니면 구독 중으로 보고 실시간을 모아 두며, `ready`가 되면 최근 50개를 받아
 * 합친 뒤 대기분을 한 번 보낸다. 1초 타이머 하나가 실패 표시·재전송을 맡는다.
 *
 * 개인 오류 큐의 거부는 입력창이 그린다 — 검증 거부는 사유, 도배 거부(`chat-rate-limited`)는 되돌릴
 * 원문과 함께 `onProblem`으로 알린다(SPEC-FDH-238-flood-ui §2).
 */

export type ChatProblem =
  | { kind: 'rejected'; reason: Rejection }
  | { kind: 'rate-limited'; restoreText: string | null }

const RETRY_MS = 3_000

const isMessage = (m: ChatMessage | null): m is ChatMessage => m !== null

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}

/** 스냅샷(계약 4-1)의 한 사람 칸에서 닉네임. */
function nicknameOf(person: unknown, uid: string): string | null {
  return isRecord(person) &&
    person.userId === uid &&
    typeof person.nickname === 'string'
    ? person.nickname
    : null
}

/** 확정 전 내 행의 닉네임 — 참여자 목록, 방장 칸, 내 확정 메시지 순(§2 「표시」). */
function myNickname(
  room: OpenRoom | undefined,
  uid: string | null,
  rows: Row[],
): string | null {
  if (!uid) return null
  const snapshot: Record<string, unknown> = room?.snapshot ?? {}
  const members = Array.isArray(snapshot.members) ? snapshot.members : []
  for (const member of members) {
    const found = nicknameOf(member, uid)
    if (found) return found
  }
  const host = nicknameOf(snapshot.host, uid)
  if (host) return host
  for (const row of [...rows].reverse())
    if (
      row.kind === 'message' &&
      'userId' in row.message &&
      row.message.userId === uid &&
      row.message.nickname
    )
      return row.message.nickname
  return null
}

/** 회차 줄 글자 — 같은 시즌이면 화만(웹 `changedEpisodeText`와 같다). */
function changedEpisodeText(
  next: EpisodeRef,
  previous: EpisodeRef,
  t: (key: string, values: Record<string, string>) => string,
): string {
  const { key, values } = episodeLabel(
    next.season === previous.season
      ? { season: null, episode: next.episode }
      : next,
  )
  return t(`cowatch.sync.${key}`, values)
}

export function useChatRoom(roomId: string, reportedLog?: Set<string>) {
  const realtime = useRealtime()
  const { t } = useTranslation()
  const connection = useRoomConnection(roomId)
  const { uid } = useAccount()
  const room = useOpenRoomsStore((state) =>
    state.rooms.find((r) => r.roomId === roomId),
  )
  const [store] = useState(() =>
    createChatStore({ myUserId: uid, newRequestId, reportedLog }),
  )
  const snapshot = useSyncExternalStore(store.subscribe, store.snapshot)
  const problemListeners = useRef(new Set<(problem: ChatProblem) => void>())
  const emitProblem = useCallback(
    (problem: ChatProblem) =>
      problemListeners.current.forEach((cb) => cb(problem)),
    [],
  )

  const flush = useCallback(() => {
    for (const { requestId, text } of store.due(Date.now()).resend)
      realtime.send(roomId, 'chat', { text }, requestId)
  }, [realtime, roomId, store])

  useEffect(() => {
    const offs = [
      realtime.onMessage(roomId, 'chat', (body) => {
        if (Array.isArray(body))
          store.applyRealtime(body.map(ChatCodec.fromWire).filter(isMessage))
      }),
      realtime.onMessage(roomId, 'room', (envelope) =>
        store.applyRoomEvent(envelope),
      ),
      realtime.onError(roomId, 'chat', (problem) => {
        if (problem.type === 'chat-rate-limited') {
          const requestId =
            typeof problem.requestId === 'string' ? problem.requestId : null
          emitProblem({
            kind: 'rate-limited',
            restoreText: store.applyRateLimited(requestId).restoreText,
          })
          return
        }
        const rejected = store.applyError(problem)
        if (rejected) emitProblem({ kind: 'rejected', reason: rejected })
      }),
    ]
    const timer = setInterval(flush, 1000)
    return () => {
      offs.forEach((off) => off())
      clearInterval(timer)
    }
  }, [realtime, roomId, store, flush, emitProblem])

  useEffect(() => {
    if (connection !== 'ready') {
      store.beginSubscribe()
      return
    }
    let stopped = false
    let retry: ReturnType<typeof setTimeout> | undefined
    const load = async () => {
      try {
        const response = await apiFetch(
          'cowatch',
          `/v1/rooms/${encodeURIComponent(roomId)}/messages`,
        )
        if (stopped) return
        if (response.ok) {
          const body: unknown = await response.json()
          if (stopped) return
          const items =
            isRecord(body) && Array.isArray(body.messages) ? body.messages : []
          store.applyRecent(items.map(ChatCodec.fromRest).filter(isMessage))
          store.setConnected(true)
          flush()
          return
        }
        // 4xx(끝난 방·내보내짐)는 ext-room이 그린다 — 다시 묻지 않는다.
        if (response.status < 500) return
      } catch (error) {
        console.warn('[chat] 최근 메시지를 받지 못했습니다', error)
      }
      if (!stopped) retry = setTimeout(() => void load(), RETRY_MS)
    }
    void load()
    return () => {
      stopped = true
      clearTimeout(retry)
    }
  }, [connection, roomId, store, flush])

  // 방장과 내가 방장인지는 ext-room 방 상태(SPEC-FDH-234-ext-room §3.3 `hostUserId`·`amHost`)를 읽는다.
  const roomState = useRoomState(roomId)
  const amHost = roomState?.amHost === true
  const ended = snapshot.ended || room?.closed === 'ended'

  // 방장 재생 조작 알림 줄(SPEC-FDH-376 §2) — 방장 본인·연결 전·끝난 방은 듣지 않는다. 연결이 다시 붙으면
  // 새로 만들어 첫 방송을 기준으로 삼는다. 떼면 기다리던 줄을 버린다.
  const live = connection === 'ready' && !amHost && !ended
  useEffect(() => {
    if (!live) return
    let previous: EpisodeRef | null = null
    let latest: EpisodeRef | null = null
    const notices = createPlaybackNotices((line) => {
      if (line.line !== 'episode-changed') {
        store.pushPlayback(line)
      } else if (previous && latest) {
        store.pushEpisodeChanged(changedEpisodeText(latest, previous, t))
      }
    })
    const off = realtime.onMessage(roomId, 'sync', (body) => {
      const state = parseSyncBroadcast(body)
      if (!state) return
      previous = latest
      latest = state.episode
      notices.broadcast(state)
    })
    return () => {
      off()
      notices.reset()
    }
  }, [live, realtime, roomId, store, t])

  /** 사전 판정에 걸리면 그 사유, 보냈으면 null. */
  const send = useCallback(
    (text: string): Rejection | null => {
      const result = store.send(text, Date.now())
      if ('rejected' in result) return result.rejected
      realtime.send(roomId, 'chat', { text }, result.requestId)
      return null
    },
    [realtime, roomId, store],
  )

  const onProblem = useCallback((listener: (problem: ChatProblem) => void) => {
    const listeners = problemListeners.current
    listeners.add(listener)
    return () => void listeners.delete(listener)
  }, [])

  const nickname = useMemo(
    () => myNickname(room, uid, snapshot.rows),
    [room, uid, snapshot.rows],
  )

  return {
    store,
    ...snapshot,
    myUserId: uid,
    send,
    onProblem,
    myNickname: nickname,
    isHost: amHost,
    hostUserId: roomState?.hostUserId ?? null,
    viewerCount: room?.viewerCount ?? null,
    ended,
  }
}
