import type { Language } from '@/lib/i18n'

/**
 * 편성표 시각 — 편성표의 한 주(월 00:00 ~ 다음 월 00:00)와 30분 칸이 KST 기준이라, 기기 시간대와 상관없이
 * 늘 KST로 그린다. 로비 카드 「21:00 시작」·실시간 띠·편성표 모달이 함께 쓴다.
 *
 * KST는 서머타임이 없어 UTC와 늘 9시간 차이다 — 하루는 늘 24시간이고, 날짜 계산은 UTC 밀리초에 9시간을
 * 더해 UTC 달력으로 읽으면 된다.
 */

export const SCHEDULE_TIME_ZONE = 'Asia/Seoul'

const MINUTE_MS = 60_000
const KST_OFFSET_MS = 9 * 60 * MINUTE_MS
export const SCHEDULE_DAY_MS = 24 * 60 * MINUTE_MS
/** 편성 칸 하나 — 시작 시각은 KST :00·:30만 된다. */
export const SCHEDULE_CELL_MS = 30 * MINUTE_MS
/** 편성 시작은 지금부터 이만큼보다 더 남아야 한다 — 정확히 5분이면 서버가 거절한다. */
export const SCHEDULE_MIN_LEAD_MS = 5 * MINUTE_MS
/** 편성 하나의 회차 러닝타임 합 상한(3시간). */
export const SCHEDULE_MAX_RUNTIME_SEC = 10_800
/**
 * 봇이 편성 방을 여는 때 — 시작 1시간 전이다. 회원은 그 전까지만 자기 편성을 취소할 수 있다(편성표 계약 v2
 * 「취소 마감」, 서버 설정 `yris.schedule.cancel-closes-before`).
 */
export const SCHEDULE_ROOM_OPEN_LEAD_MS = 60 * MINUTE_MS

const CLOCK_FORMAT = new Intl.DateTimeFormat('en-GB', {
  timeZone: SCHEDULE_TIME_ZONE,
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})

/** ISO 시각 → KST 「21:00」. 읽을 수 없는 값이면 null. */
export function formatScheduleClock(iso: string): string | null {
  const time = Date.parse(iso)
  return Number.isNaN(time) ? null : CLOCK_FORMAT.format(time)
}

/** 밀리초 → KST 「21:00」. */
export function formatScheduleClockAt(ms: number): string {
  return CLOCK_FORMAT.format(ms)
}

/** KST 날짜 번호 — 1970-01-01(KST)부터 지난 날 수. 두 시각이 같은 날·이웃 날인지 가를 때 쓴다. */
export function kstDayNumber(ms: number): number {
  return Math.floor((ms + KST_OFFSET_MS) / SCHEDULE_DAY_MS)
}

/** KST 자정부터 지난 분(0~1439). */
export function kstMinuteOfDay(ms: number): number {
  const sinceMidnight =
    (((ms + KST_OFFSET_MS) % SCHEDULE_DAY_MS) + SCHEDULE_DAY_MS) %
    SCHEDULE_DAY_MS
  return Math.floor(sinceMidnight / MINUTE_MS)
}

const weekdayFormats = new Map<Language, Intl.DateTimeFormat>()

function weekdayFormat(language: Language): Intl.DateTimeFormat {
  let format = weekdayFormats.get(language)
  if (format === undefined) {
    format = new Intl.DateTimeFormat(language, {
      timeZone: SCHEDULE_TIME_ZONE,
      weekday: 'short',
    })
    weekdayFormats.set(language, format)
  }
  return format
}

/** KST 요일 짧은 이름 — 한국어 「수」, 영어 「Wed」. */
export function formatScheduleWeekday(ms: number, language: Language): string {
  return weekdayFormat(language).format(ms)
}

/** KST 날짜 「10/29」 — 두 언어 모두 월/일이다. */
export function formatScheduleDate(ms: number): string {
  const kst = new Date(ms + KST_OFFSET_MS)
  return `${kst.getUTCMonth() + 1}/${kst.getUTCDate()}`
}

/** KST 날짜의 일 「29」 — 휴대폰 요일 탭의 둘째 줄이다(월이 바뀌어도 일만). */
export function formatScheduleDayOfMonth(ms: number): string {
  return String(new Date(ms + KST_OFFSET_MS).getUTCDate())
}

/** 편성표 요일 머리 「수 10/29」(영어 「Wed 10/29」) — 두 언어 모두 요일이 앞이다. */
export function formatScheduleDay(ms: number, language: Language): string {
  return `${formatScheduleWeekday(ms, language)} ${formatScheduleDate(ms)}`
}

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

/** 편성하기 요청의 시작 시각 — KST 오프셋을 붙여 보낸다(`2026-10-29T21:00:00+09:00`). */
export function toScheduleStartsAt(ms: number): string {
  const kst = new Date(ms + KST_OFFSET_MS)
  const date = `${kst.getUTCFullYear()}-${pad(kst.getUTCMonth() + 1)}-${pad(kst.getUTCDate())}`
  const time = `${pad(kst.getUTCHours())}:${pad(kst.getUTCMinutes())}:00`
  return `${date}T${time}+09:00`
}
