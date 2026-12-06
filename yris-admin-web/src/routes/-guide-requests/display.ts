import type { GuideRequestRow } from '@/schemas/guide-requests'

/** 가이드 요청 화면의 문구 표 — 같은 문장이 여러 파일에 흩어지지 않게 여기 모은다. */
export const GUIDE_REQUEST_MESSAGES = {
  title: '가이드 요청',
  subtitle:
    '가이드 준비 중 작품에 들어온 요청 수 — 요청 많은 순 · 회원·비회원 따로 셈',
  footnote:
    '회원 수 = 계정당 1건(믿을 수 있는 수) · 비회원 수 = 브라우저 방문자 번호당 1건(참고 수) · 요청을 취소하면 빠진다',
  emptyTitle: '아직 들어온 가이드 요청이 없습니다',
  emptyBody:
    '사용자 웹의 가이드 준비 중 작품 카드에서 「가이드 요청」을 누르면 여기에 모입니다.',
  emptyPreparingHint:
    '상태 필터를 「전체」로 바꾸면 가이드가 공개된 작품의 요청도 함께 보인다',
  loading: '불러오는 중',
} as const

/** 머리 오른쪽 요약 — 요청 건수는 작품별 전체 요청의 합이다. */
export function summaryText(rows: GuideRequestRow[]): string {
  const requestCount = rows.reduce((sum, row) => sum + row.totalCount, 0)
  return `작품 ${rows.length}개 · 요청 ${requestCount}건`
}

/** 번역 행이 아직 없는 작품은 식별자로 부른다. */
export function animeLabel(row: GuideRequestRow): string {
  return row.titleKo ?? `anime #${row.animeId}`
}

/**
 * 시각은 한국 시간으로 고정해 읽는다 — 어드민이 한 시간대에서 일하고, 브라우저 설정에 따라
 * 같은 요청이 다른 시각으로 보이면 「언제 들어온 요청인가」를 서로 다르게 말하게 된다.
 * `h23`을 못 박는 것은 자정이 엔진에 따라 `24:00`으로 찍히는 것을 막기 위해서다.
 */
const SEOUL_PARTS = new Intl.DateTimeFormat('en-US', {
  timeZone: 'Asia/Seoul',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})

/** `MM-DD HH:mm` — 파싱이 안 되면 받은 값을 그대로 남겨 행이 죽지 않게 한다. */
export function formatSeoulShort(iso: string): string {
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return iso
  const parts = Object.fromEntries(
    SEOUL_PARTS.formatToParts(at).map((part) => [part.type, part.value]),
  )
  return `${parts.month}-${parts.day} ${parts.hour}:${parts.minute}`
}
