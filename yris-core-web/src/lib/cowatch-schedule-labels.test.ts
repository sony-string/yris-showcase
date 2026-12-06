import { describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import {
  formatScheduleEpisodes,
  formatSchedulePreviewMeta,
  formatScheduleSlotMeta,
  formatScheduleWeekRange,
} from '@/lib/cowatch-schedule-labels'
import type { EpisodeRef } from '@/schemas/cowatch'

const t = i18n.getFixedT('ko')

function ref(season: number | null, episode: number | null): EpisodeRef {
  return { cowatchEpisodeId: 1, season, episode }
}

/** 수 10/28 21:00 KST. */
const WED_21 = Date.parse('2026-10-28T12:00:00Z')

describe('formatScheduleWeekRange', () => {
  const week = {
    weekStart: '2026-10-25T15:00:00Z',
    weekEnd: '2026-11-01T15:00:00Z',
  }

  it('이번 주 월요일부터 일요일까지 「10/26 월 – 11/1 일」로 쓴다', () => {
    expect(formatScheduleWeekRange(week, 'ko', t)).toBe('10/26 월 – 11/1 일')
  })

  it('영어는 요일이 날짜 앞이다', () => {
    expect(formatScheduleWeekRange(week, 'en', i18n.getFixedT('en'))).toBe(
      'Mon 10/26 – Sun 11/1',
    )
  })
})

describe('formatScheduleEpisodes', () => {
  it('한 화면 「1화」, 여러 화면 「1~2화」 — 시즌은 붙이지 않는다', () => {
    expect(
      formatScheduleEpisodes({ start: ref(2, 1), end: ref(2, 1) }, t),
    ).toBe('1화')
    expect(
      formatScheduleEpisodes({ start: ref(2, 1), end: ref(2, 2) }, t),
    ).toBe('1~2화')
  })

  it('시즌을 걸치면 시즌을 적는다', () => {
    expect(
      formatScheduleEpisodes({ start: ref(1, 12), end: ref(2, 1) }, t),
    ).toBe('S1 12화~S2 1화')
  })

  it('화 번호를 모르면 null이다', () => {
    expect(
      formatScheduleEpisodes({ start: ref(1, null), end: ref(1, 2) }, t),
    ).toBeNull()
  })
})

describe('formatScheduleSlotMeta', () => {
  const range = { start: ref(2, 6), end: ref(2, 9) }

  it('「회차 · 편성한 사람」이고 운영 편성이면 「운영 편성」이다', () => {
    expect(
      formatScheduleSlotMeta(
        {
          episodeRange: range,
          scheduledBy: {
            userId: 'u-sky',
            nickname: '하늘',
            nicknameCode: '000001',
          },
        },
        t,
      ),
    ).toBe('6~9화 · 하늘')
    expect(
      formatScheduleSlotMeta({ episodeRange: range, scheduledBy: null }, t),
    ).toBe('6~9화 · 운영 편성')
  })

  it('닉네임을 못 읽으면 회차만 쓴다', () => {
    expect(
      formatScheduleSlotMeta(
        {
          episodeRange: range,
          scheduledBy: {
            userId: 'u-unknown',
            nickname: null,
            nicknameCode: null,
          },
        },
        t,
      ),
    ).toBe('6~9화')
  })
})

describe('formatSchedulePreviewMeta', () => {
  const range = { start: ref(2, 1), end: ref(2, 2) }

  it('「회차 · 시작~끝」이다', () => {
    expect(
      formatSchedulePreviewMeta(range, WED_21, WED_21 + 52 * 60_000, t),
    ).toBe('1~2화 · 21:00~21:52')
  })

  it('끝 시각을 모르면 「21:00~」, 회차를 모르면 시각만이다', () => {
    expect(formatSchedulePreviewMeta(range, WED_21, null, t)).toBe(
      '1~2화 · 21:00~',
    )
    expect(formatSchedulePreviewMeta(null, WED_21, null, t)).toBe('21:00~')
  })
})
