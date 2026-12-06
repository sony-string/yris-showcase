/**
 * 챗봇 기록의 기간 — 프리셋을 KST 시작·끝 시각으로 바꾼다(SPEC-FDH-356-admin-web §3 기간 계산).
 *
 * 브라우저 시간대와 무관하게 +09:00 고정이다(한국은 일광 절약 시간이 없다). 그래서 `Date`의 로컬
 * 메서드를 쓰지 않고, 9시간을 더한 순간을 UTC 칸으로 읽어 KST 벽시계로 쓴다.
 *
 * 끝(`to`)은 반열린 구간의 끝이다 — 접힌 요약과 시각 칸에는 `to − 1분`을 보인다.
 */

export const PRESET_RANGES = [
  '15m',
  '30m',
  '1h',
  '3h',
  '6h',
  '12h',
  '24h',
  'today',
  'yesterday',
  'week',
  'month',
  '3d',
  '7d',
  '14d',
  '30d',
  '90d',
] as const

export const CHATBOT_RANGES = [...PRESET_RANGES, 'all', 'custom'] as const

export type PresetRange = (typeof PRESET_RANGES)[number]
export type ChatbotRange = (typeof CHATBOT_RANGES)[number]

/** 프리셋 단추 묶음 — 시간 · 달력 · 일 수 · 전체. 이 순서가 화면 순서다(Figma `FDH356/Filter Bar` 기간 펼침). */
export const RANGE_GROUPS: ChatbotRange[][] = [
  ['15m', '30m', '1h', '3h', '6h', '12h', '24h'],
  ['today', 'yesterday', 'week', 'month'],
  ['3d', '7d', '14d', '30d', '90d', 'all'],
]

export const RANGE_LABELS: Record<ChatbotRange, string> = {
  '15m': '15분',
  '30m': '30분',
  '1h': '1시간',
  '3h': '3시간',
  '6h': '6시간',
  '12h': '12시간',
  '24h': '24시간',
  today: '오늘',
  yesterday: '어제',
  week: '이번 주',
  month: '이번 달',
  '3d': '3일',
  '7d': '7일',
  '14d': '14일',
  '30d': '30일',
  '90d': '90일',
  all: '전체',
  custom: '직접 지정',
}

const MINUTE_MS = 60_000
const HOUR_MS = 60 * MINUTE_MS
const DAY_MS = 24 * HOUR_MS
const KST_OFFSET_MS = 9 * HOUR_MS

const LENGTH_MS: Partial<Record<PresetRange, number>> = {
  '15m': 15 * MINUTE_MS,
  '30m': 30 * MINUTE_MS,
  '1h': HOUR_MS,
  '3h': 3 * HOUR_MS,
  '6h': 6 * HOUR_MS,
  '12h': 12 * HOUR_MS,
  '24h': 24 * HOUR_MS,
  '3d': 3 * DAY_MS,
  '7d': 7 * DAY_MS,
  '14d': 14 * DAY_MS,
  '30d': 30 * DAY_MS,
  '90d': 90 * DAY_MS,
}

/** 주소 값 꼴 — `YYYY-MM-DDTHH:mm+09:00`. */
export const KST_MINUTE_PATTERN = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}\+09:00$/

function pad(value: number) {
  return String(value).padStart(2, '0')
}

/** 순간을 KST 벽시계로 — UTC 칸으로 읽는다. */
function kstWall(ms: number) {
  return new Date(ms + KST_OFFSET_MS)
}

/** `YYYY-MM-DDTHH:mm` — `<input type="datetime-local">` 값과 같은 꼴이다. */
export function toKstLocal(ms: number) {
  const at = kstWall(ms)
  return `${at.getUTCFullYear()}-${pad(at.getUTCMonth() + 1)}-${pad(at.getUTCDate())}T${pad(at.getUTCHours())}:${pad(at.getUTCMinutes())}`
}

/** 주소 값 꼴(+09:00). */
export function toKstParam(ms: number) {
  return `${toKstLocal(ms)}+09:00`
}

/** `YYYY-MM-DDTHH:mm`(KST 벽시계)를 순간으로. 꼴이 틀리면 `NaN`. */
export function fromKstLocal(local: string) {
  return Date.parse(`${local}+09:00`)
}

/** 그 순간이 든 KST 날의 00:00. */
function kstMidnight(ms: number) {
  return Math.floor((ms + KST_OFFSET_MS) / DAY_MS) * DAY_MS - KST_OFFSET_MS
}

export interface Period {
  from: string
  to: string
}

/**
 * 프리셋을 지금 기준으로 계산한다. 기준 = 지금이 속한 분의 다음 분 경계.
 * 시간·일 프리셋은 기준에서 길이만큼, 달력 프리셋은 KST 날·주(월요일)·달의 시작부터다.
 */
export function presetPeriod(
  range: PresetRange,
  nowMs: number = Date.now(),
): Period {
  const anchor = Math.floor(nowMs / MINUTE_MS) * MINUTE_MS + MINUTE_MS
  const today = kstMidnight(nowMs)
  const wall = kstWall(nowMs)
  let fromMs: number
  let toMs = anchor
  switch (range) {
    case 'today':
      fromMs = today
      break
    case 'yesterday':
      fromMs = today - DAY_MS
      toMs = today
      break
    case 'week':
      // 월요일 = 0 — `getUTCDay()`는 일요일이 0이다.
      fromMs = today - ((wall.getUTCDay() + 6) % 7) * DAY_MS
      break
    case 'month':
      fromMs = today - (wall.getUTCDate() - 1) * DAY_MS
      break
    default:
      fromMs = anchor - (LENGTH_MS[range] as number)
  }
  return { from: toKstParam(fromMs), to: toKstParam(toMs) }
}

/** 주소의 기간 칸 — `all`이면 `from`·`to`가 없다. */
export interface PeriodSearch {
  range?: ChatbotRange
  from?: string
  to?: string
}

function isPreset(range: ChatbotRange): range is PresetRange {
  return range !== 'all' && range !== 'custom'
}

/**
 * 주소의 기간이 온전한지 보고, 아니면 고친 값을 준다(온전하면 `null`).
 *
 * - `range`가 없으면 7일.
 * - `all`이면 `from`·`to`를 뺀다.
 * - 프리셋인데 `from`·`to` 중 하나가 없거나 거꾸로면 그 프리셋으로 다시 계산.
 * - `custom`인데 그렇다면 7일.
 */
export function normalizePeriod(
  search: PeriodSearch,
  nowMs: number,
): PeriodSearch | null {
  const { range, from, to } = search
  if (range === 'all') {
    return from === undefined && to === undefined
      ? null
      : { range: 'all', from: undefined, to: undefined }
  }
  const isComplete =
    from !== undefined && to !== undefined && Date.parse(from) <= Date.parse(to)
  if (range !== undefined && isComplete) return null
  const fallback: PresetRange =
    range !== undefined && isPreset(range) ? range : '7d'
  return { range: fallback, ...presetPeriod(fallback, nowMs) }
}

/** `MM-DD HH:mm`(KST). */
function shortKst(ms: number) {
  return toKstLocal(ms).slice(5).replace('T', ' ')
}

/** 접힌 기간 칸의 요약 — `<프리셋 이름> · MM-DD HH:mm ~ MM-DD HH:mm`, 끝은 `to − 1분`. */
export function periodSummary(search: PeriodSearch) {
  const { range, from, to } = search
  if (range === 'all' || range === undefined) return '전체 기간'
  if (from === undefined || to === undefined) return RANGE_LABELS[range]
  return `${RANGE_LABELS[range]} · ${shortKst(Date.parse(from))} ~ ${shortKst(Date.parse(to) - MINUTE_MS)}`
}

/** 시각 칸의 값 — 시작은 `from`, 끝은 `to − 1분`(끝 분 전체를 포함하는 칸이다). */
export function periodInputs(search: PeriodSearch) {
  return {
    start: search.from === undefined ? '' : toKstLocal(Date.parse(search.from)),
    end:
      search.to === undefined
        ? ''
        : toKstLocal(Date.parse(search.to) - MINUTE_MS),
  }
}

/**
 * 시각 칸 두 값으로 직접 지정 기간을 만든다. 칸이 덜 찼으면 `null`, 시작이 끝보다 늦으면 `'reversed'`.
 * 끝은 그 분 전체를 넣으려고 1분을 더해 보낸다(SPEC-FDH-356-admin-api §3).
 */
export function customPeriod(
  start: string,
  end: string,
): Period | 'reversed' | null {
  const startMs = fromKstLocal(start)
  const endMs = fromKstLocal(end)
  if (Number.isNaN(startMs) || Number.isNaN(endMs)) return null
  if (startMs > endMs) return 'reversed'
  return { from: toKstParam(startMs), to: toKstParam(endMs + MINUTE_MS) }
}
