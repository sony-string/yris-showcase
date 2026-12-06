import type { TabToPanel } from '@/sync/engine/schemas'
import type { Ms, ReportCause, ReportStatus } from '@/sync/engine/types'

/**
 * 방장 보고 판정(SPEC-FDH-233-sync-engine §2 「방장 보고」 · §5 「방장 보고 판정」, ARCH §5.1·§5.6).
 *
 * 순수 모듈이다. 탭 보고를 받아 보낼 `status`와 바뀜 `cause`를 정하고, 바뀜을 최소 간격으로 묶고, n초
 * `tick`을 예약하고, 순번 `seq`를 센다. 언제 보고하는지(방장·지금 방·연결·맞는 영상·첫 보고 맞춤)는
 * 엔진이 정하고, 이 모듈은 엔진이 「보고 중」일 때 넘긴 바뀜만 모은다. 결과를 기다리지 않는다 — 보낸
 * 것으로 셈하고 다시 보내지 않는다.
 */

type PlayerReport = Extract<TabToPanel, { type: 'player/state' }>

/** 보고 사이 최소 간격. 그 안의 바뀜은 묶어 마지막 탭 값으로 한 번 보낸다(초당 4, 계약 1-4 상한 밑). */
export const REPORT_GAP_MS = 250
/** 버퍼링이 이보다 길게 이어져야 `BUFFERING`(SD-26). */
export const BUFFERING_AFTER_MS = 1_000
/** `seeking` 거짓 보고가 기대 위치와 이보다 크게 다르면 `seek`. */
export const JUMP_MS = 1_500
/** n을 받은 적이 없을 때. */
export const DEFAULT_REPORT_INTERVAL_MS = 5_000
/** 받은 n을 자르는 범위. */
export const MIN_REPORT_INTERVAL_MS = 1_000
export const MAX_REPORT_INTERVAL_MS = 60_000

export interface HostReporter {
  /** 마지막 탭 보고의 `status`(§5 「방장 보고 판정」 표). */
  readonly status: ReportStatus
  /** 지금 쓰는 n(자른 값). */
  readonly intervalMs: number
  /**
   * 탭 보고 하나. 기대 위치·버퍼링 시간·광고 전 위치는 늘 따라가고, `collect`가 참이면(보고 중이고
   * 맞는 영상) 직전 보고 대비 바뀜을 묶음에 넣는다.
   */
  observe(report: PlayerReport, now: Ms, collect: boolean): void
  /** 엔진이 정한 바뀜(「다음 화」로 연 회차 영상 `episode`)을 묶음에 넣는다. */
  addCause(cause: ReportCause, now: Ms): void
  /**
   * 지금 보낼 `cause` — 찬 묶음이 먼저, 없으면 n이 지난 `tick`. 보낼 것이 없으면 `null`. 묶음의
   * `status` 바뀜은 이때 직전 보고 대비로 센다 — 되돌아왔으면 빼고, 남은 바뀜이 없으면 묶음을 지운다.
   */
  due(now: Ms): ReportCause | null
  /** 첫 보고(`newhost`) 전에 — 순번을 처음으로 돌린다. */
  begin(): void
  /** 보냈다. 그 `seq`를 돌려주고 다음 `tick`을 이때부터 다시 센다. */
  sent(now: Ms): number
  /** 보고를 멈춘다 — 예약된 `tick`과 묶어 둔 바뀜을 지운다. */
  stop(): void
  /** 서버 n(`reportIntervalMs`). 바뀌면 다음 `tick` = min(원래 예정, 지금 + 새 n). */
  setInterval(ms: number, now: Ms): void
  /** 보고 `positionMs` — 광고 중이면 그 영상의 광고 전 마지막 위치(없으면 0), 아니면 `fallback`. */
  positionFor(report: PlayerReport, fallback: number): number
  /**
   * 마지막 `observe`가 이동으로 본 보고의 이동 전 기대 위치와 보고 위치. 이동이 아니었으면 `null`. 읽으면
   * 지운다(TVING 건너뛰기 판정, SPEC-FDH-409-extension §2.9 · §3.5).
   */
  takeJump(): { fromMs: number; toMs: number } | null
}

function clampInterval(ms: number): number {
  return Math.min(
    MAX_REPORT_INTERVAL_MS,
    Math.max(MIN_REPORT_INTERVAL_MS, Math.round(ms)),
  )
}

/** `status`가 바뀐 원인(§5 표 앞 네 줄, 첫 맞는 줄). */
function statusCause(from: ReportStatus, to: ReportStatus): ReportCause {
  if (to === 'AD' || from === 'AD') return 'ad'
  if (to === 'PAUSED' || to === 'ENDED') return 'pause'
  if (to === 'PLAYING') return 'play'
  return 'buffer'
}

export function createHostReporter(): HostReporter {
  // ── 탭 보고 따라가기 ──
  let status: ReportStatus = 'PLAYING'
  let previous: PlayerReport | null = null
  /**
   * 기대 위치의 기준 — `seeking`·광고가 아닌 마지막 보고. 이동 중 보고가 이미 목표 위치를 실어 와도
   * 이동이 끝난 보고를 이동 전 위치와 견주게 한다.
   */
  let anchor: {
    videoId: string
    positionMs: number
    atMs: Ms
    flowing: boolean
  } | null = null
  let bufferingSinceMs: Ms | null = null
  /** 광고 전 마지막 위치(영상별). */
  let beforeAd: { videoId: string; positionMs: number } | null = null
  /** 마지막 `observe`가 이동으로 본 보고(`takeJump`). */
  let lastJump: { fromMs: number; toMs: number } | null = null

  // ── 보내기 ──
  let seq = 0
  let lastSentAtMs: Ms | null = null
  let lastSentStatus: ReportStatus | null = null
  let nextTickAtMs: Ms | null = null
  /**
   * 묶어 둔 바뀜. `causes`는 `status`가 아닌 바뀜(`seek`·`episode`)만 담는다. `status` 바뀜은 보낼 때
   * 직전 보고 대비로 센다 — 250ms 안에 원래대로 돌아온 바뀜이 보낼 `status`와 어긋나지 않게.
   */
  let pending: { causes: Set<ReportCause>; dueAtMs: Ms } | null = null
  let intervalMs = DEFAULT_REPORT_INTERVAL_MS

  function statusOf(report: PlayerReport, now: Ms): ReportStatus {
    if (report.adPlaying === true) return 'AD'
    if (report.ended) return 'ENDED'
    if (report.paused) return 'PAUSED'
    const buffering =
      bufferingSinceMs !== null && now - bufferingSinceMs > BUFFERING_AFTER_MS
    return buffering ? 'BUFFERING' : 'PLAYING'
  }

  /** 이동이면 이동 전 기대 위치와 보고 위치, 아니면 `null`. */
  function jumpOf(
    report: PlayerReport,
    now: Ms,
  ): { fromMs: number; toMs: number } | null {
    // 광고 중 보고와 광고가 끝난 첫 보고, 이동 중 보고, 영상이 바뀐 보고는 견주지 않는다.
    if (report.seeking || report.adPlaying === true) return null
    if (previous?.adPlaying === true) return null
    if (anchor === null || anchor.videoId !== report.videoId) return null
    const expected =
      anchor.positionMs + (anchor.flowing ? now - anchor.atMs : 0)
    return Math.abs(report.positionMs - expected) > JUMP_MS
      ? { fromMs: expected, toMs: report.positionMs }
      : null
  }

  /** 묶음을 연다(이미 있으면 그대로). 직전 보고 뒤 250ms가 차야 보낸다. */
  function hold(now: Ms): Set<ReportCause> {
    if (pending === null) {
      const earliest =
        lastSentAtMs === null ? now : lastSentAtMs + REPORT_GAP_MS
      pending = { causes: new Set(), dueAtMs: Math.max(now, earliest) }
    }
    return pending.causes
  }

  function addCause(cause: ReportCause, now: Ms): void {
    hold(now).add(cause)
  }

  /** 찬 묶음의 `cause` — 직전 보고 대비 `status` 바뀜과 다른 바뀜을 모아 묶기 규칙으로 하나를 고른다. */
  function bundled(causes: ReadonlySet<ReportCause>): ReportCause | null {
    const all = new Set(causes)
    if (lastSentStatus !== null && status !== lastSentStatus) {
      all.add(statusCause(lastSentStatus, status))
    }
    if (all.size === 0) return null
    if (all.size === 1) return [...all][0] ?? null
    return all.has('episode') ? 'episode' : 'seek'
  }

  return {
    get status() {
      return status
    },
    get intervalMs() {
      return intervalMs
    },
    observe(report, now, collect) {
      const ad = report.adPlaying === true
      // 이동 중 버퍼링은 버퍼링 시간에 넣지 않는다 — 이동이 끝난 보고부터 다시 센다.
      const buffering = report.buffering && !report.seeking && !report.paused
      if (!buffering || ad) bufferingSinceMs = null
      else bufferingSinceMs ??= now
      const next = statusOf(report, now)
      const jump = jumpOf(report, now)
      const isJump = jump !== null
      lastJump = jump
      if (!ad) {
        beforeAd = {
          videoId: report.videoId,
          positionMs: report.positionMs,
        }
      }
      if (!ad && !report.seeking) {
        anchor = {
          videoId: report.videoId,
          positionMs: report.positionMs,
          atMs: now,
          flowing: !report.paused && !report.buffering,
        }
      }
      previous = report
      status = next
      if (!collect) return
      // `status` 바뀜은 묶음만 연다 — 그 `cause`는 보낼 때 직전 보고 대비로 센다.
      if (lastSentStatus !== null && next !== lastSentStatus) hold(now)
      if (isJump) addCause('seek', now)
    },
    addCause,
    due(now) {
      if (pending !== null) {
        if (now < pending.dueAtMs) return null
        const cause = bundled(pending.causes)
        if (cause !== null) return cause
        // 묶은 바뀜이 모두 되돌아왔다 — 보낼 것이 없다.
        pending = null
      }
      if (nextTickAtMs !== null && now >= nextTickAtMs) return 'tick'
      return null
    },
    begin() {
      seq = 0
      pending = null
      lastSentStatus = null
    },
    sent(now) {
      seq += 1
      lastSentAtMs = now
      lastSentStatus = status
      nextTickAtMs = now + intervalMs
      pending = null
      return seq
    },
    stop() {
      pending = null
      nextTickAtMs = null
      lastSentStatus = null
    },
    setInterval(ms, now) {
      const next = clampInterval(ms)
      if (next === intervalMs) return
      intervalMs = next
      if (nextTickAtMs !== null) {
        nextTickAtMs = Math.min(nextTickAtMs, now + next)
      }
    },
    positionFor(report, fallback) {
      if (report.adPlaying !== true) return fallback
      return beforeAd?.videoId === report.videoId ? beforeAd.positionMs : 0
    },
    takeJump() {
      const jump = lastJump
      lastJump = null
      return jump
    },
  }
}
