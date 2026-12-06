import type { apiFetch as apiFetchFn } from '@/lib/cowatch/api-fetch'
import type {
  Off,
  RealtimeConnection,
  StatusView,
} from '@/lib/cowatch/realtime/types'
import {
  parseSyncBroadcast,
  parseSyncPosition,
  parseSyncStateFull,
  type SyncPosition,
  type SyncStateFull,
} from '@/lib/cowatch/sync/schemas'
import {
  createSyncStore,
  type FullFields,
  type ReceivedState,
  type StoreOutcome,
} from '@/lib/cowatch/sync/sync-store'
import type { Ms } from '@/lib/cowatch/sync/types'
import {
  createPlaybackNotices,
  type PlaybackLine,
} from '@/lib/cowatch/chat/playback-notice'

/**
 * 채팅 화면의 동기화 상태 받기(SPEC-FDH-344-chat-web §2 「동기화 상태 받기」 · §3.3).
 *
 * 복사한 동기화 상태 저장소(`createSyncStore`)를 감싸 화면이 구독할 수 있게 하고, 확장 싱크 엔진이 하던 두 가지를
 * 여기서 한다 — 방장 보고 표시(`noteHostSignals` 복사 — 줄 6 「새 방장 연결 중…」·줄 7 「방장 신호 없음」)와
 * 회차 바뀜 알림. 웹 채팅 참여자는 영상을 맞추지 않으므로 엔진의 나머지(맞춤·보고)는 없다.
 */

export type EpisodeRef = SyncPosition['episode']

/** 재생 카드가 그리는 받은 상태 — 바뀔 때마다 새 객체다. */
export interface SyncFeedState {
  position: SyncPosition | null
  full: FullFields | null
  /** 새 방장의 보고를 기다림(줄 6). */
  awaitingNewHost: boolean
  /** 방장이 재생 위치를 보내지 않음(줄 7). */
  silenced: boolean
  /**
   * 연결이 끊긴 순간(단조 시각) — 끊긴 동안 카드가 이 순간의 위치에 멈춘다. 다시 연결 중 · 멈춤 · 「다시 연결」로
   * 상태가 바뀌어도 처음 끊긴 순간이고, 연결되면 `null`이다.
   */
  lostAtMs: Ms | null
}

type EpisodeListener = (next: EpisodeRef, previous: EpisodeRef) => void

export interface SyncFeed {
  getState(): SyncFeedState
  subscribe(listener: () => void): Off
  /** 방 재생 위치(ms) — 받은 위치에 받은 순간부터 잰 경과만 더한다. 상태가 없으면 `null`. */
  referenceMs(now: Ms): number | null
  /** 받은 상태의 회차가 앞 상태와 다를 때. 화면을 연 뒤 처음 받은 상태로는 부르지 않는다. */
  onEpisodeChange(listener: EpisodeListener): Off
  accept(received: ReceivedState, receivedAtMs: Ms): StoreOutcome
  /** 연결 상태가 바뀔 때 — `sinceMs`는 그 상태가 된 단조 시각이다. */
  noteConnection(connected: boolean, sinceMs: Ms): void
}

const INITIAL: SyncFeedState = {
  position: null,
  full: null,
  awaitingNewHost: false,
  silenced: false,
  lostAtMs: null,
}

/** 확장 `sync-engine.ts` `noteHostSignals` — 더 큰 버전이거나 빈 칸을 채운 전체 상태마다. */
function hostSignals(
  state: SyncStateFull,
  previous: Pick<SyncFeedState, 'awaitingNewHost' | 'silenced'>,
) {
  if (state.hostReporting) return { awaitingNewHost: false, silenced: false }
  const { cause, reportSeq } = state
  return {
    awaitingNewHost:
      previous.awaitingNewHost ||
      cause === 'host-changed' ||
      (reportSeq === null && cause !== null && cause !== 'silence'),
    silenced: previous.silenced || cause === 'silence' || reportSeq !== null,
  }
}

export function createSyncFeed(): SyncFeed {
  const store = createSyncStore()
  let state = INITIAL
  /** 채택한 위치의 받은 시각 — 이보다 이른 시각으로 물어도 위치를 되감지 않는다. */
  let baseAtMs: Ms = 0
  const listeners = new Set<() => void>()
  const episodeListeners = new Set<EpisodeListener>()

  return {
    getState: () => state,
    subscribe(listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    referenceMs: (now) => store.referenceMs(Math.max(now, baseAtMs)),
    onEpisodeChange(listener) {
      episodeListeners.add(listener)
      return () => episodeListeners.delete(listener)
    },
    accept(received, receivedAtMs) {
      const previous = store.position
      const outcome = store.accept(received, receivedAtMs)
      if (outcome === 'stale' || outcome === 'same') return outcome
      if (outcome === 'newer') baseAtMs = receivedAtMs
      const signals =
        received.kind === 'full' ? hostSignals(received.state, state) : state
      state = {
        ...state,
        position: store.position,
        full: store.full,
        awaitingNewHost: signals.awaitingNewHost,
        silenced: signals.silenced,
      }
      listeners.forEach((listener) => listener())
      const next = store.position
      if (
        outcome === 'newer' &&
        previous !== null &&
        next !== null &&
        next.episode.cowatchEpisodeId !== previous.episode.cowatchEpisodeId
      ) {
        episodeListeners.forEach((listener) =>
          listener(next.episode, previous.episode),
        )
      }
      return outcome
    },
    noteConnection(connected, sinceMs) {
      const lostAtMs = connected ? null : (state.lostAtMs ?? sinceMs)
      if (lostAtMs === state.lostAtMs) return
      state = { ...state, lostAtMs }
      listeners.forEach((listener) => listener())
    },
  }
}

interface ReceptionDeps {
  connection: Pick<
    RealtimeConnection,
    'onRoomSnapshot' | 'onMessage' | 'getStatus' | 'subscribeStatus'
  >
  roomId: string
  feed: SyncFeed
  apiFetch: typeof apiFetchFn
  /** 단조 시각(ms). 기본 `performance.now()` — 복사한 연결과 같은 시계다. */
  clock?: () => Ms
}

/**
 * 방 스냅샷 이벤트(처음 구독·다시 연결)마다 위치 상태를 넣고 `GET …/sync`를 한 번 불러 전체 상태도 넣는다 —
 * 다시 받은 스냅샷(`requested`)은 새 버전일 때만 부른다(확장 싱크 엔진과 같다, ARCH-FDH-233 SD-17). 응답이
 * 200이 아니거나 실패하면 다시 부르지 않고 다음 방송을 기다린다. `sync.state` 방송은 전체 상태로 넣는다. 연결
 * 상태도 따라가 끊긴 순간을 적는다.
 */
export function startSyncReception({
  connection,
  roomId,
  feed,
  apiFetch,
  clock = () => performance.now(),
}: ReceptionDeps): Off {
  let stopped = false

  async function fetchFull(): Promise<void> {
    try {
      const response = await apiFetch(
        'cowatch',
        `/v1/rooms/${encodeURIComponent(roomId)}/sync`,
      )
      if (stopped || !response.ok) return
      const full = parseSyncStateFull(await response.json())
      if (!stopped && full !== null) {
        feed.accept({ kind: 'full', state: full }, clock())
      }
    } catch {
      // 다음 방송을 기다린다.
    }
  }

  const offSnapshot = connection.onRoomSnapshot(roomId, (event) => {
    const position = event.sync === null ? null : parseSyncPosition(event.sync)
    const outcome =
      position === null
        ? null
        : feed.accept({ kind: 'position', state: position }, event.receivedAtMs)
    if (event.reason !== 'requested' || outcome === 'newer') void fetchFull()
  })
  const offBroadcast = connection.onMessage(roomId, 'sync', (body) => {
    const full = parseSyncBroadcast(body)
    if (full !== null) feed.accept({ kind: 'full', state: full }, clock())
  })
  const noteStatus = ({ status, since }: StatusView) =>
    feed.noteConnection(status === 'connected', since)
  noteStatus(connection.getStatus())
  const offStatus = connection.subscribeStatus(noteStatus)

  return () => {
    stopped = true
    offSnapshot()
    offBroadcast()
    offStatus()
  }
}

/**
 * 방장 재생 조작 알림 줄(SPEC-FDH-376 §2 「알림 줄 만들기」) — `sync.state` 방송만 넘긴다. 연결이 끊기면 기다리던 줄을
 * 버리고 기준을 지워, 다시 이어진 뒤 처음 받은 방송이 기준이 된다. 방장 본인·끝난 방이면 부르는 쪽이 걷는다.
 */
export function startPlaybackNoticeFeed(
  connection: Pick<RealtimeConnection, 'onMessage' | 'subscribeStatus'>,
  roomId: string,
  onLine: (line: PlaybackLine) => void,
): Off {
  const notices = createPlaybackNotices(onLine)
  const offBroadcast = connection.onMessage(roomId, 'sync', (body) => {
    const full = parseSyncBroadcast(body)
    if (full !== null) notices.broadcast(full)
  })
  const offStatus = connection.subscribeStatus(({ status }) => {
    if (status !== 'connected') notices.reset()
  })
  return () => {
    offBroadcast()
    offStatus()
    notices.reset()
  }
}
