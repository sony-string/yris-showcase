/**
 * 시각은 한국 시간으로 고정해 읽는다 — 어드민이 한 시간대에서 일하고, 브라우저 설정에 따라
 * 같은 판이 다른 시각으로 보이면 "언제 만들어진 판인가"를 서로 다르게 말하게 된다.
 */
const TIMESTAMP_FORMAT = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

export function formatTimestamp(value: string | null) {
  if (!value) return '—'
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime())
    ? value
    : TIMESTAMP_FORMAT.format(parsed)
}
