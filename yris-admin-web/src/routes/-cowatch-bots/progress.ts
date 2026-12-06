import type { CowatchBotProgress, CowatchBotRun } from '@/schemas/cowatch-bots'

/**
 * 위치 외삽·남은 시간·보고 끊김 (SPEC-FDH-307-admin-fe §3.3).
 *
 * 화면은 20초마다 받는다. 그 사이는 마지막 보고(`run.lastReportAt`) 뒤 지난 시간을 더해 시계처럼
 * 흘린다 — 운영 중이고 연결됐고 보고가 끊기지 않은 때만. 다시 붙는 중이거나 보고가 끊기면 받은 위치에
 * 멈춘다. 회차 길이를 넘지 않는다.
 */

/** 이보다 오래 보고가 없으면 끊김으로 본다(US-4.2). */
export const STALE_REPORT_MS = 60_000

export interface ShownPosition {
  shownMs: number
  lengthMs: number
  remainingMs: number
  /** 진행 바 너비 0~1. */
  ratio: number
}

type RunClock = Pick<CowatchBotRun, 'status' | 'lastReportAt'>

/** 운영 중·새 방 여는 중인데 마지막 보고가 60초를 넘었다. `OFF`는 보지 않는다. */
export function isReportStale(run: RunClock, now: number): boolean {
  if (run.status !== 'RUNNING' && run.status !== 'OPENING') return false
  if (run.lastReportAt === null) return false
  const at = Date.parse(run.lastReportAt)
  if (Number.isNaN(at)) return false
  return now - at > STALE_REPORT_MS
}

export function shownPosition(
  run: RunClock,
  progress: CowatchBotProgress,
  now: number,
): ShownPosition {
  const lengthMs = progress.episodeLengthMs
  const reportedAt =
    run.lastReportAt === null ? Number.NaN : Date.parse(run.lastReportAt)
  const elapsed = Number.isNaN(reportedAt) ? 0 : Math.max(0, now - reportedAt)
  const flowing =
    run.status === 'RUNNING' &&
    progress.connection === 'CONNECTED' &&
    !isReportStale(run, now)
  const shownMs = flowing
    ? Math.min(lengthMs, progress.positionMs + elapsed)
    : progress.positionMs
  const remainingMs = Math.max(0, lengthMs - shownMs)
  const ratio = lengthMs <= 0 ? 0 : Math.min(1, Math.max(0, shownMs / lengthMs))
  return { shownMs, lengthMs, remainingMs, ratio }
}

/** 남은 시간 — 「n분 m초」, 1분 미만이면 「m초」, 초가 0이면 「n분」. */
export function formatRemaining(remainingMs: number): string {
  const seconds = Math.max(0, Math.floor(remainingMs / 1000))
  const m = Math.floor(seconds / 60)
  const s = seconds % 60
  if (m === 0) return `${s}초`
  return s === 0 ? `${m}분` : `${m}분 ${s}초`
}
