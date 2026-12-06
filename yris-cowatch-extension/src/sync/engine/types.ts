import type { Provider } from '@/lib/ott/providers'
import type { HostDisplay, RoomState } from '@/lib/room/room-state'
import type {
  Off,
  RoomConnection,
  RoomEntry,
  RoomSnapshotEvent as RealtimeRoomSnapshotEvent,
} from '@/realtime/types'
import type { PanelToTabMessage } from '@/schemas/player-messages'
import type {
  SyncStateFull,
  TabToPanel,
  TitleEpisodes,
} from '@/sync/engine/schemas'

/**
 * 싱크 엔진 계약(SPEC-FDH-233-sync-engine §3.1·§3.3·§3.4·§3.5).
 *
 * 엔진·싱크 바·결선이 함께 기대는 타입이다. 칸 이름과 모양은 SPEC 그대로 두고, 바꿀 때는
 * SPEC을 먼저 고친다. 포트(§3.4)는 FDH-234 SPEC 이름 그대로이고 묶음 이름 `SyncTransport`·
 * `RoomContext`만 이 문서가 붙인다. `PlayerChannel`은 골격 `@/lib/player-channel`의 것을 쓴다.
 * 포트가 주고받는 타입은 제공 슬라이스의 것을 그대로 가져온다 — 연결 값·방 목록·스냅샷 이벤트는
 * ext-connection(`@/realtime/types`), 방 상태는 ext-room(`@/lib/room/room-state`), 탭 명령은
 * ext-player(`@/schemas/player-messages`).
 */

/** 단조 시각(ms). `performance.now()` 축이고 PC 시계·`referenceAt`·봉투 `at`은 쓰지 않는다(LD-6). */
export type Ms = number

// ── 모듈 계약(§3.1) ──

/** `SyncTransport.send`의 결과(ext-connection §3.2). 엔진은 쓰지 않는다(보고는 요청이 아니다). */
export type SyncSendResult = 'sent' | 'not-connected' | 'room-not-ready'

/** 방 하나의 판단. 순수하고 시계는 인자로 받는다. 돌려준 `Cmd`는 결선이 실행한다. */
export interface SyncEngine {
  /** 전체 상태(방송 payload·조회 응답, §3.2). 위치 상태(스냅샷 `sync`)는 `onSnapshot`으로만. */
  applyState(p: SyncStateFull, src: 'broadcast' | 'rest', now: Ms): Cmd[]
  /** `ready` = `PlayerChannel.onReady`. */
  onPlayer(m: TabToPanel | { type: 'ready' }, now: Ms): Cmd[]
  /** 포트 값이 바뀔 때. */
  onRoom(f: RoomFacts, now: Ms): Cmd[]
  /** 입장·재연결·요청 스냅샷. `e.sync`는 §3.2 위치 상태(여섯 칸). */
  onSnapshot(e: RoomSnapshotEvent, now: Ms): Cmd[]
  /** `get-title` 응답(§3.2). 실패면 `null`. */
  onTitle(t: TitleEpisodes | null, now: Ms): Cmd[]
  setCurrent(v: boolean, now: Ms): Cmd[]
  /**
   * 패널 문서가 보이는가(`PanelVisibility`). 숨은 동안은 방 회차 열기(`open-tab`)를 미루고, 다시 보이면
   * 마지막 방 회차를 한 번 연다(통합 결정 2, 케이스 183~185). 방장 보고는 숨어도 그대로다(결정 1).
   */
  setPanelVisible(v: boolean, now: Ms): Cmd[]
  act(a: SyncAction, now: Ms): Cmd[]
  tick(now: Ms): Cmd[]
  view(now: Ms): SyncView
}

/** §5 적용 표의 출처. `snapshot`은 `onSnapshot`으로만 온다. */
export type SyncSource = 'broadcast' | 'rest' | 'snapshot'

/** 방 상태 사본과 닫힘 이유(§3.4 `RoomState`·`onRoomClosed`). */
export type RoomFacts = {
  connection: RoomConnection | null
  amHost: boolean
  hostDisplay: HostDisplay | null
  hostVersion: number
  hostOnline: boolean
  hostAwaySince: Ms | null
  closed: null | 'kicked' | 'ended'
}

export type Cmd =
  | { to: 'tab'; msg: PanelToTab }
  /** §3.3. `x-request-id`는 결선이 붙인다. */
  | { to: 'server'; body: ReportBody }
  | { to: 'rest'; op: 'get-sync' }
  | { to: 'rest'; op: 'get-title'; cowatchTitleId: number }
  | { to: 'open-tab'; url: string }
  | { to: 'link'; op: 'reconnect' }

/** `syncActions(roomId)`의 함수와 같은 이름. */
export type SyncAction =
  | { a: 'resync' }
  | { a: 'openRoomEpisode' }
  | { a: 'reconnect' }
  | { a: 'nextEpisode' }

// ── 보내는 본문(§3.3, `SEND /app/rooms/{roomId}/sync`, ARCH §5.1) ──

export type ReportStatus = 'PLAYING' | 'PAUSED' | 'BUFFERING' | 'AD' | 'ENDED'
export type ReportCause =
  'tick' | 'play' | 'pause' | 'seek' | 'buffer' | 'ad' | 'episode' | 'newhost'

export type ReportBody = {
  type: 'report'
  /** `newhost`마다 1, 그 뒤 보낼 때마다 +1(`tick` 포함). */
  seq: number
  /** 방 상태 `hostVersion`. */
  hostVersion: number
  /** 가진 방 회차. `episode`도 옮기기 전 방 회차. */
  cowatchEpisodeId: number
  /** 방 OTT(SPEC-FDH-409-extension §2.5·§3.4 표 4). */
  provider: Provider
  /** 마지막 탭 보고의 회차 코드. `episode`면 연 회차 코드. */
  videoId: string
  /** 옛 칸 — 넷플릭스 방에만 `videoId`와 같은 값(LD-5). TVING 방은 키 없음. */
  netflixVideoId?: string
  /** `Math.round(my(now))`, 0 이상. 광고 중이면 광고 전 마지막 위치. */
  positionMs: number
  status: ReportStatus
  cause: ReportCause
  /** 넷플릭스 오프닝·요약 건너뛰기 버튼으로 난 이동이면 그 종류 — `seek`에만 싣는다(SPEC-FDH-376 §3). */
  skip?: 'intro' | 'recap'
}

// ── 받는 기능(포트, §3.4) ──

/** `visible` = 패널에 보이는 방(목록 맨 앞) — `RoomEntry`. 연결 값 목록은 ext-connection §3.6. */
export type { Off, RoomConnection, RoomEntry }

/**
 * 입장·재연결·요청 스냅샷. ext-connection 이벤트 그대로이고 `snapshot`만 SPEC §3.4대로 `unknown`으로
 * 받는다 — 엔진은 `reason`·`sync`·`receivedAtMs`만 읽고 방 스냅샷 모양은 ext-room 몫이다.
 */
export type RoomSnapshotEvent = Omit<RealtimeRoomSnapshotEvent, 'snapshot'> & {
  snapshot: unknown | null
}

/** ext-connection `RealtimeConnection` 중 싱크가 쓰는 것과 `newRequestId`. */
export interface SyncTransport {
  /** 이 패널이 연 방(최대 5). */
  getRooms(): RoomEntry[]
  subscribeRooms(cb: (rooms: RoomEntry[]) => void): Off
  /** `/topic/rooms/{id}/sync` 봉투(계약 4-4). */
  onMessage(roomId: string, domain: 'sync', cb: (body: unknown) => void): Off
  /** 입장 `watch` · 재연결 `resubscribed`·`rejoined` · 요청 `requested`. */
  onRoomSnapshot(roomId: string, cb: (e: RoomSnapshotEvent) => void): Off
  send(
    roomId: string,
    domain: 'sync',
    body: ReportBody,
    requestId: string,
  ): SyncSendResult
  /** 「다시 연결」. */
  reconnect(): void
  /** 연결 모듈의 요청 ID 형식. */
  newRequestId(): string
}

/** 방 상태(ext-room §3.3) — 방장·내가 방장인지·방장 접속·종료·강퇴·시작 회차·방 연결 값. */
export type { HostDisplay, RoomState }

/** ext-room 중 싱크가 쓰는 것(읽기만). */
export interface RoomContext {
  getRoomState(roomId: string): RoomState | null
  subscribeRoomState(roomId: string, cb: (s: RoomState) => void): Off
  /** 방마다 한 번. */
  onRoomClosed(roomId: string, cb: (reason: 'kicked' | 'ended') => void): Off
}

/**
 * 패널 문서가 보이는가 — 실제 패널은 `document.visibilityState`·`visibilitychange`(`panel-sync.ts`).
 * 패널은 자기 넷플릭스 탭에만 붙어(FDH-234 SD-22) 다른 탭으로 옮기면 숨는다. 그때 패널 문서가
 * `hidden`이 되는지는 실제 크롬 사이드 패널에서 재지 않았다(추정).
 */
export interface PanelVisibility {
  isVisible(): boolean
  /** 보임이 바뀔 때마다. 구독 순간 값은 주지 않는다. */
  subscribe(cb: (visible: boolean) => void): Off
}

/** 패널 → 탭 중 엔진이 보내는 넷(ext-player §3.2). `player/detach`는 ext-room만 보낸다. */
export type PanelToTab = Exclude<PanelToTabMessage, { type: 'player/detach' }>

// ── 화면 모델(§3.5, sync-bar가 그림) ──

/** 참가자 안내(§2 「참가자 안내」 순서). 방장은 늘 `null`. */
export type SyncNotice =
  | null
  /** `remainingMs` null = 숫자 없이 「곧」. */
  | { kind: 'host-away'; remainingMs: number | null }
  | { kind: 'new-host' }
  | { kind: 'host-silent' }
  | { kind: 'host-ad' }
  | { kind: 'host-buffering' }

export type SyncView = {
  nowMs: Ms
  /** 방 OTT(SPEC-FDH-409-extension §2.5 · §3.4 표 5). 늘 값이 있다 — 모르면 `NETFLIX`. */
  provider: Provider
  /** 방 상태 `amHost` 사본. `host` 칸과 같은 틱 값. */
  role: 'host' | 'participant'
  /** 방 상태 사본(지금 방장 이름). */
  hostDisplay: HostDisplay | null
  /** 방 상태 `connection` 사본(ext-connection §3.6 값). */
  connection: RoomConnection | null
  /** `onRoomClosed` 이유. 닫힌 뒤 다른 칸은 마지막 값. */
  closed: null | 'kicked' | 'ended'
  notice: SyncNotice
  /**
   * 마지막 회차 안내(방장·참가자) — 종료 회차(`room.finalEpisode`), 맞는 영상, 완료 전, 내 위치가 내
   * `durationMs` × 0.9 이상(`host.canNext`가 쓰는 위치·길이와 같은 값). 전체 칸이 비면 거짓.
   */
  finalNearEnd: boolean
  /**
   * `null` = 전체 칸이 비어 있음 — 입장 뒤와 더 큰 버전의 위치 상태를 받은 뒤, 같은 버전 이상의 전체
   * 상태(조회 응답·방송)를 받기 전까지(SD-17). 그동안도 위치 상태로 맞추고 `me`를 채운다.
   */
  room: null | {
    episode: {
      cowatchEpisodeId: number
      season: number | null
      episode: number | null
    }
    status: 'PREPARING' | 'PLAYING' | 'PAUSED' | 'BUFFERING' | 'AD'
    referenceMs: number
    completed: boolean
    finalEpisode: boolean
    link: 'ok' | 'missing'
  }
  me: {
    video: 'finding' | 'match' | 'other-episode' | 'none'
    positionMs: number | null
    durationMs: number | null
    /** 참가자이고 `match`이고 판정할 때만. */
    diffMs: number | null
    /** 방장은 늘 거짓. */
    syncNeeded: boolean
    syncing: boolean
    /** 참가자만. */
    waitingNext: boolean
    alignedAtMs: Ms | null
    aheadCorrectedAtMs: Ms | null
  }
  /** `role`이 host일 때만. */
  host: null | {
    /**
     * `idle` = 지금 방 아님·연결 중 아님·재연결 맞춤 상태 전·완료·닫힘. `aligning` = 첫 보고 맞춤 중
     * (맞는 영상을 기다리는 동안 포함).
     */
    phase: 'idle' | 'aligning' | 'reporting'
    /** 내 `durationMs` × 0.9. 종료 회차·길이 모름이면 null. */
    nextAtMs: number | null
    /** 「다음 화」 누를 수 있음(§2 「다음 화」). */
    canNext: boolean
    becameHostAtMs: Ms | null
  }
}
