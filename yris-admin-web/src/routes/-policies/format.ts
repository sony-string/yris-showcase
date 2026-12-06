/**
 * 약관·처리방침 화면의 시각 서식 3종 (SPEC-FDH-289-admin-fe §3.5).
 *
 * 공용 `lib/format-timestamp.ts`는 `YYYY-MM-DD` 꼴이라 시안과 맞지 않아 쓰지 않는다. 날짜 부분은
 * `Intl.DateTimeFormat('ko-KR')`, 시각은 24시간 두 자리다. 표시 시간대는 브라우저 로컬이다.
 *
 * 파싱이 안 되면 받은 값을 그대로 둔다 — 계약이 형식을 바꿔도 행이 죽지 않는다(공용 함수 관례).
 */

const KO_DATE = new Intl.DateTimeFormat('ko-KR')
const KO_MONTH_DAY = new Intl.DateTimeFormat('ko-KR', {
  month: 'long',
  day: 'numeric',
})

function pad(value: number) {
  return String(value).padStart(2, '0')
}

function parse(iso: string): Date | null {
  const at = new Date(iso)
  return Number.isNaN(at.getTime()) ? null : at
}

function clock(at: Date) {
  return `${pad(at.getHours())}:${pad(at.getMinutes())}`
}

/** `2026. 9. 1. 10:00` — 표의 시행 시각·시행본 부제·버전 정보. */
export function formatPolicyDateTime(iso: string): string {
  const at = parse(iso)
  return at === null ? iso : `${KO_DATE.format(at)} ${clock(at)}`
}

/** `2026. 9. 1.` — 카드 머리의 시행 중 날짜. */
export function formatPolicyDate(iso: string): string {
  const at = parse(iso)
  return at === null ? iso : KO_DATE.format(at)
}

/** `10월 7일 22:40` — 마지막 저장·기록 행. */
export function formatPolicyShort(iso: string): string {
  const at = parse(iso)
  return at === null ? iso : `${KO_MONTH_DAY.format(at)} ${clock(at)}`
}
