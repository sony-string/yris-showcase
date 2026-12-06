import type { TFunction } from 'i18next'
import type { Language } from '@/lib/i18n'
import { formatEpisodeRange } from '@/lib/cowatch-room-labels'
import {
  formatScheduleClockAt,
  formatScheduleDay,
  formatScheduleWeekday,
  kstDayNumber,
} from '@/lib/cowatch-schedule-time'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'

/**
 * 로비 「이번 주 편성」 띠의 편성 고르기·시각 글자 — 띠 컴포넌트(`routes/-cowatch-week-strip/`)가 쓴다.
 */

/**
 * 띠에 올릴 편성 — 방송 중(`LIVE`)·입장 가능(`OPEN`)은 이어진 방이 있을 때만, 예정(`SCHEDULED`)은 시작 시각이
 * 지금 뒤일 때만 든다. 방송 시각 안인데 방이 끝나 `SCHEDULED`로 돌아간 편성은 볼 것도 알림 받을 것도 없다.
 * 편성표 응답이 시작 시각 순이라 순서는 그대로다(방송 중이 앞에 온다).
 */
export function pickStripSlots(
  slots: readonly ScheduleSlot[],
  now: number,
): ScheduleSlot[] {
  return slots.filter((slot) => {
    if (slot.status === 'LIVE' || slot.status === 'OPEN') {
      return slot.roomId !== null
    }
    return slot.status === 'SCHEDULED' && Date.parse(slot.startsAt) > now
  })
}

/** 바로 들어갈 수 있는 편성인가 — 방송 중이거나 봇이 방을 미리 연 편성. */
export function isJoinableSlot(
  slot: ScheduleSlot,
): slot is ScheduleSlot & { roomId: string } {
  return (
    (slot.status === 'LIVE' || slot.status === 'OPEN') && slot.roomId !== null
  )
}

/**
 * 카드 시각 글자 — 방송 중이면 「지금」, 아니면 시작 시각을 오늘·내일은 「오늘 20:00」·「내일 20:00」, 그 밖은
 * 요일을 붙인 「수 20:00」로(모두 KST). 시각을 읽지 못하면 빈 글자다.
 */
export function formatStripWhen(
  slot: ScheduleSlot,
  now: number,
  language: Language,
  t: TFunction,
): string {
  if (slot.status === 'LIVE') return t('cowatch.lobby.weekStrip.now')
  const start = Date.parse(slot.startsAt)
  if (Number.isNaN(start)) return ''
  const time = formatScheduleClockAt(start)
  const days = kstDayNumber(start) - kstDayNumber(now)
  if (days === 0) return t('cowatch.lobby.weekStrip.today', { time })
  if (days === 1) return t('cowatch.lobby.weekStrip.tomorrow', { time })
  return t('cowatch.lobby.weekStrip.weekday', {
    day: formatScheduleWeekday(start, language),
    time,
  })
}

/** 소개 줄의 시각 범위 — 「수 11/4 20:00~21:18」. 시각을 읽지 못하면 null. */
export function formatStripRange(
  slot: ScheduleSlot,
  language: Language,
): string | null {
  const start = Date.parse(slot.startsAt)
  const end = Date.parse(slot.endsAt)
  if (Number.isNaN(start) || Number.isNaN(end)) return null
  return `${formatScheduleDay(start, language)} ${formatScheduleClockAt(start)}~${formatScheduleClockAt(end)}`
}

/** 회차 줄 — 편성은 한 화짜리가 흔해서 「1~1화」 대신 「시즌 1 · 1화」로 줄인다. */
export function formatStripEpisodes(
  range: ScheduleSlot['episodeRange'],
  t: TFunction,
): string {
  const { start, end } = range
  if (
    start.cowatchEpisodeId === end.cowatchEpisodeId &&
    start.season !== null
  ) {
    return t('cowatch.lobby.weekStrip.episode', {
      season: start.season,
      episode: start.episode,
    })
  }
  return formatEpisodeRange(range, t)
}
