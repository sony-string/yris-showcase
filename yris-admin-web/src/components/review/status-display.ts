import type { BadgeVariant, StatusDotVariant } from '@astryxdesign/core'

/**
 * 뷰 상태의 표시 규칙.
 *
 * 상태 문자열 자체는 계약 어휘 그대로 그린다 — 검수자가 계약·로그와 같은 말을 보고, 계약이
 * 상태를 늘려도 화면이 이름을 몰라 비지 않는다. 색만 아는 값에 맞춰 고른다.
 */
const STATUS_BADGE_VARIANTS: Record<string, BadgeVariant> = {
  draft: 'orange',
  validated: 'blue',
  approved: 'green',
  published: 'teal',
  hidden: 'neutral',
}

export function statusBadgeVariant(status: string): BadgeVariant {
  return STATUS_BADGE_VARIANTS[status] ?? 'neutral'
}

const STATUS_DOT_VARIANTS: Record<string, StatusDotVariant> = {
  draft: 'warning',
  validated: 'warning',
  approved: 'success',
  published: 'success',
  hidden: 'error',
}

/**
 * 탭의 상태 점 — 아직 손댈 곳이면 노랑, 검수를 통과했으면 초록, 내려간 뷰는 붉은 톤이다.
 *
 * 점은 **상태만** 읽는다. 신호가 몇 건인지는 같은 탭의 숫자 배지가 말하므로, 신호가 걸렸다고
 * 점 색을 뒤집으면 승인·게시된 뷰가 미검수처럼 보인다. 모르는 상태·뷰 없음은 회색이다.
 */
export function statusDotVariant(status: string): StatusDotVariant {
  return STATUS_DOT_VARIANTS[status] ?? 'neutral'
}

/** 검수 조작이 열리는 상태 — 승인 이후 행은 읽기 전용이다. */
export function isUnderReview(status: string) {
  return status === 'draft' || status === 'validated'
}
