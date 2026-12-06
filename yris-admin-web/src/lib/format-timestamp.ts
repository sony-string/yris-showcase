/**
 * 시각 서식 `YYYY-MM-DD HH:mm` — 어드민 웹의 공용 시각 표기다.
 *
 * 개요 탭(`components/anime-overview/job-display.ts`)이 세운 것을 활동 기록 탭이 두 번째 사용처가
 * 되면서 여기로 올렸다(SPEC-FDH-144-commands §3). 연도를 포함하는 것은 감사 기록이 해가 바뀌어도
 * 읽혀야 하기 때문이고, 초를 그리지 않는 것은 운영자가 초 단위를 보지 않기 때문이다.
 *
 * 표시 시간대는 브라우저 로컬이다 — 서버는 UTC로 나르고 화면이 옮긴다.
 */

function pad(value: number) {
  return String(value).padStart(2, '0')
}

/** 파싱이 안 되면 받은 값을 그대로 남긴다 — 계약이 형식을 바꿔도 행이 죽지 않는다. */
export function formatTimestamp(iso: string) {
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return iso
  return `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())} ${pad(at.getHours())}:${pad(at.getMinutes())}`
}

/**
 * 연도를 뺀 `MM-DD HH:mm` — 표의 좁은 칸용이다.
 *
 * 감사 기록과 달리 목록의 접수 시각은 «최근 며칠 안»을 읽는 값이라 연도가 자리만 차지한다.
 * 정확한 시각이 필요한 자리(상세)는 연도를 포함한 위 서식을 그대로 쓴다.
 */
export function formatShortTimestamp(iso: string) {
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return iso
  return `${pad(at.getMonth() + 1)}-${pad(at.getDate())} ${pad(at.getHours())}:${pad(at.getMinutes())}`
}

/** 날짜만 — 파기 예정일처럼 시각이 뜻을 갖지 않는 자리다. */
export function formatDate(iso: string) {
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return iso
  return `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())}`
}
