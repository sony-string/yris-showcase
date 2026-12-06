import { parseProvider, type Provider } from '@/lib/ott/providers'
import {
  EPISODE_REVERT_DEDUP_MS,
  episodeOf,
  isShortEnd,
  nextLinkOf,
  roomLinkOf,
  skipKindOf,
  skipRangesOf,
  type RoomLink,
} from '@/sync/engine/episode-links'
import { createHostReporter } from '@/sync/engine/host-reporter'
import {
  parseSnapshotProvider,
  parseSnapshotTitleId,
  parseSyncPosition,
} from '@/sync/engine/schemas'
import type {
  SyncPosition,
  SyncStateFull,
  TabToPanel,
  TitleEpisodes,
} from '@/sync/engine/schemas'
import { createSyncStore } from '@/sync/engine/sync-store'
import type { ReceivedState, StoreOutcome } from '@/sync/engine/sync-store'
import type {
  Cmd,
  Ms,
  PanelToTab,
  ReportCause,
  RoomFacts,
  RoomSnapshotEvent,
  SyncAction,
  SyncEngine,
  SyncNotice,
  SyncSource,
  SyncView,
} from '@/sync/engine/types'

/**
 * 방 하나의 싱크 판단(SPEC-FDH-233-sync-engine §2 · §5, 판단 규칙 정본 ARCH-FDH-233 §5.6).
 *
 * 순수 모듈이다. 시계는 메서드마다 `now`(단조 ms)로 받고 `Date.now`는 쓰지 않는다. 포트는 모르고,
 * 돌려준 `Cmd`를 결선(SyncController)이 실행한다. 판단·탭 명령·방장 보고는 지금 방에만 한다.
 *
 * - 참가자: 큰 `syncVersion`을 따르고, 넷플릭스 명령은 `changeVersion`이 본 바뀜보다 클 때·방 회차가
 *   바뀔 때·입장·재연결 맞춤 상태일 때만 낸다(§5 적용 표, LD-6). 3초 넘게 뒤면 「동기화」, 5초 넘게
 *   앞이면 기준으로 되돌린다.
 * - 방장: 방 시계다. 방송을 따르지 않고 판정도 하지 않는다. 첫 보고 전 방 회차·위치·재생 상태로 한 번
 *   맞춘 뒤(첫 보고 맞춤, LD-14) `newhost`를 보내고, 그 뒤 n초마다 `tick`, 바뀌면 바로 보고한다
 *   (`HostReporter`). 「다음 화」는 작품 조회로 다음 회차 주소를 얻어 방장 탭에 열고, 영상이 바뀌면
 *   `episode`로 보고한다. 연 회차가 넷플릭스 이어보기 위치에서 열리면 0으로 옮긴 뒤 보고한다(시작
 *   맞춤, SD-40). 탭이 막은 넷플릭스 「다음 화」 버튼 누름(`player/next-pressed`)도 같은 동작이다(SD-38).
 *
 * 받는 상태는 두 모양이다(SD-17). 방 스냅샷 `sync`는 위치 상태(여섯 칸)라 위치만 맞추고, 재생 상태·
 * 완료·종료 회차·방장 보고 칸(전체 칸)은 방송·조회 응답으로 받는다. 입장(`watch`)과 재연결 스냅샷은
 * `sync`가 없어도 조회 `GET …/sync`를 한 번 부르고, 가진 것보다 큰 버전의 요청 스냅샷도 전체 칸을
 * 비우고 한 번 부른다.
 *
 * 연결이 끊겼다 다시 이어지면 재연결 스냅샷(`resubscribed`·`rejoined`)의 상태로, 그 `sync`가 없으면 그 뒤
 * 처음 받은 상태로 한 번 맞춘다. `ready`로 돌아온 뒤 `RECONNECT_SNAPSHOT_WAIT_MS` 안에 재연결 스냅샷이
 * 오지 않으면 직접 조회해 그 응답과 늦은 스냅샷 중 먼저 받은 상태로 맞춘다(SD-14).
 *
 * 넷플릭스 탭 통로는 골격 `playerChannel`이다. 골격은 못 찾음으로 들어갈 때와, 늦게 구독한 쪽이 구독하는
 * 순간 이미 못 찾음일 때 그 구독자에게만 `player/lost`를 1회 준다(FDH-270). 엔진이 못 찾음을 스스로
 * 기억하고 처음 받은 시각을 지킨다. 탭의 `player/ready`·`player/state`로 푼다.
 *
 * 방 OTT(SPEC-FDH-409-extension §2.5): 방 스냅샷 `provider`, 싱크 상태 `ott.provider`, `NETFLIX` 순으로 정한다.
 * 링크 방(넷플릭스 밖 — TVING·쿠팡플레이)은 작품 ID를 처음 받을 때(와 방 회차가 받아 둔 조회에 없을 때) 작품 조회를 한 번 내 방 링크의
 * 길이·구간을 얻는다 — 회차 길이(끝 대기·90%)는 링크 `runtimeSec`, 미리보기 끝(짧은 끝)은 못 찾음, 방장
 * 이동은 구간 초로 건너뛰기 줄을 판정한다(§2.7·§2.9). 링크 방 탭은 회차 입력을 막지 않아, 탭 회차 코드가
 * 바뀌면 패널이 판정한다(§2.8) — 방장이 90% 이후 방의 다음 화 링크로 넘어갔으면 「다음 화」, 그 밖은 방 회차로
 * 되돌림(`open-tab`). 넷플릭스 방 판정은 그대로다(SC-1).
 *
 * 회차 끝 대기: 마지막 회차가 아니면 참가자·방장 모두 내 영상이 끝 1초 전(`durationMs − END_HOLD_MS`)에
 * 닿을 때 탭을 멈추고, 방장이 「다음 화로」 넘겨 회차가 바뀔 때까지 붙잡는다(넷플릭스 자동 다음 화 막기).
 * 붙잡힌 동안 재생하면 다시 멈추고, 뒤로 가기는 두며 다시 선에 닿으면 또 멈춘다. 참가자 판정 순서는
 * 안정 구간 → 앞섬 되돌림 → 끝 대기 → 멈춘 위치 규칙이다. 방장의 멈춤은 평소 보고(`pause`)로 나간다.
 *
 * 뒤에 둔 방(통합 결정 2): 패널이 숨은 동안(`setPanelVisible(false)`) 맞춤이 다른 회차를 만나면 방 회차를
 * 열지 않고(`open-tab`은 짝 탭을 앞으로 가져온다) 미룬 것만 기억한다. 탭이 옛 회차에 있으니 그 탭에 가는
 * 맞춤 명령(seek·재생·멈춤)도 나가지 않는다. 다시 보이면 그때의 방 회차로 맞춤을 한 번 해 마지막 방
 * 회차를 열고, 그 회차 보고가 오면 평소처럼 맞춘다. 사람이 누른 열기(「방 회차로 이동」·「다음 화로」)와
 * 방장 보고는 숨어도 그대로다(결정 1).
 */

/** `diff`가 이보다 작으면(3초 넘게 뒤) 「동기화」를 켠다(SD-4). */
export const SYNC_NEEDED_BELOW_MS = -3_000
/** `diff`가 이보다 크면(5초 넘게 앞) 기준 위치로 되돌린다(SD-13). */
export const AHEAD_LIMIT_MS = 5_000
/** 전체 맞춤에서 seek하지 않는 폭 · `syncing`을 끄는 폭 · 안정 구간·첫 보고 맞춤 도착 폭. */
export const ALIGN_TOLERANCE_MS = 1_000
/** 엔진이 seek한 뒤 판정을 쉬는 최대 시간(안정 구간) · 첫 보고 맞춤 도착을 기다리는 시간. */
export const SETTLE_MAX_MS = 2_000
/**
 * 첫 보고 맞춤 한 번에서 도착을 기다리다 4단계를 다시 내는 최대 횟수. 다 내면 명령 없이 도착만
 * 기다린다(넷플릭스가 이동 뒤 다시 재생해 seek가 끝없이 되풀이되지 않게).
 */
export const ALIGN_RETRY_MAX = 5
/** 「동기화」 뒤 `syncing`을 켜 두는 최대 시간. */
export const SYNCING_MAX_MS = 5_000
/** 회차를 연 뒤 다른 영상 보고를 `finding`으로 보는 시간 · 「다음 화」로 연 회차를 기억하는 시간. */
export const OPENING_MS = 10_000
/** 넷플릭스 건너뛰기 버튼 누름을 기억하는 시간 — 그 안에 나가는 `seek` 보고에 싣는다(SPEC-FDH-376 §2). */
export const SKIP_WINDOW_MS = 3_000
/** 엔진이 생긴 뒤 탭 메시지가 없으면 `none`으로 보는 시간. */
export const SILENT_TAB_MS = 10_000
/** 끊긴 뒤 연결 값이 `ready`로 돌아와 재연결 스냅샷을 기다리는 최대 시간. 넘으면 직접 조회한다. */
export const RECONNECT_SNAPSHOT_WAIT_MS = 5_000
/** 회차 끝 대기 — 마지막 회차가 아니면 내 영상 끝 이만큼 전에 닿을 때 멈추고 「다음 화」까지 붙잡는다. */
export const END_HOLD_MS = 1_000
/** 「다음 화」 지점 — 내 영상 길이의 90%. */
const NEXT_AT_RATIO = 0.9

type PlayerReport = Extract<TabToPanel, { type: 'player/state' }>
type Video = SyncView['me']['video']
/** `align` = 전체 맞춤, `resync` = 「동기화」(1초 안이어도 seek). */
type AlignMode = 'align' | 'resync'
type ClosedReason = 'kicked' | 'ended'

const GET_SYNC: Cmd = { to: 'rest', op: 'get-sync' }

/**
 * 방 상태를 받은 사본인가. 결선은 방 상태가 아직 없으면 방 상태에서 오는 칸을 모두 비운 사본(연결
 * 값·방장 표시 null, `amHost` 거짓)을 준다(SyncController `factsOf`). 하나라도 있으면 받은 것이다(SD-15).
 */
function hasRoomState(facts: RoomFacts): boolean {
  return facts.connection !== null || facts.amHost || facts.hostDisplay !== null
}

export interface SyncEngineOptions {
  /** 만들 때의 방 상태 사본(§3.4 `RoomState`와 닫힘 이유). 방 상태가 아직 없으면 칸을 비운 사본. */
  facts: RoomFacts
  /** 지금 방(패널에 보이는 방)인가. */
  current: boolean
  /** 만들 때 패널 문서가 보이는가(`PanelVisibility`). 기본 참. */
  panelVisible?: boolean
  /** 만든 시각(단조 ms). 「탭 메시지 없음 10,000ms」를 여기서 센다. */
  now: Ms
}

export interface CreatedSyncEngine {
  engine: SyncEngine
  /** 만들 때 낼 명령 — 방 상태를 가졌으면 잠금 끔 한 번(§2 「넷플릭스 잠금」). */
  cmds: Cmd[]
}

/** 방 하나의 엔진을 만든다. 결선은 이 직후 같은 동기 흐름에서 그 방 `PlayerChannel`을 구독한다. */
export function createSyncEngine(
  options: SyncEngineOptions,
): CreatedSyncEngine {
  const createdAtMs = options.now
  const store = createSyncStore()
  const reporter = createHostReporter()

  let facts = options.facts
  let current = options.current
  let panelVisible = options.panelVisible ?? true
  /** 패널이 숨어 방 회차 열기를 미뤘다 — 다시 보이면 맞춤을 한 번 해 마지막 방 회차를 연다. */
  let openDeferred = false
  let closedReason: ClosedReason | null = null
  let closedView: SyncView | null = null

  // ── 탭 ──
  let report: PlayerReport | null = null
  let reportAtMs: Ms = 0
  /** 이번 입력에 `player/state`가 왔다(첫 보고 맞춤 도착·보고 판정은 보고마다). */
  let reportArrived = false
  /** 이번 입력의 방장 탭 재생 보고를 끝 대기로 다시 멈췄다 — 그 보고는 방장 보고에 넣지 않는다. */
  let hostHoldRepaused = false
  let heardFromTab = false
  /** 처음 `player/lost`를 받은 시각. `player/state`·`player/ready`가 오면 지운다. */
  let lostSinceMs: Ms | null = null
  /**
   * 방장 건너뛰기 — 넷플릭스 버튼 누름(SPEC-FDH-376 §2)이나 TVING 구간 판정(SPEC-FDH-409-extension §2.9).
   * 이때까지 나가는 `seek` 보고에 싣는다.
   */
  let skip: { kind: 'intro' | 'recap'; untilMs: Ms } | null = null
  /** 방 회차를 연 뒤 다른 영상 보고를 `finding`으로 보는 동안. */
  let opening: { videoId: string; untilMs: Ms } | null = null

  // ── 판단 ──
  /** 입장 맞춤을 기다리며 시작한다. */
  let pendingAlign: AlignMode | null = 'align'
  /** 입장·재연결·지금 방이 됨의 맞춤이 아직 끝나지 않았다. 끝날 때만 `alignedAtMs`를 남긴다. */
  let announceAlign = true
  /**
   * 재연결 맞춤을 기다리는 중. `snapshot` = 재연결 스냅샷 전, `state` = 그 스냅샷에 상태가 없거나
   * 스냅샷이 늦어 부른 조회의 응답(또는 그 뒤 처음 받은 상태) 전. 기다리는 동안은 끊긴 동안처럼
   * 판정·적용·맞춤·방장 보고를 멈춘다(§2 「입장·재연결 맞춤」).
   */
  let reconnectWait: 'none' | 'snapshot' | 'state' = 'none'
  let readyAgainAtMs: Ms | null = null
  /** 재연결 스냅샷이 상한을 넘겨 직접 조회했다 — 늦은 스냅샷 때문에 조회를 다시 내지 않는다. */
  let snapshotOverdue = false
  let syncNeeded = false
  let syncingSinceMs: Ms | null = null
  let settle: { targetMs: number; untilMs: Ms } | null = null
  let diffMs: number | null = null
  let alignedAtMs: Ms | null = null
  let aheadCorrectedAtMs: Ms | null = null
  /** 본 바뀜 — 엔진이 이미 반영한 `changeVersion`. `null`은 어떤 값보다 작다(§5). */
  let seenChangeVersion: number | null = null
  /** 안내 표시(§5) — 켠 것은 `hostReporting` 참이 올 때까지 둔다. */
  let awaitingNewHost = false
  let silenced = false

  // ── 방장 ──
  /** 첫 보고 맞춤 중(`aligning`)인지 보고 중(`reporting`)인지. 방장이 아니거나 멈추면 `aligning`. */
  let hostPhase: 'aligning' | 'reporting' = 'aligning'
  /** 첫 보고 맞춤이 전체 맞춤 4단계에 이른(명령을 낸) 시각. 2,000ms 안에 도착하지 않으면 다시 낸다. */
  let alignCmdAtMs: Ms | null = null
  /** 이번 첫 보고 맞춤에서 2,000ms 뒤 다시 낸 횟수(`ALIGN_RETRY_MAX`까지). */
  let alignRetries = 0
  /**
   * 첫 보고 맞춤 중 맞는 영상의 광고 중 보고를 받았다. 광고가 아닌 첫 보고가 도착이 아니면 2,000ms를
   * 기다리지 않고 바로 다시 맞춘다(광고 끝 다시 맞춤).
   */
  let adWhileAligning = false
  /**
   * 「다음 화」로 연 회차. `reported` = `episode`를 보냈고 방 회차가 바뀌기를 기다림. `guarded` = 그 회차
   * 영상이 와서 시작 맞춤을 시작했다(한 번만).
   */
  let nextOpen: {
    videoId: string
    untilMs: Ms
    reported: boolean
    guarded: boolean
  } | null = null
  /**
   * 「다음 화」 시작 맞춤(SD-40) — 연 회차가 넷플릭스 이어보기 위치에서 열려도 0:00부터. `seekAtMs` =
   * 마지막으로 `player/seek` 0을 낸 시각, `retries` = 그 뒤 다시 낸 횟수. 방 회차가 연 회차로 바뀌어
   * `nextOpen`이 지워져도 도착까지 남는다.
   */
  let startGuard: {
    videoId: string
    seekAtMs: Ms | null
    retries: number
  } | null = null
  /** 받은 방 스냅샷의 작품 ID(「다음 화」·TVING 링크 작품 조회). */
  let titleId: number | null = null
  /** 받은 방 스냅샷의 방 OTT. 없거나 모르는 값이면 `null`(§2.5). */
  let snapshotProvider: Provider | null = null
  /** 마지막으로 받은 작품 조회 응답(SPEC-FDH-409-extension §5.1 `title`). 실패는 덮지 않는다. */
  let heldTitle: TitleEpisodes | null = null
  /**
   * 응답을 기다리는 작품 조회의 목적(§5.1 `titleWant`). `links` = TVING 방 링크 길이·구간, `next` =
   * 「다음 화」. 링크용 조회를 기다리는 중 「다음 화」면 새 조회 없이 `next`로 바꾼다(§2.5).
   */
  let titleWant: null | 'links' | 'next' = null
  /**
   * 마지막으로 방 회차를 연 다른 회차 되돌림(§5.1 `lastRevert`) — 같은 방 영상·같은 탭 코드 쌍은
   * `EPISODE_REVERT_DEDUP_MS` 안에 다시 되돌리지 않는다(§2.8).
   */
  let lastRevert: { roomVideoId: string; tabVideoId: string; atMs: Ms } | null =
    null
  /** 링크용 조회를 낸 작품 ID와 그때의 방 회차 — 같은 작품·회차로 다시 내지 않는다. */
  let titleAskedId: number | null = null
  let titleAskedEpisodeId: number | null = null
  let becameHostAtMs: Ms | null = null
  /**
   * 역할(방장인가)을 안다 — 방 상태를 한 번이라도 받았다. 모르는 동안은 잠금 명령을 내지 않는다.
   * 처음 받은 방 상태의 `amHost`는 입장이지 「방장이 됨」이 아니다(SD-15).
   */
  let roleKnown = hasRoomState(options.facts)
  /** 잠금 끔을 낼 차례 — 방 상태를 처음 받을 때와 탭이 준비될 때. */
  let lockOffDue = roleKnown

  // ── 읽기 ──

  const connected = () => facts.connection === 'ready'
  const participant = () => !facts.amHost
  /** 전체 칸이 빈 동안은 완료가 아닌 것으로 본다(§5). */
  const completed = () => store.full?.completed === true
  const referenceAt = (now: Ms) => store.referenceMs(now) ?? 0

  /**
   * 판단·적용·맞춤을 하는가 — 지금 방, 연결 중(재연결이면 그 뒤 상태를 받음), 상태 있음, 완료·닫힘
   * 아님. 위치 칸만 있어도(전체 칸이 비어도) 맞춤·판정·앞섬 되돌림·첫 보고 맞춤은 한다(§5).
   */
  function judging(): boolean {
    return (
      current &&
      connected() &&
      reconnectWait === 'none' &&
      store.position !== null &&
      !completed() &&
      closedReason === null
    )
  }

  /** 방장 보고·첫 보고 맞춤을 하는 바탕 — 방장이고 판단하는 방(§2 「방장 보고」 앞 세 줄). */
  const hostActive = () => facts.amHost && judging()

  /**
   * 방 OTT(§2.5) — 방 스냅샷 `provider`, 싱크 상태 `ott.provider`, `NETFLIX`. OTT 목록 밖의 값은 없는 것으로
   * 본다.
   */
  function roomProvider(): Provider {
    return (
      snapshotProvider ??
      parseProvider(store.position?.ott?.provider) ??
      'NETFLIX'
    )
  }

  /**
   * 링크 방 — 넷플릭스 밖 OTT(TVING·쿠팡플레이) 방. 방 링크 길이·구간, 링크용 작품 조회, 앱 안 회차 바뀜
   * 판정(되돌림·「다음 화」로 받기), 구간 건너뛰기 판정, 짧은 끝을 쓴다(SPEC-FDH-409-extension §2.5~§2.9).
   * 쿠팡플레이도 표준 `<video>`·회차 입력을 막지 않는 탭이라 TVING 규칙 그대로다(cowatch-extension#66 계약 §8).
   */
  const isLinkRoom = () => roomProvider() !== 'NETFLIX'

  /**
   * 방 회차의 방 OTT 링크(길이·구간, §3.5 `RoomLink`) — 받아 둔 작품 조회에서. 조회가 없거나 그 회차·링크가
   * 없으면 null.
   */
  function roomLinkDetail(): RoomLink | null {
    const position = store.position
    if (heldTitle === null || position === null) return null
    const episode = episodeOf(heldTitle, position.episode.cowatchEpisodeId)
    return episode === null ? null : roomLinkOf(episode, roomProvider())
  }

  /**
   * 회차 길이(§2.7) — 링크 방은 방 링크 `runtimeSec × 1000`, 없으면 탭 `durationMs`. 넷플릭스 방은 탭
   * `durationMs` 그대로.
   */
  function episodeLengthMs(tabDurationMs: number): number {
    if (!isLinkRoom()) return tabDurationMs
    return roomLinkDetail()?.runtimeMs ?? tabDurationMs
  }

  /** 방 회차 링크. `ott` null·`urlStatus`가 OK 아님·`videoId` null·`url` null이면 없음. */
  function roomLink(): { url: string; videoId: string } | null {
    const ott = store.position?.ott ?? null
    if (ott === null || ott.urlStatus !== 'OK') return null
    if (ott.videoId === null || ott.url === null) return null
    return { url: ott.url, videoId: ott.videoId }
  }

  /** 「다음 화」로 연 회차를 기억하는 중인가. */
  const nextOpenActive = (now: Ms) =>
    nextOpen !== null && now < nextOpen.untilMs

  function video(now: Ms): Video {
    if (opening !== null && now < opening.untilMs) return 'finding'
    if (lostSinceMs !== null) return nextOpenActive(now) ? 'finding' : 'none'
    if (report !== null) {
      if (store.position === null) return 'finding'
      const roomVideoId = store.position.ott?.videoId ?? null
      if (report.videoId === roomVideoId) return 'match'
      // 「다음 화」로 연 회차로 넘어가는 동안은 다른 회차로 보지 않는다.
      return nextOpenActive(now) ? 'finding' : 'other-episode'
    }
    if (!heardFromTab && now - createdAtMs >= SILENT_TAB_MS) return 'none'
    return 'finding'
  }

  /** `my(now)` — 보고 위치 + (재생 중이면 지난 시간). 영상 길이를 넘지 않는다. */
  function myPosition(now: Ms): number | null {
    if (report === null) return null
    const flowed = report.paused ? 0 : now - reportAtMs
    return Math.min(report.durationMs, report.positionMs + flowed)
  }

  /**
   * 회차 끝 대기 선(`회차 길이 − END_HOLD_MS` — 넷플릭스 방은 그 탭 자신의 길이, 링크 방은 링크 길이,
   * §2.7). 붙잡지 않으면 null — 지금 방 아님, 마지막 회차, 전체 칸이 빔(종료 회차인지 모름), 맞는 영상
   * 보고 없음, 길이 0, 광고 중.
   */
  function endHoldLine(now: Ms): number | null {
    if (!current) return null
    if (store.full === null || store.full.finalEpisode) return null
    if (report === null || video(now) !== 'match') return null
    if (report.adPlaying === true || report.durationMs <= 0) return null
    return episodeLengthMs(report.durationMs) - END_HOLD_MS
  }

  /** 그 위치에서 붙잡히는가 — 선 안. 참가자는 5초 넘게 앞서면 아니다(앞섬 되돌림이 먼저). */
  function heldAt(positionMs: number, now: Ms): boolean {
    const line = endHoldLine(now)
    if (line === null || positionMs < line) return false
    return facts.amHost || positionMs - referenceAt(now) <= AHEAD_LIMIT_MS
  }

  /**
   * 끝 대기로 붙잡혔는가 — 마지막 보고 위치, 안정 구간 동안은 엔진이 seek한 목표로 본다(선으로 가는
   * 중이면 붙잡힘, 앞섬 되돌림·맞춤으로 선 밖으로 가는 중이면 풀림).
   */
  function endHeld(now: Ms): boolean {
    if (report === null) return false
    const at =
      settle !== null && now < settle.untilMs
        ? settle.targetMs
        : report.positionMs
    return heldAt(at, now)
  }

  /** 붙잡지 않는 회차(마지막 회차 등)에서 내 영상이 끝났고 기준이 그 길이 이상 — 갈 곳이 없다. */
  function endedPastEnd(now: Ms): boolean {
    if (report === null || !report.ended || video(now) !== 'match') return false
    return referenceAt(now) >= report.durationMs
  }

  /**
   * 「다음 화 대기중」(참가자만) — 끝 대기로 붙잡혔거나, 내 영상이 끝났고 기준이 그 길이 이상. 남은
   * 시간은 내지 않는다.
   */
  function waitingNext(now: Ms): boolean {
    if (!participant() || store.position === null || completed()) return false
    return endHeld(now) || endedPastEnd(now)
  }

  /** 회차 길이(§2.7) × 0.9. 길이 모름(맞는 영상 보고 없음·길이 0)이면 null. */
  function ninetyPercentAt(now: Ms): number | null {
    if (report === null || video(now) !== 'match') return null
    return report.durationMs > 0
      ? episodeLengthMs(report.durationMs) * NEXT_AT_RATIO
      : null
  }

  /** 「다음 화」 지점 — 내 `durationMs` × 0.9. 종료 회차·길이 모름(맞는 영상 보고 없음)이면 null. */
  function nextAtMs(now: Ms): number | null {
    if (store.full?.finalEpisode === true) return null
    return ninetyPercentAt(now)
  }

  /**
   * 마지막 회차 안내(방장·참가자) — 종료 회차, 맞는 영상, 완료 전, 내 위치가 90% 이상. 위치·길이는
   * `canNext`와 같은 값이다.
   */
  function finalNearEnd(now: Ms): boolean {
    if (store.full?.finalEpisode !== true || completed()) return false
    const at = ninetyPercentAt(now)
    const mine = myPosition(now)
    return at !== null && mine !== null && mine >= at
  }

  /** 「다음 화」를 누를 수 있음 — 보고 중, 전체 칸 있음(종료 회차 아님), 내 위치가 90% 이상. */
  function canNext(now: Ms): boolean {
    if (!hostActive() || hostPhase !== 'reporting') return false
    if (store.full === null || nextOpen !== null) return false
    const at = nextAtMs(now)
    const mine = myPosition(now)
    return at !== null && mine !== null && mine >= at
  }

  /** 참가자 안내(§2 「참가자 안내」 순서). 방장이면 null. */
  function notice(now: Ms): SyncNotice {
    if (facts.amHost) return null
    if (!facts.hostOnline) {
      const graceMs = store.full?.hostGraceMs ?? null
      const since = facts.hostAwaySince
      const left =
        graceMs === null || since === null || graceMs <= 0
          ? null
          : graceMs - (now - since)
      return {
        kind: 'host-away',
        remainingMs: left !== null && left > 0 ? left : null,
      }
    }
    const full = store.full
    if (full === null) return null
    if (awaitingNewHost) return { kind: 'new-host' }
    if (silenced) return { kind: 'host-silent' }
    if (full.status === 'AD') return { kind: 'host-ad' }
    if (full.status === 'BUFFERING') return { kind: 'host-buffering' }
    return null
  }

  function hostViewPhase(): NonNullable<SyncView['host']>['phase'] {
    const idle =
      !current ||
      !connected() ||
      reconnectWait !== 'none' ||
      completed() ||
      closedReason !== null
    return idle ? 'idle' : hostPhase
  }

  function buildView(now: Ms): SyncView {
    const position = store.position
    const full = store.full
    const seen = video(now)
    const waiting = waitingNext(now)
    const judged = participant() && seen === 'match'
    return {
      nowMs: now,
      provider: roomProvider(),
      role: facts.amHost ? 'host' : 'participant',
      hostDisplay: facts.hostDisplay,
      connection: facts.connection,
      closed: closedReason,
      notice: notice(now),
      finalNearEnd: finalNearEnd(now),
      // 전체 칸이 빈 동안은 null — 위치 상태만으로는 재생 상태를 모른다(SD-17).
      room:
        position === null || full === null
          ? null
          : {
              episode: position.episode,
              status: full.status,
              referenceMs: referenceAt(now),
              completed: full.completed,
              finalEpisode: full.finalEpisode,
              link: roomLink() === null ? 'missing' : 'ok',
            },
      me: {
        video: seen,
        positionMs: myPosition(now),
        durationMs: report?.durationMs ?? null,
        diffMs: judged ? diffMs : null,
        syncNeeded: judged && !waiting && !completed() && syncNeeded,
        syncing:
          participant() &&
          syncingSinceMs !== null &&
          now - syncingSinceMs < SYNCING_MAX_MS,
        waitingNext: waiting,
        alignedAtMs,
        aheadCorrectedAtMs,
      },
      host: facts.amHost
        ? {
            phase: hostViewPhase(),
            nextAtMs: nextAtMs(now),
            canNext: canNext(now),
            becameHostAtMs,
          }
        : null,
    }
  }

  // ── 명령 ──

  const tab = (msg: PanelToTab): Cmd => ({ to: 'tab', msg })

  function seekTo(positionMs: number, now: Ms): Cmd {
    settle = { targetMs: positionMs, untilMs: now + SETTLE_MAX_MS }
    diffMs = null
    return tab({ type: 'player/seek', positionMs: Math.round(positionMs) })
  }

  /** 플레이어 상태 명령은 보고와 다를 때만 보낸다(§5). */
  function playState(shouldPlay: boolean): Cmd[] {
    if (report === null) return []
    if (shouldPlay && report.paused) return [tab({ type: 'player/play' })]
    if (!shouldPlay && !report.paused) return [tab({ type: 'player/pause' })]
    return []
  }

  /** 그 자리에 멈춤 — 재생 중이면 `player/pause`, 그리고 `player/seek(positionMs)`. */
  function holdAt(positionMs: number, now: Ms): Cmd[] {
    return [...playState(false), seekTo(positionMs, now)]
  }

  function openRoomEpisode(now: Ms, seen: Video): Cmd[] {
    const link = roomLink()
    if (link === null) return []
    if (seen === 'other-episode') {
      opening = { videoId: link.videoId, untilMs: now + OPENING_MS }
      if (report !== null) {
        lastRevert = {
          roomVideoId: link.videoId,
          tabVideoId: report.videoId,
          atMs: now,
        }
      }
    }
    return [{ to: 'open-tab', url: link.url }]
  }

  /**
   * 링크 방 앱 안 회차 바뀜 되돌림(§2.8 · LD-7) — 탭이 방 영상이 아닌 코드를 보고하면(방장은 「다음 화」로
   * 받지 않은 바뀜) 방 링크 주소로 `open-tab`을 낸다. 그 뒤 10,000ms는 찾는 중이고 카드·이동 버튼이
   * 없다(§5.3 · SD-28). 링크가 없으면 「링크 없음」 안내만, 같은 쌍은 60,000ms 안에 다시 되돌리지 않고,
   * 미뤄 둔 전체 맞춤이 있으면 그 맞춤이 연다. 패널이 숨어 있으면 미뤘다가 다시 보일 때 한 번 연다.
   * 넷플릭스 방은 탭 쪽 되돌림(`tab/revert`) 그대로다(SC-1).
   */
  function revertStep(now: Ms): Cmd[] {
    if (!isLinkRoom() || !judging() || pendingAlign !== null) return []
    if (report === null || video(now) !== 'other-episode') return []
    const link = roomLink()
    if (link === null) return []
    const repeated =
      lastRevert !== null &&
      lastRevert.roomVideoId === link.videoId &&
      lastRevert.tabVideoId === report.videoId &&
      now - lastRevert.atMs < EPISODE_REVERT_DEDUP_MS
    if (repeated) return []
    if (!panelVisible) {
      openDeferred = true
      return []
    }
    return openRoomEpisode(now, 'other-episode')
  }

  /**
   * 방 영상과 맞던 링크 방 방장 탭의 다른 코드 보고를 「다음 화」로 받는가(§2.8) — 바뀌기 직전 값으로
   * 판정한다. 보고 중·전체 상태 있음·「다음 화」로 연 회차 없음·종료 회차 아님·내 위치 90% 이상
   * (`canNext`)이고 그 코드가 `nextLinkOf`의 코드와 같을 때만.
   */
  function acceptsAppNext(next: PlayerReport, now: Ms): boolean {
    if (!facts.amHost || !isLinkRoom() || heldTitle === null) return false
    const position = store.position
    if (position === null || next.videoId === position.ott?.videoId) {
      return false
    }
    if (!canNext(now)) return false
    const link = nextLinkOf(
      heldTitle,
      position.episode.cowatchEpisodeId,
      roomProvider(),
    )
    return link !== null && link.videoId === next.videoId
  }

  /** 본 바뀜을 올린다. null은 올리지 않는다(§5). */
  function raiseSeen(changeVersion: number | null): void {
    if (changeVersion === null) return
    if (seenChangeVersion === null || changeVersion > seenChangeVersion) {
      seenChangeVersion = changeVersion
    }
  }

  /**
   * 전체 맞춤이 쓰는 내 위치 — 안정 구간 동안은 엔진이 보낸 seek 목표다. 탭이 아직 옛 위치를
   * 보고하는 사이에 맞추면 이미 옮긴 플레이어를 옛 위치로 보고 셈하기 때문이다(§5, 케이스 135).
   */
  function alignPosition(now: Ms): number | null {
    if (settle !== null && now < settle.untilMs) return settle.targetMs
    return myPosition(now)
  }

  /**
   * 맞춤 4단계(전체 맞춤·첫 보고 맞춤 다시 내기) — 기준으로 seek(폭을 넘거나 `force`)하고 방 재생 상태를
   * 따른다. 붙잡는 회차에서 기준이 끝 대기 선 이상이면 선으로 가서(이미 선 안이면 seek 없이) 멈추고,
   * seek 없이 남는 자리가 선 안이어도 그 자리에서 멈춘다(`holding`). 끝 너머로 seek하지 않고, 곧 다시
   * 멈출 재생을 내지 않는다.
   */
  function alignTo(
    now: Ms,
    mine: number,
    force: boolean,
  ): { cmds: Cmd[]; holding: boolean } {
    const playing = store.position?.playing ?? false
    const reference = referenceAt(now)
    const line = endHoldLine(now)
    if (line !== null && reference >= line) {
      const moves = mine < line ? [seekTo(line, now)] : []
      return { cmds: [...moves, ...playState(false)], holding: true }
    }
    const seek = force || Math.abs(mine - reference) > ALIGN_TOLERANCE_MS
    const holding = !seek && line !== null && mine >= line
    const moves = seek ? [seekTo(reference, now)] : []
    return { cmds: [...moves, ...playState(playing && !holding)], holding }
  }

  /**
   * 전체 맞춤(§5). 영상을 아직 모르면 `pendingAlign`을 남겨 첫 보고를 기다린다. 다른 회차라 연 회차에
   * 닿거나 영상 없음에서 방 영상이 돌아와 3단계에 이르면 그 맞춤이 끝난다. 위치 칸만으로 한다 — 전체
   * 칸이 비어도 맞춘다(SD-17). 방장에게는 첫 보고 맞춤이다(LD-14).
   */
  function fullAlign(now: Ms, mode: AlignMode): Cmd[] {
    const position = store.position
    if (position === null) return []
    if (roomLink() === null) {
      pendingAlign = null
      announceAlign = false
      return []
    }
    const seen = video(now)
    if (seen === 'finding') return []
    pendingAlign = null
    if (seen === 'other-episode') {
      // 숨은 패널은 탭을 앞으로 가져오지 않는다 — 다시 보이면 그때의 방 회차로 연다(통합 결정 2).
      openDeferred = !panelVisible
      return panelVisible ? openRoomEpisode(now, seen) : []
    }
    openDeferred = false
    const mine = alignPosition(now)
    if (seen === 'none' || mine === null) return []
    syncNeeded = false
    // 붙잡지 않는 회차에서 내 영상이 끝났고 기준이 그 끝을 넘었으면 갈 곳이 없다 — 「다음 화 대기중」이다.
    if (participant() && endHoldLine(now) === null && endedPastEnd(now)) {
      announceAlign = false
      return []
    }
    // 이 상태까지의 바뀜은 이 맞춤이 반영한다.
    raiseSeen(position.syncVersion)
    const { cmds, holding } = alignTo(now, mine, mode === 'resync')
    if (holding) {
      // 맞춤이 회차 끝 대기로 끝났다 — 「다음 화 대기중」이라 맞춤 안내를 남기지 않는다.
      announceAlign = false
    } else {
      if (announceAlign) {
        alignedAtMs = now
        announceAlign = false
      }
      if (mode === 'resync') syncingSinceMs = now
    }
    if (facts.amHost) restartAlignCount(now)
    return cmds
  }

  /**
   * 참가자의 맞는 영상 보고 하나를 판정한다 — 차이·「동기화」·앞섬 되돌림·끝 대기·멈춘 위치(§2·§5).
   * 앞섬 되돌림이 끝 대기보다 먼저다 — 5초 넘게 앞서 끝에 닿았으면 붙잡지 않고 기준으로 되돌린다.
   */
  function judge(next: PlayerReport, now: Ms): Cmd[] {
    if (video(now) !== 'match') {
      diffMs = null
      return []
    }
    const position = store.position
    if (!judging() || position === null) return []
    if (endedPastEnd(now)) {
      syncNeeded = false
      diffMs = null
      return []
    }
    if (settle !== null) {
      const landed =
        Math.abs(next.positionMs - settle.targetMs) <= ALIGN_TOLERANCE_MS
      if (!landed && now < settle.untilMs) return []
      settle = null
    }
    const reference = referenceAt(now)
    const diff = next.positionMs - reference
    diffMs = diff
    syncNeeded = diff < SYNC_NEEDED_BELOW_MS
    if (syncingSinceMs !== null && Math.abs(diff) <= ALIGN_TOLERANCE_MS) {
      syncingSinceMs = null
    }
    const roomPlaying = position.playing
    if (diff > AHEAD_LIMIT_MS) {
      aheadCorrectedAtMs = now
      return roomPlaying ? [seekTo(reference, now)] : holdAt(reference, now)
    }
    if (heldAt(next.positionMs, now)) {
      // 회차 끝 대기 — 차이·「동기화」를 내지 않고, 재생 중이면 다시 멈춘다(멈춘 위치 규칙보다 먼저).
      syncNeeded = false
      diffMs = null
      return playState(false)
    }
    if (!roomPlaying && !next.paused && next.positionMs >= reference) {
      return holdAt(reference, now)
    }
    return []
  }

  /**
   * 참가자 적용 표(§5, 더 큰 버전·지금 방·연결 중, 위에서부터 첫 맞는 줄). `completed` 줄은 `accept`가
   * 먼저 본다. 전체 맞춤은 `pendingAlign`으로 넘긴다. 비어 있던 전체 칸을 같은 버전으로 채운 상태도 본
   * 바뀜보다 큰 `changeVersion`이면 이 표를 탄다(케이스 119).
   */
  function applyTable(
    received: ReceivedState,
    src: SyncSource,
    outcome: StoreOutcome,
    previous: SyncPosition | null,
    now: Ms,
  ): Cmd[] {
    if (!judging()) return []
    // 미뤄 둔 전체 맞춤(입장·재연결 맞춤 상태)이 이 상태로 맞춘다 — 다른 줄을 겹쳐 내지 않는다.
    if (pendingAlign !== null) return []
    const state = received.state
    const episodeChanged =
      outcome === 'newer' &&
      previous !== null &&
      previous.episode.cowatchEpisodeId !== state.episode.cowatchEpisodeId
    if (episodeChanged) {
      pendingAlign = 'align'
      return []
    }
    if (received.kind === 'position') return []
    const { changeVersion, cause } = received.state
    const changed =
      changeVersion !== null &&
      (seenChangeVersion === null || changeVersion > seenChangeVersion)
    if (!changed) return []
    if (src === 'rest') {
      pendingAlign = 'align'
      return []
    }
    const matched = video(now) === 'match'
    const held = endHeld(now)
    const relaxes = cause === 'buffer' || cause === 'ad'
    if (cause === 'play' || (relaxes && state.playing)) {
      // 끝 대기로 붙잡힌 동안은 재생하지 않는다 — 「다음 화로」까지.
      return matched && !held ? playState(true) : []
    }
    if (cause === 'pause' || (relaxes && !state.playing)) {
      if (!matched) return []
      const mine = myPosition(now)
      if (mine === null || mine <= state.positionMs) return []
      // 붙잡힌 채 방도 선 안에서 멈췄으면 그 자리에 둔다(선 안 되감기 없음).
      if (held && heldAt(state.positionMs, now)) return []
      return holdAt(state.positionMs, now)
    }
    pendingAlign = 'align'
    return []
  }

  /** 완료 — 참가자가 재생 중이면 멈추고 그 방 판단과 방장 보고를 멈춘다. */
  function finishRoom(): Cmd[] {
    pendingAlign = null
    openDeferred = false
    settle = null
    syncingSinceMs = null
    syncNeeded = false
    diffMs = null
    const applies =
      participant() && current && connected() && closedReason === null
    return applies ? playState(false) : []
  }

  /** 안내 표시(§5) — 더 큰 버전이거나 빈 칸을 채운 전체 상태마다. */
  function noteHostSignals(state: SyncStateFull): void {
    if (state.hostReporting) {
      awaitingNewHost = false
      silenced = false
      return
    }
    const { cause, reportSeq } = state
    if (
      cause === 'host-changed' ||
      (reportSeq === null && cause !== null && cause !== 'silence')
    ) {
      awaitingNewHost = true
    }
    if (cause === 'silence' || reportSeq !== null) silenced = true
  }

  /**
   * 받은 상태 하나 — 전체 상태(방송·조회 응답)든 위치 상태(스냅샷 `sync`)든. 더 큰 버전이면 적용 표대로,
   * 같은 버전이면 비어 있던 전체 칸만 채운다.
   */
  function accept(
    received: ReceivedState,
    src: SyncSource,
    receivedAtMs: Ms,
    now: Ms,
  ): Cmd[] {
    const previous = store.position
    const outcome = store.accept(received, receivedAtMs)
    if (outcome === 'stale') return []
    // 재연결 스냅샷에 상태가 없어 기다리던 상태 — 버전과 관계없이 이 상태로 한 번 맞춘다.
    if (reconnectWait === 'state') alignAfterReconnect()
    if (outcome === 'same') return []
    const full = received.kind === 'full' ? received.state : null
    if (full !== null) {
      noteHostSignals(full)
      reporter.setInterval(full.reportIntervalMs, now)
    }
    if (outcome === 'newer') {
      const videoId = received.state.ott?.videoId ?? null
      if (opening !== null && opening.videoId !== videoId) opening = null
      // 방 회차가 「다음 화」로 연 회차로 바뀌었다 — 맞춤 없이 보고를 이어 간다.
      if (nextOpen !== null && nextOpen.videoId === videoId) {
        nextOpen = null
      }
    }
    if (completed()) return finishRoom()
    const cmds = participant()
      ? applyTable(received, src, outcome, previous, now)
      : []
    raiseSeen(full?.changeVersion ?? null)
    return cmds
  }

  /** 재연결 뒤 받은 상태로 전체 맞춤(방장은 첫 보고 맞춤)을 한 번 한다(§2 「입장·재연결 맞춤」). */
  function alignAfterReconnect(): void {
    reconnectWait = 'none'
    pendingAlign ??= 'align'
    announceAlign = true
  }

  // ── 방장 ──

  /** 보고를 멈추고 첫 보고 맞춤으로 — 예약된 `tick`·묶어 둔 바뀜·맞춤을 지운다. */
  function stopReporting(): void {
    hostPhase = 'aligning'
    alignCmdAtMs = null
    alignRetries = 0
    adWhileAligning = false
    startGuard = null
    reporter.stop()
  }

  /**
   * 첫 보고 맞춤이 4단계 명령을 새로 냈다 — 도착 대기(2,000ms)와 다시 내기 횟수를 처음부터 센다. 맞춤
   * 시작·맞는 영상으로 돌아와 3단계부터 하는 맞춤(`fullAlign`)과 광고 끝 다시 맞춤마다.
   */
  function restartAlignCount(now: Ms): void {
    alignCmdAtMs = now
    alignRetries = 0
    adWhileAligning = false
  }

  /** 첫 보고 맞춤을 시작한다(§2 「첫 보고 맞춤」 첫 줄의 경우들). */
  function startHostAlign(): void {
    stopReporting()
    pendingAlign ??= 'align'
  }

  function sendReport(cause: ReportCause, now: Ms): Cmd[] {
    const position = store.position
    if (position === null || report === null) return []
    const status = reporter.status
    const mine = Math.max(0, Math.round(myPosition(now) ?? 0))
    const positionMs = reporter.positionFor(report, mine)
    const seq = reporter.sent(now)
    if (cause === 'episode' && nextOpen !== null) {
      nextOpen = { ...nextOpen, reported: true, untilMs: now + OPENING_MS }
    }
    const skipped =
      cause === 'seek' && skip !== null && now <= skip.untilMs
        ? skip.kind
        : null
    if (cause === 'seek') skip = null
    // 방 OTT와 회차 코드(§2.6 · §3.4 표 4). 넷플릭스 방에만 옛 `netflixVideoId`를 같은 값으로 함께 싣는다.
    const provider = roomProvider()
    const { videoId } = report
    return [
      {
        to: 'server',
        body: {
          type: 'report',
          seq,
          hostVersion: facts.hostVersion,
          cowatchEpisodeId: position.episode.cowatchEpisodeId,
          provider,
          videoId,
          ...(provider === 'NETFLIX' ? { netflixVideoId: videoId } : {}),
          positionMs,
          status,
          cause,
          ...(skipped === null ? {} : { skip: skipped }),
        },
      },
    ]
  }

  /**
   * 첫 보고 맞춤의 도착 — 맞는 영상, 기준 ±1,000ms 안, 재생 여부가 방과 같음(광고 중 보고 제외). 끝 대기
   * 선 안에서 멈춘 보고는 기준이 가깝거나 선 이상이면 방이 흘러도 도착이다(`alignTo`가 남기는 자리).
   */
  function arrived(next: PlayerReport, now: Ms): boolean {
    const position = store.position
    if (position === null || video(now) !== 'match') return false
    if (next.adPlaying === true) return false
    const reference = referenceAt(now)
    const near = Math.abs(next.positionMs - reference) <= ALIGN_TOLERANCE_MS
    if (near && !next.paused === position.playing) return true
    const line = endHoldLine(now)
    return (
      line !== null &&
      next.paused &&
      next.positionMs >= line &&
      (near || reference >= line)
    )
  }

  /**
   * 첫 보고 맞춤 중 — 도착하면 `newhost`, 2,000ms 안에 오지 않으면 4단계 명령을 다시 낸다(맞춤 한 번에
   * `ALIGN_RETRY_MAX`회까지, 그 뒤는 도착만 기다림). 다시 내는 것은 맞는 영상일 때만이다. 그 밖이면 방
   * 회차를 다시 열지 않고 방 영상이 돌아오기를 기다린다 — 돌아오면 `receivePlayer`가 전체 맞춤 3단계부터
   * 다시 한다(§2 「첫 보고 맞춤」·「다른 회차·영상·링크 없음」).
   *
   * 광고 끝 다시 맞춤: 맞는 영상의 광고 중 보고 뒤 광고가 아닌 첫 보고가 도착이 아니면 2,000ms를 기다리지
   * 않고 4단계를 바로 다시 낸다 — 광고 없는 시작과 같이 이동은 기준 ±1,000ms 밖일 때만, 재생 상태 명령은
   * 낸다. 넷플릭스는 프리롤 광고가 끝나면 본편을 저절로 재생하므로 멈춘 방이면 멈춤 한 번으로 도착한다.
   */
  function alignStep(arrivedReport: PlayerReport | null, now: Ms): Cmd[] {
    const position = store.position
    if (pendingAlign !== null || alignCmdAtMs === null || position === null) {
      return []
    }
    if (arrivedReport !== null && arrived(arrivedReport, now)) {
      hostPhase = 'reporting'
      alignCmdAtMs = null
      reporter.begin()
      return sendReport('newhost', now)
    }
    const matched = video(now) === 'match'
    // 광고 중 보고가 오는 동안은 세지 않는다.
    if (arrivedReport?.adPlaying === true) {
      alignCmdAtMs = now
      if (matched) adWhileAligning = true
      return []
    }
    const afterAd = arrivedReport !== null && adWhileAligning
    if (arrivedReport !== null) adWhileAligning = false
    if (!matched) return []
    if (afterAd) {
      restartAlignCount(now)
      return alignTo(now, alignPosition(now) ?? referenceAt(now), false).cmds
    }
    if (now - alignCmdAtMs < SETTLE_MAX_MS) return []
    if (alignRetries >= ALIGN_RETRY_MAX) return []
    alignCmdAtMs = now
    alignRetries += 1
    return alignTo(now, alignPosition(now) ?? referenceAt(now), true).cmds
  }

  /** 보고 중 — 찬 묶음이나 n이 지난 `tick`을 보낸다. 「다음 화」로 연 회차는 `episode` 한 번. */
  function reportStep(arrivedReport: PlayerReport | null, now: Ms): Cmd[] {
    const seen = video(now)
    if (nextOpen !== null) {
      if (nextOpen.reported) return []
      const opened = nextOpen.videoId
      if (arrivedReport?.videoId === opened) {
        reporter.addCause('episode', now)
      }
      const onOpened = report?.videoId === opened
      if (seen !== 'match' && !onOpened) return []
    } else if (seen !== 'match') {
      // 탭 영상이 방 영상이 아니게 됨 — 보고를 멈추고 맞춤으로. 넷플릭스 방은 방 회차를 다시 열지 않는다.
      // 링크 방은 「다음 화」로 받지 않은 바뀜을 `revertStep`이 되돌린다(§2.8).
      stopReporting()
      return []
    }
    const cause = reporter.due(now)
    return cause === null ? [] : sendReport(cause, now)
  }

  /**
   * 「다음 화」 시작 맞춤(SD-40, §2 「다음 화」) — 연 회차 영상이 처음 오면 시작한다. 그 영상의 광고 아닌
   * 보고가 1,000ms를 넘으면(넷플릭스 이어보기) `player/seek` 0을 내고, 그 보고는 방장 보고에 쓰지 않는다
   * (`episode`·바뀜·`tick`도, 기대 위치에도 넣지 않음). 이때 낸 명령을 돌려주고, `null`이면 평소 보고
   * 판정으로 간다. 0 ±1,000ms 보고가 오면(도착) 끝난다. 2,000ms 안에 도착하지 않으면 다시 내고(광고 중
   * 보고 동안은 세지 않음) `ALIGN_RETRY_MAX`회 다시 낸 뒤 2,000ms에도 오지 않으면 끝내고 그때 위치로
   * 보고한다. 재생·멈춤 명령은 내지 않는다. 광고 중 보고는 지금처럼 보고한다(`episode` 포함).
   */
  function startStep(
    arrivedReport: PlayerReport | null,
    now: Ms,
  ): Cmd[] | null {
    if (report === null) return null
    if (
      nextOpen !== null &&
      !nextOpen.reported &&
      !nextOpen.guarded &&
      report.videoId === nextOpen.videoId
    ) {
      nextOpen = { ...nextOpen, guarded: true }
      startGuard = {
        videoId: report.videoId,
        seekAtMs: null,
        retries: 0,
      }
    }
    const guard = startGuard
    if (guard === null) return null
    const roomVideoId = store.position?.ott?.videoId ?? null
    if (nextOpen === null && roomVideoId !== guard.videoId) {
      // 연 회차를 잊었고 방 회차도 그 회차가 아니다 — 맞출 회차가 없다.
      startGuard = null
      return null
    }
    if (report.videoId !== guard.videoId) return null
    if (report.adPlaying === true) {
      if (guard.seekAtMs !== null) startGuard = { ...guard, seekAtMs: now }
      return null
    }
    if (report.positionMs <= ALIGN_TOLERANCE_MS) {
      startGuard = null
      return null
    }
    // 이어보기 위치 — 맞추는 동안은 연 회차를 잊지 않는다(`episode`를 보낸 뒤의 10,000ms는 그대로).
    if (nextOpen !== null && !nextOpen.reported) {
      nextOpen = { ...nextOpen, untilMs: now + OPENING_MS }
    }
    if (guard.seekAtMs !== null) {
      if (now - guard.seekAtMs < SETTLE_MAX_MS) return []
      if (guard.retries >= ALIGN_RETRY_MAX) {
        // 다시 내기를 다 냈다 — 다음 탭 보고에서 끝내고 그 보고로 평소대로 보고한다.
        if (arrivedReport === null) return []
        startGuard = null
        return null
      }
    }
    startGuard = {
      ...guard,
      seekAtMs: now,
      retries: guard.seekAtMs === null ? 0 : guard.retries + 1,
    }
    return [tab({ type: 'player/seek', positionMs: 0 })]
  }

  /**
   * 방장 회차 끝 대기 — 보고 중 탭이 선 안에서 재생하면 멈춘다. 그 재생 보고는 방장 보고에 넣지 않는다
   * (곧 되돌릴 재생으로 방이 재생 → 멈춤으로 깜박이지 않게). 멈춤은 평소 보고(`pause`)로 나간다. 첫 보고
   * 맞춤 중에는 맞춤(`alignTo`)이 끝 대기를 따른다.
   */
  function hostHold(next: PlayerReport, now: Ms): Cmd[] {
    if (!hostActive() || hostPhase !== 'reporting' || pendingAlign !== null) {
      return []
    }
    if (next.paused || !heldAt(next.positionMs, now)) return []
    hostHoldRepaused = true
    return [tab({ type: 'player/pause' })]
  }

  function hostStep(now: Ms): Cmd[] {
    if (!facts.amHost) return []
    const arrivedReport = reportArrived && !hostHoldRepaused ? report : null
    if (!hostActive()) {
      stopReporting()
      nextOpen = null
      if (arrivedReport !== null) reporter.observe(arrivedReport, now, false)
      return []
    }
    if (hostPhase === 'aligning') {
      if (arrivedReport !== null) reporter.observe(arrivedReport, now, false)
      return alignStep(arrivedReport, now)
    }
    const starting = startStep(arrivedReport, now)
    if (starting !== null) return starting
    if (arrivedReport !== null) {
      const collect =
        video(now) === 'match' || arrivedReport.videoId === nextOpen?.videoId
      reporter.observe(arrivedReport, now, collect)
      if (collect) judgeTvingSkip(arrivedReport, now)
    }
    return reportStep(arrivedReport, now)
  }

  /**
   * 링크 방 건너뛰기 판정(§2.9) — 방장 탭 보고가 이동(`JUMP_MS`)이면 이동 전 기대 위치와 보고 위치를 구간으로
   * 견준다. 구간은 칸마다 그 보고의 페이지 값(`pageOpeningSec`·`pageRecapSec`) 먼저, 없으면 방 링크 값
   * (SD-36, `skipRangesOf`) — 작품 조회가 없어도 페이지 구간이 있으면 판정한다. 종류가 정해지면 3,000ms
   * 안에 나가는 `seek` 보고에 싣고, 종류가 없는 이동이면 기억한 종류를 지운다. 구간 초는 보고에 싣지
   * 않는다(SD-37). 넷플릭스 방은 버튼 누름 길(SPEC-FDH-376) 그대로다.
   */
  function judgeTvingSkip(jumped: PlayerReport, now: Ms): void {
    const jump = reporter.takeJump()
    if (jump === null || !isLinkRoom()) return
    const ranges = skipRangesOf(jumped, roomLinkDetail())
    const kind = skipKindOf(jump.fromMs, jump.toMs, ranges)
    skip = kind === null ? null : { kind, untilMs: now + SKIP_WINDOW_MS }
  }

  // ── 흐름 ──

  /**
   * 재연결 스냅샷 대기 상한 — `ready`로 돌아온 지 `RECONNECT_SNAPSHOT_WAIT_MS`가 지나도 스냅샷이 없으면
   * 조회를 한 번 내고 그 응답(또는 그 뒤 처음 받은 상태)을 기다린다(FDH-234 SD-27).
   */
  function overdueSnapshot(now: Ms): Cmd[] {
    if (reconnectWait !== 'snapshot' || readyAgainAtMs === null) return []
    if (now - readyAgainAtMs < RECONNECT_SNAPSHOT_WAIT_MS) return []
    readyAgainAtMs = null
    snapshotOverdue = true
    reconnectWait = 'state'
    return [GET_SYNC]
  }

  /** 잠금 끔 — 방 상태를 처음 받을 때와 탭이 준비될 때 한 번씩. 켬은 보내지 않는다(SD-25). */
  function lockStep(): Cmd[] {
    if (!roleKnown || !lockOffDue) return []
    lockOffDue = false
    return [tab({ type: 'player/lock', on: false })]
  }

  /** 모든 입력 끝에 — 재연결 스냅샷 대기 상한, 미뤄 둔 맞춤, 방장 보고, 잠금 끔. */
  function flush(now: Ms): Cmd[] {
    if (closedReason !== null) return []
    const cmds: Cmd[] = [...overdueSnapshot(now)]
    if (pendingAlign !== null && judging()) {
      cmds.push(...fullAlign(now, pendingAlign))
    }
    cmds.push(...hostStep(now))
    cmds.push(...revertStep(now))
    cmds.push(...titleStep())
    cmds.push(...lockStep())
    reportArrived = false
    hostHoldRepaused = false
    return cmds
  }

  function expire(now: Ms): void {
    if (opening !== null && now >= opening.untilMs) opening = null
    if (nextOpen !== null && now >= nextOpen.untilMs) nextOpen = null
    if (syncingSinceMs !== null && now - syncingSinceMs >= SYNCING_MAX_MS) {
      syncingSinceMs = null
    }
  }

  function run(now: Ms, step: () => Cmd[]): Cmd[] {
    if (closedReason !== null) return []
    expire(now)
    const cmds = step()
    return [...cmds, ...flush(now)]
  }

  function close(reason: ClosedReason, now: Ms): void {
    pendingAlign = null
    settle = null
    syncingSinceMs = null
    stopReporting()
    nextOpen = null
    closedReason = reason
    closedView = buildView(now)
  }

  function perform(action: SyncAction, now: Ms): Cmd[] {
    switch (action.a) {
      case 'resync':
        // 방장은 「동기화」가 없다(SD-4).
        if (participant() && judging()) pendingAlign = 'resync'
        return []
      case 'openRoomEpisode':
        return openRoomEpisode(now, video(now))
      case 'reconnect':
        return [{ to: 'link', op: 'reconnect' }]
      case 'nextEpisode':
        if (!canNext(now) || titleId === null || titleWant === 'next') {
          return []
        }
        if (titleWant === 'links') {
          // 링크용 조회를 기다리는 중 — 새 조회 없이 그 응답을 「다음 화」로 쓴다(§2.5).
          titleWant = 'next'
          return []
        }
        titleWant = 'next'
        return [{ to: 'rest', op: 'get-title', cowatchTitleId: titleId }]
    }
  }

  /**
   * 링크 방 링크용 작품 조회(§2.5) — 작품 ID를 처음 받을 때, 그리고 방 회차가 받아 둔 조회에 없는 회차로
   * 바뀔 때 한 번. 넷플릭스 방은 「다음 화」 때만 낸다.
   */
  function titleStep(): Cmd[] {
    if (!isLinkRoom() || titleId === null || titleWant !== null) return []
    const episodeId = store.position?.episode.cowatchEpisodeId ?? null
    if (titleAskedId !== titleId) return askTitleLinks(titleId, episodeId)
    if (episodeId === null || episodeId === titleAskedEpisodeId) return []
    const firstKnown = titleAskedEpisodeId === null
    titleAskedEpisodeId = episodeId
    // 조회를 낸 뒤 처음 안 회차 — 받아 둔 조회에 있거나 조회가 실패했으면 다시 내지 않는다.
    const missing =
      heldTitle === null
        ? !firstKnown
        : episodeOf(heldTitle, episodeId) === null
    return missing ? askTitleLinks(titleId, episodeId) : []
  }

  function askTitleLinks(id: number, episodeId: number | null): Cmd[] {
    titleAskedId = id
    titleAskedEpisodeId = episodeId
    titleWant = 'links'
    return [{ to: 'rest', op: 'get-title', cowatchTitleId: id }]
  }

  /**
   * 작품 조회 응답 — 받아 두고(TVING 방 링크 길이·구간), 「다음 화」로 낸 조회면 시즌·화 순서에서 방 회차
   * 다음 회차들 중 방 OTT 링크가 있는 첫 회차(`nextLinkOf`)를 방장 탭에 열고 그 회차를 10,000ms 기억한다
   * (§2 「다음 화」 · SPEC-FDH-409-extension §2.5). 실패(`null`)는 받아 둔 조회를 덮지 않는다.
   */
  function receiveTitle(title: TitleEpisodes | null, now: Ms): Cmd[] {
    const want = titleWant
    titleWant = null
    if (title !== null) heldTitle = title
    if (want !== 'next') return []
    const position = store.position
    if (title === null || position === null) return []
    if (!hostActive() || hostPhase !== 'reporting' || nextOpen !== null) {
      return []
    }
    const target = nextLinkOf(
      title,
      position.episode.cowatchEpisodeId,
      roomProvider(),
    )
    if (target === null) return []
    nextOpen = {
      videoId: target.videoId,
      untilMs: now + OPENING_MS,
      reported: false,
      guarded: false,
    }
    return [{ to: 'open-tab', url: target.url }]
  }

  function receivePlayer(message: TabToPanel, now: Ms): Cmd[] {
    heardFromTab = true
    // 막힌 입력 알림은 받아도 쓰지 않는다(§2 「넷플릭스 잠금」).
    if (message.type === 'player/blocked') return []
    // 방장이 누른 넷플릭스 「다음 화」 버튼 — 싱크 바 「다음 화」와 같다. 누를 수 없으면(참가자 포함)
    // `perform`이 명령 없이 버린다(§2 「다음 화」, SD-38).
    if (message.type === 'player/next-pressed') {
      return perform({ a: 'nextEpisode' }, now)
    }
    // 방장이 누른 넷플릭스 건너뛰기 버튼 — 3초 안에 나가는 `seek` 보고에 싣는다(SPEC-FDH-376 §2).
    if (message.type === 'player/skip-pressed') {
      skip =
        hostActive() && hostPhase === 'reporting'
          ? { kind: message.kind, untilMs: now + SKIP_WINDOW_MS }
          : null
      return []
    }
    if (message.type === 'player/lost') {
      // 같은 못 찾음이 거듭 와도 처음 받은 시각을 지킨다.
      lostSinceMs ??= now
      report = null
      return []
    }
    if (
      isLinkRoom() &&
      message.adPlaying !== true &&
      isShortEnd(message, roomLinkDetail()?.runtimeMs ?? null)
    ) {
      // 짧은 끝(TVING 미리보기 끝, §2.7 · SD-4) — 못 찾음처럼 받는다. 「다시 찾기」, 방장은 보고를 멈춘다.
      // 광고 중 보고는 아니다 — 쿠팡플레이 프리롤 광고는 본편과 같은 `<video>`에서 30초로 끝난다(계약 §8).
      lostSinceMs ??= now
      report = null
      return []
    }
    const before = video(now)
    // 링크 방 앱 안 다음 화(§2.8) — 바뀌기 직전 `my(now)`·90%로 판정하고, 받으면 회차를 열지 않고 「다음 화」로
    // 연 회차로 기억한다. 그 뒤는 「다음 화」 흐름(시작 맞춤 SD-40, `episode` 보고) 그대로다.
    const appNext = before === 'match' && acceptsAppNext(message, now)
    lostSinceMs = null
    report = message
    reportAtMs = now
    reportArrived = true
    if (appNext) {
      nextOpen = {
        videoId: message.videoId,
        untilMs: now + OPENING_MS,
        reported: false,
        guarded: false,
      }
    }
    if (opening !== null && message.videoId === opening.videoId) {
      opening = null
    }
    const returned = video(now) === 'match' && before !== 'match'
    if (facts.amHost) {
      // 방장은 판정하지 않는다. 맞춤 중 방 영상이 돌아오면 그 보고로 전체 맞춤 3단계부터.
      if (returned && hostPhase === 'aligning') pendingAlign ??= 'align'
      return hostHold(message, now)
    }
    if (returned) {
      // 영상이 방 영상으로 돌아옴(첫 보고·회차를 연 뒤 포함) — 이 보고로 전체 맞춤.
      pendingAlign ??= 'align'
      return []
    }
    // 미뤄 둔 맞춤이 있으면 그 맞춤이 이 보고를 쓴다.
    return pendingAlign === null ? judge(message, now) : []
  }

  /** 가진 것보다 큰 버전인가(상태가 없으면 참). */
  function isNewer(position: SyncPosition): boolean {
    const held = store.position
    return held === null || position.syncVersion > held.syncVersion
  }

  /**
   * 방 스냅샷(§2 「상태 받기」·「입장·재연결 맞춤」). `sync`는 위치 상태로만 받는다 — 모양이 틀리면
   * `sync`가 없는 것으로 본다. 스냅샷 하나로 부르는 조회는 많아야 한 번이다.
   */
  function receiveSnapshot(event: RoomSnapshotEvent, now: Ms): Cmd[] {
    const title = parseSnapshotTitleId(event.snapshot)
    if (title !== null) titleId = title
    snapshotProvider = parseSnapshotProvider(event.snapshot)
    const position = event.sync === null ? null : parseSyncPosition(event.sync)
    const acceptPosition = (): Cmd[] =>
      position === null
        ? []
        : accept(
            { kind: 'position', state: position },
            'snapshot',
            event.receivedAtMs,
            now,
          )
    switch (event.reason) {
      case 'requested': {
        // 다시 받은 스냅샷 — 새 버전이면 기준만 고치고 전체 칸을 비운 뒤 조회 1회(SD-17).
        const fetch = position !== null && isNewer(position)
        const cmds = acceptPosition()
        return fetch ? [GET_SYNC, ...cmds] : cmds
      }
      case 'watch':
        // 입장 — `sync`가 없어도 조회 1회. 전체 칸은 그 응답으로 받는다(SD-17).
        return [GET_SYNC, ...acceptPosition()]
      case 'resubscribed':
      case 'rejoined': {
        if (snapshotOverdue) {
          // 상한을 넘겨 조회한 뒤 늦게 온 이번 재연결의 스냅샷 — 조회는 다시 내지 않는다. 조회 응답보다
          // 먼저 오면 기다리던 상태로 맞추고, 뒤에 오면 새 버전일 때만 전체 맞춤(케이스 136·138).
          snapshotOverdue = false
          const waiting = reconnectWait === 'state'
          const newer = position !== null && isNewer(position)
          const cmds = acceptPosition()
          if (!waiting && newer && participant() && judging()) {
            pendingAlign ??= 'align'
          }
          return cmds
        }
        // 재연결은 `sync`가 없어도 조회 1회 — 전체 칸을 받는다.
        const cmds = [GET_SYNC, ...acceptPosition()]
        // 재연결은 같은 버전이어도 맞춘다(SD-4). 상태가 없으면 그 뒤 처음 받은 상태로 맞춘다.
        if (position !== null) alignAfterReconnect()
        else reconnectWait = 'state'
        return cmds
      }
    }
  }

  const engine: SyncEngine = {
    applyState(state, src, now) {
      return run(now, () => accept({ kind: 'full', state }, src, now, now))
    },
    onPlayer(message, now) {
      return run(now, () => {
        if (message.type !== 'ready') return receivePlayer(message, now)
        // 탭이 (다시) 붙었다 — 못 찾음을 풀고 그 탭의 첫 보고를 기다린다(finding).
        heardFromTab = true
        lostSinceMs = null
        report = null
        lockOffDue = true
        // 방장은 첫 보고 맞춤부터. 「다음 화」로 연 회차가 뜬 것이면 그대로 기다린다.
        if (facts.amHost && !nextOpenActive(now)) startHostAlign()
        return []
      })
    },
    onRoom(next, now) {
      if (closedReason !== null) return []
      const previous = facts
      facts = next
      if (next.closed !== null) {
        close(next.closed, now)
        return []
      }
      return run(now, () => {
        if (!roleKnown) {
          roleKnown = hasRoomState(next)
          if (roleKnown) lockOffDue = true
          // 처음 받은 방 상태에서 방장 — 입장이다(`becameHostAtMs` 없음).
          if (next.amHost) startHostAlign()
        } else if (!previous.amHost && next.amHost) {
          becameHostAtMs = now
          startHostAlign()
        } else if (previous.amHost && !next.amHost) {
          // 방장이 아니게 됨 — 예약·묶음·맞춤을 바로 지우고 그 뒤 보고·맞춤 명령을 내지 않는다.
          stopReporting()
          nextOpen = null
          // 「다음 화」 조회는 잊는다 — 응답이 와도 받아 두기만 한다.
          if (titleWant === 'next') titleWant = null
          pendingAlign = null
          settle = null
        }
        const lostLink =
          previous.connection === 'ready' && next.connection !== 'ready'
        if (lostLink) {
          // 다시 ready가 되어도 재연결 스냅샷을 받을 때까지는 끊기기 전 상태로 맞추지 않는다.
          reconnectWait = 'snapshot'
          readyAgainAtMs = null
          snapshotOverdue = false
        }
        const readyAgain =
          previous.connection !== 'ready' && next.connection === 'ready'
        if (readyAgain && reconnectWait === 'snapshot') readyAgainAtMs = now
        return []
      })
    },
    onSnapshot(event, now) {
      return run(now, () => receiveSnapshot(event, now))
    },
    onTitle(title, now) {
      return run(now, () => receiveTitle(title, now))
    },
    setCurrent(next, now) {
      if (next === current) return []
      return run(now, () => {
        current = next
        if (next) {
          pendingAlign ??= 'align'
          announceAlign = true
          return []
        }
        pendingAlign = null
        openDeferred = false
        settle = null
        syncingSinceMs = null
        return []
      })
    },
    setPanelVisible(next, now) {
      if (next === panelVisible) return []
      return run(now, () => {
        panelVisible = next
        if (next && openDeferred) {
          // 숨은 동안 미룬 회차 열기 — 이 입력 끝(`flush`)의 맞춤이 지금 방 회차를 한 번 연다.
          openDeferred = false
          pendingAlign ??= 'align'
        }
        return []
      })
    },
    act(action, now) {
      return run(now, () => perform(action, now))
    },
    tick(now) {
      return run(now, () => [])
    },
    view(now) {
      return closedView === null
        ? buildView(now)
        : { ...closedView, nowMs: now }
    },
  }

  if (facts.closed !== null) {
    close(facts.closed, createdAtMs)
    return { engine, cmds: [] }
  }
  return { engine, cmds: flush(createdAtMs) }
}
