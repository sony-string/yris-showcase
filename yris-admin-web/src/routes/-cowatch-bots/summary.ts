import { hasPlayableLink } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type { CowatchEpisode } from '@/schemas/cowatch-titles'
import { ottRuntimeSec } from './ott'

/**
 * 한 바퀴 요약·회차 길이 (SPEC-FDH-307-admin-fe §3.3).
 *
 * 회차 길이 식은 봇 서버와 같다(ARCH §5 ① 공통 조각 주석) — 달라지면 요약이 실제 한 바퀴와 어긋난다. 도는
 * 회차와 길이는 봇 OTT 기준이다(SPEC-FDH-409-bot §2 회차 길이: TVING은 TVING 링크 초 → 회차 러닝타임).
 */

/** 러닝타임이 없는 회차를 치는 길이(초) — 24분. */
export const FALLBACK_RUNTIME_SEC = 1440
/** 회차 끝을 앞당겨도 남기는 최소 길이(초). */
export const MIN_EPISODE_SEC = 60
/** 회차 끝 앞당기기 상한(초) — admin-be §3.2 `END_TRIM_RANGE`와 같다. */
export const MAX_END_TRIM_SEC = 180

/** 러닝타임이 없는 회차 — null이거나 0 이하. */
export function lacksRuntime(runtimeSec: number | null): boolean {
  return runtimeSec === null || runtimeSec <= 0
}

/** `L = max(60, (runtimeSec ?? 1440) − endTrimSec)` 초. `runtimeSec`이 null이거나 0 이하면 1,440. */
export function episodeLengthSec(
  runtimeSec: number | null,
  endTrimSec: number,
): number {
  const runtime =
    runtimeSec === null || runtimeSec <= 0 ? FALLBACK_RUNTIME_SEC : runtimeSec
  return Math.max(MIN_EPISODE_SEC, runtime - endTrimSec)
}

type SummaryEpisode = Pick<
  CowatchEpisode,
  'cowatchEpisodeId' | 'runtimeSec' | 'links'
>

export interface RoundSummary {
  /** 시작~끝(둘 포함) 중 봇 OTT 링크가 있는 회차 수. */
  playable: number
  /** 구간 회차 수 − 도는 회차 수. */
  skipped: number
  /** 도는 회차 길이의 최소·최대(초). 도는 회차가 없으면 null. */
  minLengthSec: number | null
  maxLengthSec: number | null
  /** 한 바퀴 합(초). */
  totalSec: number
  /** 도는 회차 중 러닝타임이 없어 24분으로 친 회차 수. */
  missingRuntime: number
}

/**
 * 작품 회차 순서(`episodes` 배열 순서)로 시작~끝 구간을 잘라 요약한다. 시작·끝이 작품에 없거나
 * 시작이 끝보다 뒤면 null — 그 경우 칸 오류가 따로 뜬다. 도는 회차는 봇 OTT(`provider`) 링크가 있는 회차다.
 */
export function roundSummary(
  episodes: readonly SummaryEpisode[],
  startId: number,
  endId: number,
  endTrimSec: number,
  provider: Provider,
): RoundSummary | null {
  const from = episodes.findIndex((e) => e.cowatchEpisodeId === startId)
  const to = episodes.findIndex((e) => e.cowatchEpisodeId === endId)
  if (from < 0 || to < 0 || from > to) return null
  const range = episodes.slice(from, to + 1)
  const playable = range.filter((episode) => hasPlayableLink(episode, provider))
  const runtimes = playable.map((episode) => ottRuntimeSec(episode, provider))
  const lengths = runtimes.map((runtimeSec) =>
    episodeLengthSec(runtimeSec, endTrimSec),
  )
  return {
    playable: playable.length,
    skipped: range.length - playable.length,
    minLengthSec: lengths.length === 0 ? null : Math.min(...lengths),
    maxLengthSec: lengths.length === 0 ? null : Math.max(...lengths),
    totalSec: lengths.reduce((sum, length) => sum + length, 0),
    missingRuntime: runtimes.filter(lacksRuntime).length,
  }
}

function pad(value: number) {
  return String(value).padStart(2, '0')
}

/** 위치·길이 표기 — `mm:ss`, 60분이 넘으면 `h:mm:ss`. */
export function formatClock(totalSeconds: number): string {
  const seconds = Math.max(0, Math.floor(totalSeconds))
  const h = Math.floor(seconds / 3600)
  const m = Math.floor((seconds % 3600) / 60)
  const s = seconds % 60
  if (h > 0) return `${h}:${pad(m)}:${pad(s)}`
  return `${pad(m)}:${pad(s)}`
}

/** 화당 길이 — 최소~최대, 같으면 하나. */
export function formatLengthRange(min: number, max: number): string {
  return min === max
    ? formatClock(min)
    : `${formatClock(min)}~${formatClock(max)}`
}

/** 한 바퀴 — 「약 H시간 M분」, 1시간 미만이면 「약 M분」, 초는 버린다. */
export function formatRoundTotal(totalSec: number): string {
  const minutes = Math.floor(totalSec / 60)
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return h > 0 ? `약 ${h}시간 ${m}분` : `약 ${m}분`
}

/** 대기 안내 시점 — 60초부터 「n분 전」·「n분 m초 전」, 그 아래는 「n초 전」. */
export function formatLeadBefore(leadSec: number): string {
  const seconds = Math.max(0, Math.floor(leadSec))
  if (seconds < 60) return `${seconds}초 전`
  const m = Math.floor(seconds / 60)
  const s = seconds % 60
  return s === 0 ? `${m}분 전` : `${m}분 ${s}초 전`
}
