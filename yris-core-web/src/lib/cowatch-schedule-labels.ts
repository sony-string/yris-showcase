import type { TFunction } from 'i18next'
import type { Language } from '@/lib/i18n'
import {
  SCHEDULE_DAY_MS,
  formatScheduleClockAt,
  formatScheduleDate,
  formatScheduleWeekday,
} from '@/lib/cowatch-schedule-time'
import type { EpisodeRange } from '@/schemas/cowatch'
import type { ScheduleSlot, WeekSchedule } from '@/schemas/cowatch-schedule'

/**
 * 편성표 문구 — 머리 부제(이번 주 범위), 편성 블록 둘째 줄(회차 · 편성한 사람), 편성하기 미리보기 둘째 줄
 * (회차 · 시각 범위). 시각은 블록 위치가 말해 주므로 블록에는 회차만 쓰고 시즌은 붙이지 않는다.
 */

/** 편성표 머리 부제 「10/26 월 – 11/1 일」 — 이번 주 월요일부터 일요일(다음 주 월요일 하루 전)까지. */
export function formatScheduleWeekRange(
  schedule: Pick<WeekSchedule, 'weekStart' | 'weekEnd'>,
  language: Language,
  t: TFunction,
): string {
  const start = Date.parse(schedule.weekStart)
  const end = Date.parse(schedule.weekEnd) - SCHEDULE_DAY_MS
  return t('cowatch.schedule.weekRange', {
    startDate: formatScheduleDate(start),
    startDay: formatScheduleWeekday(start, language),
    endDate: formatScheduleDate(end),
    endDay: formatScheduleWeekday(end, language),
  })
}

/**
 * 회차 「1~2화」·「1화」 — 시즌은 붙이지 않는다. 시즌을 걸치는 범위만 「S1 12화~S2 1화」로 시즌을 적는다.
 *
 * @return 화 번호를 모르면 null — 그 조각을 뺀다
 */
export function formatScheduleEpisodes(
  range: EpisodeRange,
  t: TFunction,
): string | null {
  const { start, end } = range
  if (start.episode === null || end.episode === null) return null
  if (
    start.season !== null &&
    end.season !== null &&
    start.season !== end.season
  ) {
    return t('cowatch.schedule.slot.episodesCross', {
      s1: start.season,
      e1: start.episode,
      s2: end.season,
      e2: end.episode,
    })
  }
  return start.episode === end.episode
    ? t('cowatch.schedule.slot.episode', { episode: start.episode })
    : t('cowatch.schedule.slot.episodes', {
        start: start.episode,
        end: end.episode,
      })
}

/**
 * 편성 블록 둘째 줄 「1~2화 · 하늘」 — 운영 편성이면 편성한 사람 자리에 「운영 편성」, 닉네임을 못 읽으면
 * 회차만 둔다.
 *
 * @return 회차·편성한 사람을 다 모르면 null — 줄을 그리지 않는다
 */
export function formatScheduleSlotMeta(
  slot: Pick<ScheduleSlot, 'episodeRange' | 'scheduledBy'>,
  t: TFunction,
): string | null {
  const episodes = formatScheduleEpisodes(slot.episodeRange, t)
  const by =
    slot.scheduledBy === null
      ? t('cowatch.schedule.slot.official')
      : slot.scheduledBy.nickname
  if (episodes !== null && by !== null) {
    return t('cowatch.schedule.slot.meta', { episodes, by })
  }
  return episodes ?? by
}

/**
 * 편성하기 미리보기 둘째 줄 「1~2화 · 21:00~21:52」 — 끝 시각을 모르면 「21:00~」, 회차를 아직 모르면
 * 시각만 둔다.
 */
export function formatSchedulePreviewMeta(
  range: EpisodeRange | null,
  startsAt: number,
  endsAt: number | null,
  t: TFunction,
): string {
  const time = `${formatScheduleClockAt(startsAt)}~${endsAt === null ? '' : formatScheduleClockAt(endsAt)}`
  const episodes = range === null ? null : formatScheduleEpisodes(range, t)
  return episodes === null
    ? time
    : t('cowatch.schedule.form.preview', { episodes, time })
}
