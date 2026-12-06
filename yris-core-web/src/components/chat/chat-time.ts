import type { Language } from '@/lib/i18n'

/**
 * 패널의 시각 표시 — 사용자 기기의 시간대로 그린다(US-4.2). 「지금」은 인자로 받는다 — 렌더 중에
 * 시계를 읽지 않고, 값을 받은 시각(조회 · 이벤트)을 기준으로 삼는다.
 */

const DAY_MS = 24 * 60 * 60 * 1000

function startOfDay(time: number): number {
  const date = new Date(time)
  return new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime()
}

/** 두 시각 사이의 달력 날짜 차이 — 시간대는 기기 것이다. */
function dayDifference(from: number, to: number): number {
  return Math.round((startOfDay(to) - startOfDay(from)) / DAY_MS)
}

/**
 * 쿼터 만료 시각 — 오늘이면 시각만, 오늘이 아니면 날짜 말(「내일」 등)을 함께 준다.
 * 읽을 수 없는 값이면 null이다(시각 없이 안내한다).
 */
export function formatResetTime(
  resetAt: string,
  now: number,
  language: Language,
): { time: string; day: string | null } | null {
  const reset = Date.parse(resetAt)
  if (Number.isNaN(reset)) return null
  const time = new Intl.DateTimeFormat(language, {
    hour: 'numeric',
    minute: '2-digit',
  }).format(reset)
  const days = dayDifference(now, reset)
  if (days === 0) return { time, day: null }
  const day =
    days === 1
      ? new Intl.RelativeTimeFormat(language, { numeric: 'auto' }).format(
          1,
          'day',
        )
      : new Intl.DateTimeFormat(language, {
          month: 'long',
          day: 'numeric',
        }).format(reset)
  return { time, day }
}

/**
 * 대화 목록 줄의 마지막 시각 — 1분 안이면 null(「방금」은 번들 문구), 오늘이면 「n분 전 · n시간 전」,
 * 사흘 안이면 「어제 · n일 전」, 그보다 오래면 날짜다(Figma `4058:1199`의 줄들).
 */
export function formatLastTurnTime(
  lastTurnAt: string,
  now: number,
  language: Language,
): string | null {
  const then = Date.parse(lastTurnAt)
  const elapsed = Math.max(0, now - then)
  if (elapsed < 60_000) return null
  const relative = new Intl.RelativeTimeFormat(language, { numeric: 'auto' })
  const days = dayDifference(then, now)
  if (days === 0) {
    return elapsed < 60 * 60_000
      ? relative.format(-Math.floor(elapsed / 60_000), 'minute')
      : relative.format(-Math.floor(elapsed / (60 * 60_000)), 'hour')
  }
  if (days <= 3) return relative.format(-days, 'day')
  return new Intl.DateTimeFormat(language, {
    month: 'long',
    day: 'numeric',
  }).format(then)
}
