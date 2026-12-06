import { LOST_GRACE_MS, STATE_INTERVAL_MS } from '@/player/netflix-labels'
import type {
  PageSegments,
  PlayerPlatform,
  PlayerTime,
} from '@/player/platform'
import type { TabToPanelMessage } from '@/schemas/player-messages'

/**
 * 찾기·유예·주기 틱·이벤트·`player/state` 만들기(SPEC-FDH-234-ext-player §2 「찾기」·「읽기」 ·
 * §3.3 · §5.1 · LD-10 · SPEC-FDH-409-extension §2.2).
 *
 * 넷플릭스·TVING은 페이지를 다시 읽지 않고 주소만 바꾸므로 틱마다 주소와 `<video>` 요소를 다시 본다.
 * 회차 코드·영상 요소·본편 시각·광고·페이지 구간은 OTT부(`PlayerPlatform` ①②③⑤⑩)에서 받는다. 페이지에서
 * 읽는 것은 `location.pathname`·`<video>`의 재생 값·OTT부가 보는 표지·TVING 페이지 데이터 다섯 칸뿐이다
 * (NFR-8 · NFR-2 · SD-37). 페이지 구간(⑩)은 찾음이 되거나 찾음인 채 회차 코드가 바뀔 때 한 번만 읽고, 그
 * 코드로 찾음인 동안 틱마다 싣는다 — 틱마다 다시 읽지 않는다(SPEC-FDH-409-extension §2.2 · §3.10).
 *
 * 넷플릭스 본편 위치·길이는 `<video>` 값이 아니다 — 광고형 계정에서 `currentTime`에는 광고 시간이 섞이고
 * `duration`은 늘어나는 값이다(실측 R280-67). 넷플릭스 시각을 읽는 방식은 [비공개] 플랫폼 내부 구현이라
 * 공개 저장소에서 제외했습니다. 시각을 받지 못하면 `<video>` 값으로 대신하지 않고 찾는 중으로 둔다.
 * TVING은 `<video>` 값이 시각이다(LD-6).
 */

export type PlayerPhase = 'rest' | 'searching' | 'found' | 'lost'

export type PlayerStateMessage = Extract<
  TabToPanelMessage,
  { type: 'player/state' }
>

/** 틱을 기다리지 않고 곧바로 보고하는 `<video>` 이벤트. `loadedmetadata`는 찾음 판정을 앞당긴다. */
const VIDEO_EVENTS = [
  'play',
  'pause',
  'seeking',
  'seeked',
  'waiting',
  'playing',
  'ended',
  'loadedmetadata',
] as const

/** `HAVE_FUTURE_DATA` — 이보다 낮으면 재생 중이라도 불러오는 중이다. */
const HAVE_FUTURE_DATA = 3

/** `duration`을 ms 정수로. `NaN`·`Infinity`·0이면 0 — 찾음이 아니다. */
export function durationMsOf(video: HTMLVideoElement): number {
  const { duration } = video
  if (!Number.isFinite(duration) || duration <= 0) return 0
  return Math.round(duration * 1000)
}

/**
 * §3.3 칸 산식. 찾음일 때만 부른다. 위치·길이는 OTT부 시각(넷플릭스 [비공개]·TVING `<video>`),
 * 재생 값은 `<video>`, `adPlaying`은 OTT부 광고 판정(FDH-280, TVING은 늘 거짓 — LD-16). 페이지 구간
 * (SPEC-FDH-409-extension §3.4 표 1)은 `null`인 구간의 키를 뺀다.
 */
export function buildPlayerState(
  video: HTMLVideoElement,
  videoId: string,
  time: PlayerTime,
  adPlaying: boolean,
  segments: PageSegments | null = null,
): PlayerStateMessage {
  const { paused, ended } = video
  const opening = segments?.openingSec ?? null
  const recap = segments?.recapSec ?? null
  return {
    type: 'player/state',
    videoId,
    positionMs: time.positionMs,
    durationMs: time.durationMs,
    paused,
    ended,
    seeking: video.seeking,
    buffering: !paused && !ended && video.readyState < HAVE_FUTURE_DATA,
    adPlaying,
    ...(opening === null ? {} : { pageOpeningSec: [opening[0], opening[1]] }),
    ...(recap === null ? {} : { pageRecapSec: [recap[0], recap[1]] }),
  }
}

export interface VideoWatcherOptions {
  doc: Document
  win: Window
  now: () => number
  /** OTT부 — 회차 코드(①)·영상 요소(②)·광고(⑤)·페이지 구간(⑩). */
  platform: Pick<
    PlayerPlatform,
    'watchVideoId' | 'findVideo' | 'isAd' | 'pageSegments'
  >
  /** 본편 위치·길이(③, 시험은 대역). 받지 못했으면 `null`. */
  readTime: (video: HTMLVideoElement | null) => PlayerTime | null
  /** 찾음이 되거나 찾음인 채 회차 코드가 바뀌었을 때, 틱·이벤트 때. */
  onState(state: PlayerStateMessage): void
  /** 못 찾음으로 들어갈 때 한 번. */
  onLost(): void
  /** 판정마다 — 주소의 회차 코드(재생 화면이 아니면 `null`)와 찾음 여부. 회차 막기가 쓴다. */
  onObserve(watchVideoId: string | null, found: boolean): void
  /** 틱마다 판정·보고 뒤. 카운트다운 누르기가 쓴다. */
  onTick(): void
}

export interface VideoWatcher {
  /** 쉼 → 판정 시작. 주기 타이머와 `<video>` 이벤트를 건다. */
  start(): void
  /** → 쉼. 타이머·이벤트를 모두 뗀다. */
  stop(): void
  /**
   * 틱을 기다리지 않고 지금 다시 판정한다(쉼이면 하지 않는다). 전이로 무언가 보냈으면 `true`.
   * 마지막 틱 뒤 `<video>`가 바뀌었을 수 있으니(src 재설정으로 길이가 빔 등) 답·명령 전에 부른다.
   */
  refresh(): boolean
  phase(): PlayerPhase
  /** 찾음일 때 지금 값. 아니면 `null`. */
  currentState(): PlayerStateMessage | null
  /** 찾음일 때 그 `<video>`. 아니면 `null`. */
  foundVideo(): HTMLVideoElement | null
}

export function createVideoWatcher(options: VideoWatcherOptions): VideoWatcher {
  const { doc, win, now, platform } = options

  let phase: PlayerPhase = 'rest'
  /** 이벤트를 건 요소(문서 순서 첫 `<video>`). */
  let video: HTMLVideoElement | null = null
  /** 찾음일 때의 회차 코드. */
  let foundId: string | null = null
  /** `foundId`로 찾음이 될 때 한 번 읽은 페이지 구간(⑩). 찾음이 아니면 `null`. 두 구간만 둔다(§5.2). */
  let segments: PageSegments | null = null
  /** 마지막 판정 때 읽은 본편 시각. 찾음이면 늘 있다. */
  let time: PlayerTime | null = null
  let searchingSince = 0
  /** 유예를 넘겨 못 찾음이 된 주소 — 같은 주소에서는 다시 찾는 중으로 가지 않는다(lost 반복 없음). */
  let lostByGracePath: string | null = null
  let interval: ReturnType<typeof setInterval> | null = null
  let graceTimer: ReturnType<typeof setTimeout> | null = null

  /** 페이지 구간(⑩). OTT부가 던져도 구간 없음으로 본다 — `player/state`는 그대로 나간다(케이스 80). */
  function readSegments(videoId: string): PageSegments | null {
    try {
      return platform.pageSegments(doc, videoId)
    } catch {
      return null
    }
  }

  function clearGrace(): void {
    if (graceTimer !== null) clearTimeout(graceTimer)
    graceTimer = null
  }

  function rebind(next: HTMLVideoElement | null): void {
    if (video) {
      for (const type of VIDEO_EVENTS)
        video.removeEventListener(type, handleVideoEvent)
    }
    video = next
    if (next) {
      for (const type of VIDEO_EVENTS)
        next.addEventListener(type, handleVideoEvent)
    }
  }

  function decide(path: string, watchId: string | null): PlayerPhase {
    if (watchId === null) {
      lostByGracePath = null
      return 'lost'
    }
    // LD-10 찾음 = 재생 화면 주소 + 메타데이터 있는 `<video>` + 본편 시각을 받음(FDH-280).
    if (video && durationMsOf(video) > 0 && time !== null) {
      lostByGracePath = null
      return 'found'
    }
    if (phase === 'lost' && lostByGracePath === path) return 'lost'
    if (phase !== 'searching') {
      searchingSince = now()
      clearGrace()
      graceTimer = setTimeout(evaluateAndReport, LOST_GRACE_MS)
      return 'searching'
    }
    if (now() - searchingSince >= LOST_GRACE_MS) {
      lostByGracePath = path
      return 'lost'
    }
    return 'searching'
  }

  function stateNow(): PlayerStateMessage | null {
    if (phase !== 'found' || !video || foundId === null || time === null) {
      return null
    }
    return buildPlayerState(video, foundId, time, platform.isAd(doc), segments)
  }

  function report(): void {
    const state = stateNow()
    if (state) options.onState(state)
  }

  /** 주소·요소를 다시 보고 상태를 정한다. 전이로 무언가 보냈으면 `true`. */
  function evaluate(): boolean {
    const path = win.location.pathname
    const watchId = platform.watchVideoId(path)
    const element = platform.findVideo(doc)
    if (element !== video) rebind(element)
    time = options.readTime(element)

    const previous = phase
    const previousId = foundId
    phase = decide(path, watchId)
    foundId = phase === 'found' ? watchId : null
    if (phase !== 'searching') clearGrace()

    options.onObserve(watchId, phase === 'found')

    if (phase === 'found' && (previous !== 'found' || previousId !== foundId)) {
      // 찾음이 되거나 찾음인 채 회차 코드가 바뀜 — 페이지 구간을 이때 한 번만 읽는다(§2.2 · §3.10).
      segments = foundId === null ? null : readSegments(foundId)
      report()
      return true
    }
    if (phase !== 'found') segments = null
    if (phase === 'lost' && previous !== 'lost') {
      options.onLost()
      return true
    }
    return false
  }

  function evaluateAndReport(): void {
    if (phase === 'rest') return
    if (!evaluate()) report()
  }

  function tick(): void {
    evaluateAndReport()
    options.onTick()
  }

  function handleVideoEvent(event: Event): void {
    // 요소가 바뀐 뒤 옛 요소에서 온 이벤트는 보고하지 않는다(케이스 15).
    if (event.currentTarget !== video) return
    evaluateAndReport()
  }

  return {
    start() {
      if (phase !== 'rest') return
      interval = setInterval(tick, STATE_INTERVAL_MS)
      evaluate()
    },
    stop() {
      if (interval !== null) clearInterval(interval)
      interval = null
      clearGrace()
      rebind(null)
      phase = 'rest'
      foundId = null
      segments = null
      time = null
      lostByGracePath = null
    },
    refresh: () => (phase === 'rest' ? false : evaluate()),
    phase: () => phase,
    currentState: stateNow,
    foundVideo: () => (phase === 'found' ? video : null),
  }
}
