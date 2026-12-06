import { createSyncEngine } from '@/sync/engine/sync-engine'
import type {
  SyncPosition,
  SyncStateFull,
  TabToPanel,
  TitleEpisodes,
} from '@/sync/engine/schemas'
import type {
  Cmd,
  Ms,
  ReportBody,
  RoomFacts,
  RoomSnapshotEvent,
  SyncEngine,
} from '@/sync/engine/types'

/**
 * 싱크 엔진 U 시험 고정값(SPEC-FDH-233-sync-engine §4 고정값).
 *
 * 방 5화 525 `ott.videoId` "81234567"(시작 회차), 6화 526 "81234568", 4화 "81234566", 7화 527
 * "81234569". 작품 `cowatchTitleId` 77(방 스냅샷 `anime`). 방장 버전 3. 내 `durationMs` 1,485,000.
 * v = 1,790,769,600,123. `reportIntervalMs` 5,000 · `hostGraceMs` 60,000 · `hostReporting` 참.
 * 시험 파일에서만 쓴다.
 */

export const V = 1_790_769_600_123
export const DURATION_MS = 1_485_000
export const TITLE_ID = 77
export const HOST_VERSION = 3
/** 12:04 · 14:30 · 14:52 */
export const AT_12_04 = 724_000
export const AT_14_30 = 870_000
export const AT_14_52 = 892_000

/** n화 — `cowatchEpisodeId` 520+n, 넷플릭스 영상 ID 81234562+n. */
export function videoOf(n: number): string {
  return String(81_234_562 + n)
}

export function urlOf(n: number): string {
  return `https://www.netflix.com/watch/${videoOf(n)}`
}

/** n화 회차·링크 칸. */
export function onEpisode(
  n: number,
): Pick<SyncStateFull, 'episode' | 'ott' | 'finalEpisode'> {
  return {
    episode: { cowatchEpisodeId: 520 + n, season: 1, episode: n },
    ott: {
      provider: 'NETFLIX',
      videoId: videoOf(n),
      url: urlOf(n),
      urlStatus: 'OK',
    },
    finalEpisode: false,
  }
}

// ── TVING 방 고정값(SPEC-FDH-409-extension §4 「U 방 R」·「U 방 N」) ──

/**
 * 방 R — TVING 방, 회차 4127, 방 링크 `E003278306`·1,446초·오프닝 [0, 11]·요약 null, 4128 `E000000002`, 4129
 * `E000000003`, 작품 17. 탭 `<video>` 1,446.445초(1,446,445ms).
 */
export const TVING_TITLE_ID = 17
export const TVING_DURATION_MS = 1_446_445
export const TVING_RUNTIME_SEC = 1_446
export const TVING_VIDEO: Record<number, string> = {
  4127: 'E003278306',
  4128: 'E000000002',
  4129: 'E000000003',
}

export function tvingUrlOf(cowatchEpisodeId: number): string {
  return `https://www.tving.com/player/${TVING_VIDEO[cowatchEpisodeId]}`
}

/** 방 R n화(4126+n) 회차·링크 칸. */
export function onTvingEpisode(
  n: number,
): Pick<SyncStateFull, 'episode' | 'ott' | 'finalEpisode'> {
  const cowatchEpisodeId = 4126 + n
  return {
    episode: { cowatchEpisodeId, season: 1, episode: n },
    ott: {
      provider: 'TVING',
      videoId: TVING_VIDEO[cowatchEpisodeId] ?? null,
      url: tvingUrlOf(cowatchEpisodeId),
      urlStatus: 'OK',
    },
    finalEpisode: false,
  }
}

/** 방 R 전체 상태 — 1화 PLAYING, 그 밖은 `state()` 기본. */
export function tvingState(
  overrides: Partial<SyncStateFull> = {},
): SyncStateFull {
  return state({ ...onTvingEpisode(1), ...overrides })
}

/** 방 R 스냅샷 본문 — 작품 17, `provider` TVING. */
export const TVING_SNAPSHOT_BODY = {
  anime: { cowatchTitleId: TVING_TITLE_ID },
  provider: 'TVING',
}

type TitleLinkPatch = {
  runtimeSec?: number | null
  openingSec?: [number, number] | null
  recapSec?: [number, number] | null
}

/**
 * 방 R 작품 조회 — 1기 1~3화(4127~4129). 1화는 NETFLIX `81234567`(1,560초) + TVING 링크, 2·3화는 TVING
 * 링크만. 1화 TVING 링크 칸은 `first`로 바꾼다.
 */
export function tvingTitle(first: TitleLinkPatch = {}): TitleEpisodes {
  const tvingLink = (cowatchEpisodeId: number, patch: TitleLinkPatch = {}) => ({
    provider: 'TVING' as const,
    videoId: TVING_VIDEO[cowatchEpisodeId] ?? '',
    url: tvingUrlOf(cowatchEpisodeId),
    runtimeSec: TVING_RUNTIME_SEC,
    openingSec: null,
    recapSec: null,
    ...patch,
  })
  return {
    seasons: [
      {
        number: 1,
        episodes: [
          {
            cowatchEpisodeId: 4127,
            number: 1,
            netflixVideoId: '81234567',
            netflixUrl: 'https://www.netflix.com/watch/81234567',
            urlStatus: 'OK',
            runtimeSec: 1_560,
            links: [
              {
                provider: 'NETFLIX',
                videoId: '81234567',
                url: 'https://www.netflix.com/watch/81234567',
                runtimeSec: 1_560,
                openingSec: null,
                recapSec: null,
              },
              tvingLink(4127, { openingSec: [0, 11], ...first }),
            ],
          },
          ...[4128, 4129].map((cowatchEpisodeId) => ({
            cowatchEpisodeId,
            number: cowatchEpisodeId - 4126,
            netflixVideoId: null,
            netflixUrl: null,
            urlStatus: 'MISSING',
            runtimeSec: TVING_RUNTIME_SEC,
            links: [tvingLink(cowatchEpisodeId)],
          })),
        ],
      },
    ],
  }
}

/** 방 R 탭 보고 — 1화 `E003278306`, 길이 1,446,445ms, 재생 중. */
export function tvingReport(
  positionMs: number,
  overrides: Partial<Omit<PlayerReport, 'type'>> = {},
): PlayerReport {
  return report(positionMs, {
    videoId: TVING_VIDEO[4127],
    durationMs: TVING_DURATION_MS,
    ...overrides,
  })
}

// ── TVING 영화 방 고정값(FDH-409 SD-40 — 영화는 1기 1화 회차 하나라 늘 종료 회차) ──

/**
 * 방 M — TVING 영화 방, 작품 18, 회차 4200(1기 1화), 방 링크 `M000369589`·4,334초·구간 null(11-17 실측
 * 「[극장판] 앙상블 스타즈!! Road to Show!!」). 탭 `<video>` 4,334,000ms.
 */
export const TVING_MOVIE_TITLE_ID = 18
export const TVING_MOVIE_EPISODE_ID = 4200
export const TVING_MOVIE_VIDEO = 'M000369589'
export const TVING_MOVIE_URL = `https://www.tving.com/player/${TVING_MOVIE_VIDEO}`
export const TVING_MOVIE_RUNTIME_SEC = 4_334
export const TVING_MOVIE_DURATION_MS = 4_334_000

/** 방 M 전체 상태 — 영화 회차 PLAYING·종료 회차, 그 밖은 `state()` 기본. */
export function tvingMovieState(
  overrides: Partial<SyncStateFull> = {},
): SyncStateFull {
  return state({
    episode: {
      cowatchEpisodeId: TVING_MOVIE_EPISODE_ID,
      season: 1,
      episode: 1,
    },
    ott: {
      provider: 'TVING',
      videoId: TVING_MOVIE_VIDEO,
      url: TVING_MOVIE_URL,
      urlStatus: 'OK',
    },
    finalEpisode: true,
    ...overrides,
  })
}

/** 방 M 스냅샷 본문 — 작품 18, `provider` TVING. */
export const TVING_MOVIE_SNAPSHOT_BODY = {
  anime: { cowatchTitleId: TVING_MOVIE_TITLE_ID },
  provider: 'TVING',
}

/** 방 M 작품 조회 — 1기 1화(4200) 하나, TVING 영화 링크만. */
export function tvingMovieTitle(): TitleEpisodes {
  return {
    seasons: [
      {
        number: 1,
        episodes: [
          {
            cowatchEpisodeId: TVING_MOVIE_EPISODE_ID,
            number: 1,
            netflixVideoId: null,
            netflixUrl: null,
            urlStatus: 'MISSING',
            runtimeSec: TVING_MOVIE_RUNTIME_SEC,
            links: [
              {
                provider: 'TVING',
                videoId: TVING_MOVIE_VIDEO,
                url: TVING_MOVIE_URL,
                runtimeSec: TVING_MOVIE_RUNTIME_SEC,
                openingSec: null,
                recapSec: null,
              },
            ],
          },
        ],
      },
    ],
  }
}

/** 방 M 탭 보고 — `M000369589`, 길이 4,334,000ms, 재생 중. */
export function tvingMovieReport(
  positionMs: number,
  overrides: Partial<Omit<PlayerReport, 'type'>> = {},
): PlayerReport {
  return report(positionMs, {
    videoId: TVING_MOVIE_VIDEO,
    durationMs: TVING_MOVIE_DURATION_MS,
    ...overrides,
  })
}

// ── 쿠팡플레이 방 고정값(cowatch-extension#66 계약 §8 — TVING 방 R 꼴) ──

/**
 * 방 C — 쿠팡플레이 방, 회차 5127(시즌 2 1화), 방 링크 주술회전 시즌 2 1화 UUID·1,440초·구간 null, 5128·5129는
 * 꼴만 맞춘 UUID, 작품 27. 탭 `<video>` 1,436.034초(1,436,034ms) — 링크 길이와 다르다(실측).
 */
export const COUPANG_PLAY_TITLE_ID = 27
export const COUPANG_PLAY_DURATION_MS = 1_436_034
export const COUPANG_PLAY_RUNTIME_SEC = 1_440
export const COUPANG_PLAY_VIDEO: Record<number, string> = {
  5127: '21d1ec6a-7c50-402e-acda-8bf722bf65af',
  5128: '00000000-0000-4000-8000-000000000002',
  5129: '00000000-0000-4000-8000-000000000003',
}

export function coupangPlayUrlOf(cowatchEpisodeId: number): string {
  return `https://www.coupangplay.com/play/${COUPANG_PLAY_VIDEO[cowatchEpisodeId]}/episode`
}

/** 방 C n화(5126+n) 회차·링크 칸. */
export function onCoupangPlayEpisode(
  n: number,
): Pick<SyncStateFull, 'episode' | 'ott' | 'finalEpisode'> {
  const cowatchEpisodeId = 5126 + n
  return {
    episode: { cowatchEpisodeId, season: 2, episode: n },
    ott: {
      provider: 'COUPANG_PLAY',
      videoId: COUPANG_PLAY_VIDEO[cowatchEpisodeId] ?? null,
      url: coupangPlayUrlOf(cowatchEpisodeId),
      urlStatus: 'OK',
    },
    finalEpisode: false,
  }
}

/** 방 C 전체 상태 — 1화 PLAYING, 그 밖은 `state()` 기본. */
export function coupangPlayState(
  overrides: Partial<SyncStateFull> = {},
): SyncStateFull {
  return state({ ...onCoupangPlayEpisode(1), ...overrides })
}

/** 방 C 스냅샷 본문 — 작품 27, `provider` COUPANG_PLAY. */
export const COUPANG_PLAY_SNAPSHOT_BODY = {
  anime: { cowatchTitleId: COUPANG_PLAY_TITLE_ID },
  provider: 'COUPANG_PLAY',
}

/** 방 C 작품 조회 — 시즌 2 1~3화(5127~5129), 쿠팡플레이 링크만(구간 null). */
export function coupangPlayTitle(): TitleEpisodes {
  return {
    seasons: [
      {
        number: 2,
        episodes: [5127, 5128, 5129].map((cowatchEpisodeId) => ({
          cowatchEpisodeId,
          number: cowatchEpisodeId - 5126,
          netflixVideoId: null,
          netflixUrl: null,
          urlStatus: 'MISSING',
          runtimeSec: COUPANG_PLAY_RUNTIME_SEC,
          links: [
            {
              provider: 'COUPANG_PLAY' as const,
              videoId: COUPANG_PLAY_VIDEO[cowatchEpisodeId] ?? '',
              url: coupangPlayUrlOf(cowatchEpisodeId),
              runtimeSec: COUPANG_PLAY_RUNTIME_SEC,
              openingSec: null,
              recapSec: null,
            },
          ],
        })),
      },
    ],
  }
}

/** 방 C 탭 보고 — 1화, 길이 1,436,034ms, 재생 중. */
export function coupangPlayReport(
  positionMs: number,
  overrides: Partial<Omit<PlayerReport, 'type'>> = {},
): PlayerReport {
  return report(positionMs, {
    videoId: COUPANG_PLAY_VIDEO[5127],
    durationMs: COUPANG_PLAY_DURATION_MS,
    ...overrides,
  })
}

/** 바뀜 cause — 방송의 `changeVersion`이 그 방송의 `syncVersion`이 된다(§4 고정값). */
const CHANGE_CAUSES = new Set([
  'play',
  'pause',
  'seek',
  'buffer',
  'ad',
  'episode',
  'newhost',
])

/**
 * 전체 상태 하나(방송 payload·조회 응답). 기본은 5화 v PLAYING 12:04, `cause` null. `changeVersion`은
 * 따로 주지 않으면 바뀜 cause면 그 `syncVersion`, 그 밖이면 v(가진 값 그대로)다. 스냅샷 `sync`로 넣을
 * 때는 `snapshot()`이 여섯 칸만 남긴다.
 */
export function state(overrides: Partial<SyncStateFull> = {}): SyncStateFull {
  const status = overrides.status ?? 'PLAYING'
  const syncVersion = overrides.syncVersion ?? V
  const cause = overrides.cause ?? null
  return {
    ...onEpisode(5),
    status,
    playing: status === 'PLAYING',
    positionMs: AT_12_04,
    referenceAt: '2026-09-30T12:00:00.130Z',
    syncVersion,
    completed: false,
    changeVersion: cause !== null && CHANGE_CAUSES.has(cause) ? syncVersion : V,
    reportSeq: 1,
    reportIntervalMs: 5_000,
    hostReporting: true,
    hostGraceMs: 60_000,
    cause,
    ...overrides,
  }
}

/** 위치 상태의 여섯 칸(공유 타입 `SyncState`, 계약 4-1·6-2). */
const POSITION_KEYS = [
  'episode',
  'playing',
  'positionMs',
  'referenceAt',
  'syncVersion',
  'ott',
] as const satisfies readonly (keyof SyncPosition)[]

/**
 * 스냅샷 `sync` 모양 — 받은 값에서 여섯 칸만 남긴다(있는 칸만). 전체 상태를 그대로 스냅샷에 넣으면
 * 서버가 주지 않는 재생 상태·완료·종료 회차가 엔진에 새어 들어가 그 칸을 조회로 채우지 않는 잘못을
 * 가린다.
 */
export function positionOf(sync: object): Partial<SyncPosition> {
  const source = sync as Record<string, unknown>
  return Object.fromEntries(
    POSITION_KEYS.filter((key) => key in source).map((key) => [
      key,
      source[key],
    ]),
  )
}

type PlayerReport = Extract<TabToPanel, { type: 'player/state' }>

/** 「보고 p」 — 맞는 영상(5화), 위치 p, 재생 중, `ended` 거짓. */
export function report(
  positionMs: number,
  overrides: Partial<Omit<PlayerReport, 'type'>> = {},
): PlayerReport {
  return {
    type: 'player/state',
    videoId: videoOf(5),
    positionMs,
    durationMs: DURATION_MS,
    paused: false,
    ended: false,
    seeking: false,
    buffering: false,
    ...overrides,
  }
}

export const LOST = { type: 'player/lost' } as const
export const READY = { type: 'ready' } as const

export function facts(overrides: Partial<RoomFacts> = {}): RoomFacts {
  return {
    connection: 'ready',
    amHost: false,
    hostDisplay: { nickname: '영표', nicknameCode: '000412' },
    hostVersion: HOST_VERSION,
    hostOnline: true,
    hostAwaySince: null,
    closed: null,
    ...overrides,
  }
}

/** 방 스냅샷 본문(계약 4-1)에서 엔진이 읽는 칸 — 작품 ID 77. */
export const SNAPSHOT_BODY = { anime: { cowatchTitleId: TITLE_ID } }

/** 방 스냅샷 이벤트. `sync`가 객체면 여섯 칸만 남긴다(`positionOf`). */
export function snapshot(
  sync: object | null,
  reason: RoomSnapshotEvent['reason'] = 'watch',
  receivedAtMs: Ms = 0,
  body: unknown = SNAPSHOT_BODY,
): RoomSnapshotEvent {
  return {
    reason,
    snapshot: body,
    sync: sync === null ? null : positionOf(sync),
    receivedAtMs,
  }
}

/** 작품 조회 응답 — 1기 1~12화, n화 `cowatchEpisodeId` 520+n, 모두 링크 있음. 바꿀 화만 `patch`로. */
export function title(
  patch: Record<
    number,
    Partial<TitleEpisodes['seasons'][number]['episodes'][number]>
  > = {},
): TitleEpisodes {
  return {
    seasons: [
      {
        number: 1,
        episodes: Array.from({ length: 12 }, (_, index) => {
          const n = index + 1
          return {
            cowatchEpisodeId: 520 + n,
            number: n,
            netflixVideoId: videoOf(n),
            netflixUrl: urlOf(n),
            urlStatus: 'OK',
            ...patch[n],
          }
        }),
      },
    ],
  }
}

export interface EngineSetup {
  host?: boolean
  current?: boolean
  connection?: RoomFacts['connection']
  now?: Ms
  /** 입장 스냅샷 본문(기본 `SNAPSHOT_BODY` — 작품 77, `provider` 없음). TVING 방은 `TVING_SNAPSHOT_BODY`. */
  snapshotBody?: unknown
  /** 입장 조회 뒤 넣을 작품 조회 응답(TVING 방 링크용 조회의 응답). */
  title?: TitleEpisodes | null
  /** 입장 맞춤 보고의 칸(기본은 방 영상·`DURATION_MS`). */
  report?: Partial<Omit<PlayerReport, 'type'>>
}

export interface StartedEngine {
  engine: SyncEngine
  /** 만들 때 나온 명령. */
  created: Cmd[]
  /** 지금 방 상태 사본 — 고쳐서 `engine.onRoom`에 다시 넣는다. */
  roomFacts: RoomFacts
}

/** 엔진 하나를 만든다. 상태도 보고도 아직 없다. */
export function startEngine(setup: EngineSetup = {}): StartedEngine {
  const roomFacts = facts({
    amHost: setup.host ?? false,
    connection: setup.connection ?? 'ready',
  })
  const { engine, cmds } = createSyncEngine({
    facts: roomFacts,
    current: setup.current ?? true,
    now: setup.now ?? 0,
  })
  return { engine, created: cmds, roomFacts }
}

/**
 * 입장 맞춤까지 마친 엔진 — t=`at`에 입장 스냅샷(`room`의 여섯 칸)을 받고, 같은 순간 기준 위치에 있는
 * 맞는 영상 보고(방이 PLAYING이면 재생 중, 아니면 멈춤)가 온 뒤, 입장 조회 응답(`room` 전체 칸)으로
 * 전체 칸을 채운다. 방장이면 그 보고가 첫 보고 맞춤의 도착이라 `newhost`(`seq` 1)를 보내고 보고 중이
 * 된다. 그동안 나온 명령은 `created`에 모은다.
 */
export function alignedEngine(
  room: SyncStateFull = state(),
  setup: EngineSetup & { at?: Ms } = {},
): StartedEngine {
  const at = setup.at ?? 0
  const started = startEngine({ ...setup, now: setup.now ?? at })
  const cmds = [
    ...started.created,
    ...started.engine.onSnapshot(
      snapshot(room, 'watch', at, setup.snapshotBody ?? SNAPSHOT_BODY),
      at,
    ),
    ...started.engine.onPlayer(
      report(room.positionMs, {
        paused: room.status !== 'PLAYING',
        ...onEpisodeReport(room),
        ...setup.report,
      }),
      at,
    ),
    ...started.engine.applyState(room, 'rest', at),
    ...(setup.title === undefined
      ? []
      : started.engine.onTitle(setup.title, at)),
  ]
  return { ...started, created: cmds }
}

/**
 * 입장 맞춤까지 마친 방 R 엔진 — TVING 스냅샷 본문, 탭 길이 1,446,445ms, 링크용 작품 조회 응답(기본
 * `tvingTitle()`)까지 받는다.
 */
export function alignedTvingEngine(
  room: SyncStateFull = tvingState(),
  setup: EngineSetup & { at?: Ms } = {},
): StartedEngine {
  return alignedEngine(room, {
    snapshotBody: TVING_SNAPSHOT_BODY,
    title: tvingTitle(),
    ...setup,
    report: { durationMs: TVING_DURATION_MS, ...setup.report },
  })
}

/** 입장 맞춤까지 마친 방 M 엔진 — 영화 스냅샷 본문, 탭 길이 4,334,000ms, 영화 작품 조회 응답까지 받는다. */
export function alignedTvingMovieEngine(
  room: SyncStateFull = tvingMovieState(),
  setup: EngineSetup & { at?: Ms } = {},
): StartedEngine {
  return alignedEngine(room, {
    snapshotBody: TVING_MOVIE_SNAPSHOT_BODY,
    title: tvingMovieTitle(),
    ...setup,
    report: { durationMs: TVING_MOVIE_DURATION_MS, ...setup.report },
  })
}

function onEpisodeReport(room: SyncStateFull): Partial<PlayerReport> {
  const videoId = room.ott?.videoId
  return videoId == null ? {} : { videoId: videoId }
}

/**
 * 입장 맞춤까지 마친 방 C 엔진 — 쿠팡플레이 스냅샷 본문, 탭 길이 1,436,034ms, 링크용 작품 조회 응답(기본
 * `coupangPlayTitle()`)까지 받는다.
 */
export function alignedCoupangPlayEngine(
  room: SyncStateFull = coupangPlayState(),
  setup: EngineSetup & { at?: Ms } = {},
): StartedEngine {
  return alignedEngine(room, {
    snapshotBody: COUPANG_PLAY_SNAPSHOT_BODY,
    title: coupangPlayTitle(),
    ...setup,
    report: { durationMs: COUPANG_PLAY_DURATION_MS, ...setup.report },
  })
}

// ── 명령 고르기 ──

export function tabCmds(cmds: Cmd[]): Cmd[] {
  return cmds.filter((cmd) => cmd.to === 'tab')
}

/** 보낸 방장 보고 본문만 차례로. */
export function reports(cmds: Cmd[]): ReportBody[] {
  const bodies: ReportBody[] = []
  for (const cmd of cmds) if (cmd.to === 'server') bodies.push(cmd.body)
  return bodies
}

/** 보낸 보고의 `cause`만 차례로. */
export function causes(cmds: Cmd[]): ReportBody['cause'][] {
  return reports(cmds).map((body) => body.cause)
}

/** 잠금 명령의 값만 차례로. */
export function locks(cmds: Cmd[]): boolean[] {
  const values: boolean[] = []
  for (const cmd of cmds) {
    if (cmd.to === 'tab' && cmd.msg.type === 'player/lock') {
      values.push(cmd.msg.on)
    }
  }
  return values
}

export const seek = (positionMs: number): Cmd => ({
  to: 'tab',
  msg: { type: 'player/seek', positionMs },
})
export const PLAY: Cmd = { to: 'tab', msg: { type: 'player/play' } }
export const PAUSE: Cmd = { to: 'tab', msg: { type: 'player/pause' } }
export const lock = (on: boolean): Cmd => ({
  to: 'tab',
  msg: { type: 'player/lock', on },
})
export const openTab = (n: number): Cmd => ({ to: 'open-tab', url: urlOf(n) })
export const GET_SYNC: Cmd = { to: 'rest', op: 'get-sync' }
export const GET_TITLE: Cmd = {
  to: 'rest',
  op: 'get-title',
  cowatchTitleId: TITLE_ID,
}

/**
 * 엔진에 같은 탭 보고를 `from`부터 `to`까지(둘 다 포함) `every`ms마다 넣고 나온 명령을 모은다. 보고
 * 위치는 `at(t)`. 250ms 결선 틱처럼 그 사이 `tick`도 부른다.
 */
export function feed(
  engine: SyncEngine,
  from: Ms,
  to: Ms,
  at: (t: Ms) => Partial<Omit<PlayerReport, 'type'>> & { positionMs: number },
  every = 250,
): Cmd[] {
  const cmds: Cmd[] = []
  for (let t = from; t <= to; t += every) {
    const { positionMs, ...rest } = at(t)
    cmds.push(...engine.onPlayer(report(positionMs, rest), t))
  }
  return cmds
}
