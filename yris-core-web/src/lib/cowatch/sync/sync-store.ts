import type { SyncPosition, SyncStateFull } from '@/lib/cowatch/sync/schemas'
import type { Ms } from '@/lib/cowatch/sync/types'

/**
 * 방 하나의 받은 상태(SPEC-FDH-233-sync-engine §5 store · §2 「상태 받기」, SD-17).
 *
 * 위치 칸(회차·`playing`·위치·`ott`·버전)과 전체 칸(재생 상태·완료·종료 회차·방장 보고 칸)을 따로
 * 둔다. 위치 상태(스냅샷 `sync` 여섯 칸)는 위치 칸만, 전체 상태(방송·조회 응답)는 둘 다 준다. 큰
 * 버전을 따르고, 같은 버전이면 기준을 바꾸지 않으며 전체 칸이 비어 있을 때만 그 칸을 채운다. 더 큰
 * 버전의 위치 상태는 전체 칸을 비운다(같은 버전 이상의 전체 상태가 올 때까지). 시각은 모두 받은 순간의
 * 단조 ms이고 PC 시계·`referenceAt`·봉투 `at`은 쓰지 않는다(LD-6·LD-10).
 */

/**
 * 받은 상태가 가진 것보다 큰 버전인지(`newer`), 같은 버전으로 비어 있던 전체 칸을 채웠는지(`filled`),
 * 같은 버전이라 바뀐 것이 없는지(`same`), 낡은 버전인지(`stale`).
 */
export type StoreOutcome = 'newer' | 'filled' | 'same' | 'stale'

/** 받은 상태 하나 — 위치 상태(스냅샷 `sync`)인지 전체 상태(방송·조회 응답)인지. */
export type ReceivedState =
  | { kind: 'position'; state: SyncPosition }
  | { kind: 'full'; state: SyncStateFull }

/** 전체 상태에만 있는 칸 중 store가 두는 것(§5 store 전체 칸). */
export type FullFields = Pick<
  SyncStateFull,
  | 'status'
  | 'completed'
  | 'finalEpisode'
  | 'changeVersion'
  | 'reportSeq'
  | 'reportIntervalMs'
  | 'hostReporting'
  | 'hostGraceMs'
  | 'cause'
>

export interface SyncStore {
  /** 채택한 버전의 위치 칸. 첫 상태를 받기 전에는 `null`. */
  readonly position: SyncPosition | null
  /** 전체 칸. 비어 있으면(입장 뒤·더 큰 버전의 위치 상태 뒤 전체 상태 전) `null`. */
  readonly full: FullFields | null
  /** 받은 순간 `receivedAtMs`와 함께 넣는다. */
  accept(received: ReceivedState, receivedAtMs: Ms): StoreOutcome
  /** `ref(now)` = `basePositionMs` + (`playing`이면 now − `baseAtMs`). 상태가 없으면 `null`. */
  referenceMs(now: Ms): number | null
}

export function createSyncStore(): SyncStore {
  let position: SyncPosition | null = null
  let full: FullFields | null = null
  let basePositionMs = 0
  let baseAtMs: Ms = 0

  function referenceMs(now: Ms): number | null {
    if (position === null) return null
    const flowed = position.playing ? now - baseAtMs : 0
    return basePositionMs + flowed
  }

  function accept(received: ReceivedState, receivedAtMs: Ms): StoreOutcome {
    const next = received.state
    const nextFull = received.kind === 'full' ? received.state : null
    if (position !== null && next.syncVersion < position.syncVersion) {
      return 'stale'
    }
    if (position !== null && next.syncVersion === position.syncVersion) {
      // 같은 버전은 처음 받은 기준대로 흐른다 — 기준을 바꾸지 않고 빈 전체 칸만 채운다.
      if (full !== null || nextFull === null) return 'same'
      full = fullFieldsOf(nextFull)
      return 'filled'
    }
    position = positionOf(next)
    basePositionMs = next.positionMs
    baseAtMs = receivedAtMs
    full = nextFull === null ? null : fullFieldsOf(nextFull)
    return 'newer'
  }

  return {
    get position() {
      return position
    },
    get full() {
      return full
    },
    accept,
    referenceMs,
  }
}

/** 위치 칸 여섯만 — 전체 상태에서 받아도 store에는 위치 칸만 둔다. */
function positionOf(state: SyncPosition): SyncPosition {
  return {
    episode: state.episode,
    playing: state.playing,
    positionMs: state.positionMs,
    referenceAt: state.referenceAt,
    syncVersion: state.syncVersion,
    ott: state.ott,
  }
}

function fullFieldsOf(state: SyncStateFull): FullFields {
  return {
    status: state.status,
    completed: state.completed,
    finalEpisode: state.finalEpisode,
    changeVersion: state.changeVersion,
    reportSeq: state.reportSeq,
    reportIntervalMs: state.reportIntervalMs,
    hostReporting: state.hostReporting,
    hostGraceMs: state.hostGraceMs,
    cause: state.cause,
  }
}
