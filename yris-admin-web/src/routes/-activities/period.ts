/**
 * 기간 선택 → `from`/`to` 변환 (SPEC-FDH-144-commands §3 기간 변환 표 · ARCH §6 LD-5).
 *
 * 브라우저 로컬 날짜 기준으로 경계를 잡고 결과는 UTC 문자열(`toISOString()`)이다 — 서버는 시각만
 * 받고 날짜의 뜻은 화면이 정한다. 끝 경계는 **다음 날 00:00**이라 종료일이 포함된다(서버는 끝 미포함).
 */

export const PERIOD_PRESETS = [
  { value: 'all', label: '전체' },
  { value: 'today', label: '오늘' },
  { value: '7d', label: '7일' },
  { value: '30d', label: '30일' },
  { value: 'custom', label: '직접 구간' },
] as const

export type PeriodPreset = (typeof PERIOD_PRESETS)[number]['value']

export interface PeriodSelection {
  preset: PeriodPreset
  /** 직접 구간의 시작일(`YYYY-MM-DD`). 프리셋에서는 비어 있다. */
  start: string
  /** 직접 구간의 종료일(`YYYY-MM-DD`). 프리셋에서는 비어 있다. */
  end: string
}

export const EMPTY_PERIOD: PeriodSelection = {
  preset: 'all',
  start: '',
  end: '',
}

export interface DateRange {
  from: string | null
  to: string | null
  /** 시작일이 종료일보다 뒤일 때의 사유 — 그때는 아무것도 보내지 않는다. */
  error: string | null
}

export const PERIOD_ORDER_ERROR = '시작일이 종료일보다 뒤입니다'

/** 「N일」 프리셋이 오늘을 포함해 세는 날수 — 7일이면 오늘부터 6일 전 00:00까지다. */
const PRESET_DAYS: Record<'7d' | '30d', number> = { '7d': 7, '30d': 30 }

function startOfLocalDay(date: Date) {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate())
}

function addDays(date: Date, days: number) {
  const next = new Date(date)
  next.setDate(next.getDate() + days)
  return next
}

/** `YYYY-MM-DD`를 로컬 자정으로 읽는다. 형식이 어긋나거나 빈 값이면 `null`이다. */
function parseLocalDate(value: string): Date | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value)
  if (!match) return null
  const [, year, month, day] = match
  const date = new Date(Number(year), Number(month) - 1, Number(day))
  const valid =
    date.getFullYear() === Number(year) &&
    date.getMonth() === Number(month) - 1 &&
    date.getDate() === Number(day)
  return valid ? date : null
}

/**
 * 선택을 서버 파라미터로 바꾼다.
 *
 * 직접 구간에서 한쪽만 채우면 그 쪽만 보낸다. 시작일이 종료일보다 뒤면 보내지 않고 사유를 돌려준다 —
 * 서버가 400으로 거절할 값을 굳이 보내 오류 화면을 띄우지 않는다.
 */
export function toDateRange(
  selection: PeriodSelection,
  now: Date = new Date(),
): DateRange {
  const today = startOfLocalDay(now)
  const tomorrow = addDays(today, 1)

  switch (selection.preset) {
    case 'all':
      return { from: null, to: null, error: null }
    case 'today':
      return {
        from: today.toISOString(),
        to: tomorrow.toISOString(),
        error: null,
      }
    case '7d':
    case '30d':
      return {
        from: addDays(
          today,
          -(PRESET_DAYS[selection.preset] - 1),
        ).toISOString(),
        to: tomorrow.toISOString(),
        error: null,
      }
    case 'custom': {
      const start = parseLocalDate(selection.start)
      const end = parseLocalDate(selection.end)
      if (start && end && start > end) {
        return { from: null, to: null, error: PERIOD_ORDER_ERROR }
      }
      return {
        from: start ? start.toISOString() : null,
        to: end ? addDays(end, 1).toISOString() : null,
        error: null,
      }
    }
  }
}
