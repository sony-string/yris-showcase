import { ApiError } from '@/lib/fetch-client'

/**
 * 문의 화면의 문구 표 — 스펙 §3.5가 원천이고 코드에서는 이 파일이 그 표다.
 *
 * 같은 문장이 목록과 상세에 흩어지면 표와 어긋난 사본이 남는다. **슬러그가 분기 기준이고
 * 한국어 문면은 화면이 정한다** — 서버의 `detail`은 진단용이라 그리지 않는다.
 */
export const INQUIRY_MESSAGES = {
  listTitle: '문의',
  listSubtitle:
    '접수된 문의·신고를 처리합니다 — 최신순 · 담당자는 「처리중」 전환 시 자동 기록',
  emptyAll: '접수된 문의가 없습니다',
  emptyFiltered: '조건에 맞는 문의가 없습니다',
  invalidQueryBanner: '필터 값을 적용할 수 없어 전체로 되돌렸습니다.',
  notFoundBanner: '문의를 찾을 수 없습니다.',
  conflictBanner: '다른 어드민이 먼저 처리했습니다. 최신 상태를 불러왔습니다.',
  uidFormat: 'uid 형식이 아닙니다 — 계정 uid(UUID)를 그대로 붙여 넣으세요.',
  transitionFailed: '일시 장애입니다 — 잠시 후 다시 시도하세요',
  notePlaceholder: '예: 메일로 회신함',
  emptyContent: '덧붙인 내용 없음',
  closedNotice: '종결됨 — 상태를 더 바꿀 수 없습니다.',
  loading: '불러오는 중',
  closingHint:
    '종결하면 종결 시각이 기록됩니다. 종결은 담당자만 할 수 있습니다.',
} as const

/** 전환하면 누가 담당자가 되는지 — 계정 이름이 들어가는 자리라 함수다. */
export function assigneeNotice(accountId: string): string {
  return `전환하면 내 계정 ${accountId}가 담당자로 기록됩니다.`
}

/** 종결이 막힌 이유 — 담당자 이름이 들어가는 자리. */
export function assigneeOnlyNotice(assigneeAdminId: string | null): string {
  return `종결은 담당자 ${assigneeAdminId ?? '없음'}만 할 수 있습니다.`
}

/**
 * 전환 실패의 문면.
 *
 * 409만 따로 가르는 것은 다음 행동이 다르기 때문이다 — 충돌은 최신 상태를 보고 다시 판단할 일이고,
 * 나머지는 같은 조작을 다시 시도할 일이다.
 */
export function describeTransitionFailure(error: unknown): string {
  return error instanceof ApiError && error.type === 'inquiry-status-conflict'
    ? INQUIRY_MESSAGES.conflictBanner
    : INQUIRY_MESSAGES.transitionFailed
}

export function isStatusConflict(error: unknown): boolean {
  return error instanceof ApiError && error.type === 'inquiry-status-conflict'
}

export function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.type === 'inquiry-not-found'
}

export function isInvalidQuery(error: unknown): boolean {
  return error instanceof ApiError && error.type === 'invalid-query'
}
