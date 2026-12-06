import { ApiError } from '@/lib/fetch-client'
import type {
  NicknameReviewFilter,
  NicknameReviewVia,
} from '@/schemas/nickname-reviews'
import { TIER_LABELS, scoreText } from './score'
import type { ReviewQuestion, ScoreTier } from './score'

/**
 * 닉네임 검토 화면의 문구 표.
 *
 * **슬러그가 분기 기준이고 한국어 문면은 화면이 정한다** — 서버의 `detail`은 진단용이라 그리지
 * 않는다(회원 화면과 같은 규칙).
 */
export const NICKNAME_REVIEW_MESSAGES = {
  title: '닉네임 검토',
  subtitle:
    '저장된 닉네임의 AI 판정 점수예요. 최고 점수가 높은 순이고, 같으면 최근 판정이 먼저예요.',
  /** 거르기 묶음의 접근 이름 — 화면에 라벨을 그리지 않는다. */
  filterLabel: '검토 상태',
  tableLabel: '닉네임 검토 목록',
  /** `AreaError`가 「{영역} 다시 시도」로 잇는다. */
  listArea: '닉네임 검토 목록',
  loading: '불러오는 중',
  listFailed: '닉네임 검토 목록을 불러오지 못했어요.',
  temporary: '일시 장애예요. 잠시 후 다시 시도하세요.',
  judgedAs: '판정 당시: ',
  unreviewed: '미확인',
  reviewed: '확인됨',
  confirm: '문제없음 확인',
  confirmedTitle: '문제없음으로 확인했어요',
  stale: '그 사이 닉네임이 바뀌었어요. 목록을 새로 불러왔어요.',
  gone: '이미 검토할 수 없는 항목이에요.',
  confirmFailed: '일시 장애로 확인하지 못했어요. 잠시 후 다시 시도하세요.',
  invalidConfirm: '확인할 수 없는 요청이에요. 목록을 새로 불러왔어요.',
  confirmUnknown: '확인 결과를 받지 못했어요. 목록을 새로 불러왔어요.',
  /** 최고 점수 머리의 정렬 표시 — 읽어 주는 이름에는 넣지 않는다(`aria-sort`가 대신한다). */
  sortMark: '↓',
  /** 점수 색 범례 첫 줄 — 기준값은 행·질문마다 달라 숫자 대신 비율로 말한다. */
  legend: '색은 판정 당시 그 질문 기준값 대비예요',
} as const

/** 점수 칸 질문 이름 — 표 머리·최고 점수 칸 툴팁이 같이 쓴다. */
export const QUESTION_LABELS: Record<ReviewQuestion, string> = {
  inappropriate: '부적절',
  political: '정치',
  impersonation: '사칭',
}

/** 범례 단계 칩 — 기준값 대비 비율이다. */
export const LEGEND_TIER_TEXT: Record<Exclude<ScoreTier, 'low'>, string> = {
  caution: `${TIER_LABELS.caution} 50% 이상`,
  high: `${TIER_LABELS.high} 80% 이상`,
}

/** 거르기 표시 이름 — 순서는 `NICKNAME_REVIEW_FILTERS`를 따른다. */
export const FILTER_LABELS: Record<NicknameReviewFilter, string> = {
  UNREVIEWED: '미확인',
  REVIEWED: '확인됨',
  ALL: '전체',
}

/** 거르기마다 빈 목록 안내. */
export const EMPTY_MESSAGES: Record<NicknameReviewFilter, string> = {
  UNREVIEWED: '검토할 닉네임이 없어요.',
  REVIEWED: '확인한 닉네임이 없어요.',
  ALL: '판정된 닉네임이 없어요.',
}

/** 확인된 길 — 상태 칸 둘째 줄의 끝말이다. */
export const VIA_LABELS: Record<NicknameReviewVia, string> = {
  CONFIRM: '확인',
  NICKNAME_CHANGE: '닉네임 변경',
}

/** 표 머리 — 이 순서가 열 순서다. 「동작」은 읽어 주는 이름으로만 남긴다. */
export const NICKNAME_REVIEW_COLUMNS = [
  '닉네임',
  QUESTION_LABELS.inappropriate,
  QUESTION_LABELS.political,
  QUESTION_LABELS.impersonation,
  '최고 점수',
  '판정 시각',
  '상태',
  '동작',
] as const

/** 머리 건수 칩 — 「{n}건」. */
export function countText(totalCount: number): string {
  return `${totalCount}건`
}

/** 표 아래 범위 줄 — 「{from}–{to} / 전체 {n}건」. */
export function rangeText(
  page: number,
  size: number,
  count: number,
  totalCount: number,
): string {
  const from = (page - 1) * size + 1
  return `${from}–${from + count - 1} / 전체 ${totalCount}건`
}

/** 질문 칸 툴팁 — 「판정 당시 기준값 0.20」. */
export function thresholdTooltip(threshold: number): string {
  return `판정 당시 기준값 ${scoreText(threshold)}`
}

/** 최고 점수 칸 툴팁 — 「판정 당시 부적절 기준값 0.70」. 칠한 기준이 어느 질문인지 밝힌다. */
export function maxScoreTooltip(
  question: ReviewQuestion,
  threshold: number,
): string {
  return `판정 당시 ${QUESTION_LABELS[question]} 기준값 ${scoreText(threshold)}`
}

/**
 * 점수 칸 읽기 글자 — 보이는 점수 뒤에 이어 읽힌다. 낮음이 아니면 단계 이름, 툴팁이 있으면 쉼표 뒤에
 * 툴팁 문구(「0.18 높음, 판정 당시 기준값 0.20」의 「 높음, 판정 당시 기준값 0.20」).
 */
export function scoreReadingSuffix(
  tier: ScoreTier,
  tooltip: string | null,
): string {
  const label = TIER_LABELS[tier]
  return `${label === null ? '' : ` ${label}`}${tooltip === null ? '' : `, ${tooltip}`}`
}

/** 행 「문제없음 확인」의 접근 이름 — 「{닉네임} #{코드} 문제없음 확인」. */
export function confirmLabel(nicknameWithCode: string): string {
  return `${nicknameWithCode} ${NICKNAME_REVIEW_MESSAGES.confirm}`
}

function slugOf(error: unknown): string | null {
  return error instanceof ApiError ? error.type : null
}

/**
 * 목록 조회 실패 문면 — 일시 장애만 따로 말하고 나머지는 일반 실패다. 모두 「다시 시도」가 선다.
 * 질의 위반(400 `invalid-query`)은 주소 값을 `validateSearch`가 먼저 접어 두므로 나지 않는 것이
 * 정상이다 — 회원 목록처럼 조건을 되돌릴 거리가 없어 일반 실패로 둔다.
 */
export function listFailureMessage(error: unknown): string {
  return slugOf(error) === 'upstream-unavailable'
    ? NICKNAME_REVIEW_MESSAGES.temporary
    : NICKNAME_REVIEW_MESSAGES.listFailed
}

/**
 * 「문제없음 확인」 실패의 문면과 다시 불러오기 여부.
 *
 * - 409 `nickname-review-stale`: 회원이 그사이 닉네임을 바꿔 다시 판정됐다 — 새 판정을 보이게 받는다.
 * - 404 `nickname-review-not-found`: 그 행이 사라졌다 — 목록에서 걷히게 받는다.
 * - `upstream-unavailable`: 서버가 일을 하지 않았다 — 목록은 그대로 두고 다시 누르게 한다.
 * - 그 밖(네트워크 오류·슬러그 없는 응답·성공 응답 검증 실패): 서버 판정을 받지 못했다. 확인이 됐을
 *   수도 있어 다시 받아 지금 상태를 보인다 — 확인은 멱등이라 남아 있으면 다시 눌러도 안전하다.
 */
export interface ConfirmFailure {
  message: string
  reload: boolean
}

export function classifyConfirmError(error: unknown): ConfirmFailure {
  switch (slugOf(error)) {
    case 'nickname-review-stale':
      return { message: NICKNAME_REVIEW_MESSAGES.stale, reload: true }
    case 'nickname-review-not-found':
      return { message: NICKNAME_REVIEW_MESSAGES.gone, reload: true }
    case 'upstream-unavailable':
      return { message: NICKNAME_REVIEW_MESSAGES.confirmFailed, reload: false }
    case 'invalid-request':
      return { message: NICKNAME_REVIEW_MESSAGES.invalidConfirm, reload: true }
    default:
      return { message: NICKNAME_REVIEW_MESSAGES.confirmUnknown, reload: true }
  }
}
