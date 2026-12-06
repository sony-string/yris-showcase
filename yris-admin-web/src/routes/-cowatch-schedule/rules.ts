import { hasPlayableLink } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type { CowatchEpisode } from '@/schemas/cowatch-titles'
import type { CowatchScheduleSlot } from '@/schemas/cowatch-schedule'
import { ottRuntimeSec } from '../-cowatch-bots/ott'

/**
 * 편성 규칙 — 서버 규칙(10-29 사용자 결정)을 화면이 미리 거르려고 비춘다. 최종 판정은 서버다.
 *
 * 규칙의 수는 이 파일 하나에만 둔다 — 화면과 목이 같은 값을 읽어야 서버 규칙이 바뀔 때 한 곳만 고친다.
 * KST는 서머타임이 없어 UTC+9 고정이고, 9시간은 30분의 배수라 UTC 밀리초로 30분 정렬을 보면 KST 정렬과 같다.
 */

const MINUTE_MS = 60_000

/** 편성 칸 하나 — 시작 시각은 KST :00·:30만 된다. */
export const SCHEDULE_CELL_MS = 30 * MINUTE_MS
/** 시작은 지금부터 이만큼보다 더 남아야 한다 — 정확히 5분이면 거절이다. */
export const SCHEDULE_MIN_LEAD_MS = 5 * MINUTE_MS
/** 봇이 시작 이만큼 전에 방을 연다. 운영 편성은 그 전까지만 지울 수 있다(서버는 `opensAt`으로 준다). */
export const SCHEDULE_ROOM_OPEN_LEAD_MS = 60 * MINUTE_MS
/** 편성 하나의 회차 러닝타임 합 상한(3시간). */
export const SCHEDULE_MAX_RUNTIME_SEC = 10_800

/** 이번 주 — 월요일 00:00 ~ 다음 월요일 00:00(KST), 밀리초. */
export interface ScheduleWeekSpan {
  weekStart: number
  weekEnd: number
}

/**
 * 시작 시각으로 넣을 수 있는가 — :00·:30이고, 지금부터 5분 넘게 남았고, 이번 주 안이다. 끝은 다음 주로
 * 넘어가도 된다(시작만 본다).
 */
export function isStartAllowed(
  startMs: number,
  now: number,
  week: ScheduleWeekSpan,
): boolean {
  return (
    startMs % SCHEDULE_CELL_MS === 0 &&
    startMs - now > SCHEDULE_MIN_LEAD_MS &&
    startMs >= week.weekStart &&
    startMs < week.weekEnd
  )
}

type RuntimeEpisode = Pick<
  CowatchEpisode,
  'runtimeSec' | 'tmdbRuntimeMin' | 'links'
>

/**
 * 회차 하나의 러닝타임(초) — 고른 OTT 길이, 없으면 TMDB 분 × 60. 다 없으면 null(편성할 수 없다). OTT 길이는
 * TVING이면 TVING 링크 초 → 회차 `runtimeSec`, 넷플릭스면 회차 `runtimeSec`이다(SPEC-FDH-409-admin §3.6, SD-16).
 */
export function episodeRuntimeSec(
  episode: RuntimeEpisode,
  provider: Provider,
): number | null {
  const runtimeSec = ottRuntimeSec(episode, provider)
  if (runtimeSec !== null) return runtimeSec
  if (episode.tmdbRuntimeMin !== null) return episode.tmdbRuntimeMin * 60
  return null
}

type RangeEpisode = RuntimeEpisode & Pick<CowatchEpisode, 'cowatchEpisodeId'>

/** 회차 범위가 안 되는 까닭 — 서버는 모두 `cowatch-schedule-episode-invalid` 하나로 거절한다. */
export type RangeProblem =
  'missing' | 'order' | 'unlinked' | 'runtime-unknown' | 'too-long'

export type RangeCheck =
  { ok: true; runtimeSec: number } | { ok: false; problem: RangeProblem }

/**
 * 회차 범위 검사 — `episodes`는 작품 회차 순서 그대로다. 시작과 끝이 같은 회차면 한 화다. 거르는 순서는
 * 고칠 곳이 먼저 보이게 범위 → 링크 → 러닝타임 → 합이다. 링크·러닝타임은 고른 OTT(`provider`) 기준이다.
 */
export function checkEpisodeRange(
  episodes: readonly RangeEpisode[],
  startId: number,
  endId: number,
  provider: Provider,
): RangeCheck {
  const start = episodes.findIndex((e) => e.cowatchEpisodeId === startId)
  const end = episodes.findIndex((e) => e.cowatchEpisodeId === endId)
  if (start === -1 || end === -1) return { ok: false, problem: 'missing' }
  if (end < start) return { ok: false, problem: 'order' }
  const range = episodes.slice(start, end + 1)
  if (range.some((episode) => !hasPlayableLink(episode, provider))) {
    return { ok: false, problem: 'unlinked' }
  }
  let runtimeSec = 0
  for (const episode of range) {
    const sec = episodeRuntimeSec(episode, provider)
    if (sec === null) return { ok: false, problem: 'runtime-unknown' }
    runtimeSec += sec
  }
  if (runtimeSec > SCHEDULE_MAX_RUNTIME_SEC) {
    return { ok: false, problem: 'too-long' }
  }
  return { ok: true, runtimeSec }
}

type SpanSlot = Pick<CowatchScheduleSlot, 'startsAt' | 'endsAt'>

/**
 * `[start, end)`와 1초라도 겹치는 첫 편성 — 끝이 다음 편성의 시작과 같으면 안 겹친다. `end`가 null(러닝타임을
 * 모름)이면 시작 시각이 편성 안에 드는지만 본다.
 */
export function overlappingSlot<T extends SpanSlot>(
  start: number,
  end: number | null,
  slots: readonly T[],
): T | undefined {
  return slots.find((slot) => {
    const slotStart = Date.parse(slot.startsAt)
    const slotEnd = Date.parse(slot.endsAt)
    return end === null
      ? slotStart <= start && start < slotEnd
      : start < slotEnd && slotStart < end
  })
}

/**
 * 「지우기」를 보이는가 — 운영 편성이고 서버가 `deletable`을 줬고 아직 방 여는 시각 전이다. 받은 값이 한
 * 주기만큼 낡았을 수 있어 시계로 한 번 더 본다. 회원 편성은 늘 보기만 한다.
 */
export function canDeleteSlot(
  slot: Pick<CowatchScheduleSlot, 'scheduledBy' | 'deletable' | 'opensAt'>,
  now: number,
): boolean {
  return (
    slot.scheduledBy === null &&
    slot.deletable &&
    now < Date.parse(slot.opensAt)
  )
}
