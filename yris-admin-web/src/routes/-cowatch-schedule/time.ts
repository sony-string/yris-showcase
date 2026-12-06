/**
 * 편성표 시각 — 한 주와 30분 칸이 KST 기준이라 브라우저 시간대와 상관없이 늘 KST로 그린다.
 *
 * KST는 서머타임이 없어 UTC와 늘 9시간 차이다. 하루는 늘 24시간이고, 날짜는 UTC 밀리초에 9시간을 더해
 * UTC 달력으로 읽는다(사용자 웹 `lib/cowatch-schedule-time.ts`와 같은 셈).
 */

const MINUTE_MS = 60_000
const KST_OFFSET_MS = 9 * 60 * MINUTE_MS
export const DAY_MS = 24 * 60 * MINUTE_MS

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'] as const

function kst(ms: number): Date {
  return new Date(ms + KST_OFFSET_MS)
}

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

/** 자정부터 지난 분 → 「21:00」. */
export function clockOfMinute(minuteOfDay: number): string {
  return `${pad(Math.floor(minuteOfDay / 60))}:${pad(minuteOfDay % 60)}`
}

/** 「21:00」 */
export function kstClock(ms: number): string {
  return clockOfMinute(kstMinuteOfDay(ms))
}

/** 「10/28」 */
export function kstDate(ms: number): string {
  const at = kst(ms)
  return `${at.getUTCMonth() + 1}/${at.getUTCDate()}`
}

/** 「수」 */
export function kstWeekday(ms: number): string {
  return WEEKDAYS[kst(ms).getUTCDay()]
}

/** 요일 머리·칸 이름 「수 10/28」 */
export function kstDay(ms: number): string {
  return `${kstWeekday(ms)} ${kstDate(ms)}`
}

/** KST 자정부터 지난 분(0~1439). */
export function kstMinuteOfDay(ms: number): number {
  const sinceMidnight = (((ms + KST_OFFSET_MS) % DAY_MS) + DAY_MS) % DAY_MS
  return Math.floor(sinceMidnight / MINUTE_MS)
}

/** `now`가 든 주의 월요일 00:00(KST). */
export function kstWeekStartOf(now: number): number {
  const at = kst(now)
  const daysSinceMonday = (at.getUTCDay() + 6) % 7
  const midnight = Date.UTC(
    at.getUTCFullYear(),
    at.getUTCMonth(),
    at.getUTCDate(),
  )
  return midnight - daysSinceMonday * DAY_MS - KST_OFFSET_MS
}

/** 머리 칩 「10/26 월 – 11/1 일」 — 끝은 다음 주 월요일 하루 전(일요일)이다. */
export function weekRangeText(weekStart: number, weekEnd: number): string {
  const last = weekEnd - DAY_MS
  return `${kstDate(weekStart)} ${kstWeekday(weekStart)} – ${kstDate(last)} ${kstWeekday(last)}`
}

/** 「52분」·「1시간 44분」·「2시간」 — 초 아래는 버린다. */
export function durationText(sec: number): string {
  const minutes = Math.floor(sec / 60)
  const hours = Math.floor(minutes / 60)
  const rest = minutes % 60
  if (hours === 0) return `${rest}분`
  return rest === 0 ? `${hours}시간` : `${hours}시간 ${rest}분`
}

/** 같은 KST 날짜인가 — 끝 시각이 초 단위일 수 있어(TVING 길이, SD-16) 날짜 번호로 비교한다. */
function isSameKstDay(a: number, b: number): boolean {
  return (
    Math.floor((a + KST_OFFSET_MS) / DAY_MS) ===
    Math.floor((b + KST_OFFSET_MS) / DAY_MS)
  )
}

/** 끝 시각 — 시작과 같은 날이면 「21:52」, 날이 바뀌면(자정 정각 포함) 「토 10/31 00:26」. */
export function endClockText(start: number, end: number): string {
  return isSameKstDay(start, end)
    ? kstClock(end)
    : `${kstDay(end)} ${kstClock(end)}`
}

/** 「수 10/28 21:00 ~ 21:52」·「금 10/30 23:30 ~ 토 10/31 00:26」 */
export function spanText(start: number, end: number): string {
  return `${kstDay(start)} ${kstClock(start)} ~ ${endClockText(start, end)}`
}
