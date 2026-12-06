import type { BadgeVariant } from '@astryxdesign/core'
import type { StageState } from '@/schemas/anime-overview'

/**
 * 잡·단계·구간·시각의 표시 규칙. 계약이 값을 늘릴 수 있는 자리는 전부 폴백을 둔다 —
 * 모르는 값 하나가 행을 죽이지 않고 받은 문자열 그대로 화면에 남는다.
 */

export interface StatusBadge {
  label: string
  variant: BadgeVariant
  /** 취소는 같은 회색이되 한 톤 약하게 — 대기와 눈으로 갈린다. */
  isWeakened?: boolean
}

const JOB_STATUS_BADGES: Record<string, StatusBadge> = {
  queued: { label: '대기', variant: 'neutral' },
  running: { label: '실행 중', variant: 'info' },
  succeeded: { label: '성공', variant: 'success' },
  failed: { label: '실패', variant: 'error' },
  canceled: { label: '취소', variant: 'neutral', isWeakened: true },
}

export function describeJobStatus(status: string): StatusBadge {
  return JOB_STATUS_BADGES[status] ?? { label: status, variant: 'neutral' }
}

/** 「사실만 반영」 잡 유형 — 원천 사실 명령만 소화하고 뷰는 다시 만들지 않는다. */
export const FACT_APPLY_JOB_TYPE = 'fact_apply'

const JOB_TYPE_LABELS: Record<string, string> = {
  [FACT_APPLY_JOB_TYPE]: '사실만 반영',
}

/** 잡 유형 이름 — 아는 것만 한국어로, 나머지는 원래 글자. */
export function describeJobType(jobType: string) {
  return JOB_TYPE_LABELS[jobType] ?? jobType
}

/** 행·히어로의 유형 표기 — 이름이 있는 유형은 「원래 글자 · 이름」. */
export function formatJobType(jobType: string) {
  const label = describeJobType(jobType)
  return label === jobType ? jobType : `${jobType} · ${label}`
}

/**
 * 「사실만 반영」이 실제로 도는 단계. 나머지는 건너뛴다 — 작업 이력 응답에 건너뜀 표시가 없어
 * 화면이 이 목록으로 가른다. 파이프라인이 실행 단계를 바꾸면 이 목록도 바꾼다.
 */
export const FACT_APPLY_RUN_STAGES = ['score', 'process', 'materialize']

/** 잡이 큐에 있거나 도는 중이면 그 작품에 발주를 걸 수 없다. */
export function isActiveJobStatus(status: string) {
  return status === 'queued' || status === 'running'
}

/**
 * 계약이 고정한 단계 9키를 파이프라인이 실제로 도는 순서로 둔다. 화면은 이 배열만 보고 그린다 —
 * 응답 객체의 키 순서는 서버·직렬화 사정에 따라 흔들리므로 순서의 근거로 쓰지 않는다.
 */
const STAGE_ORDER = [
  'collect',
  'mapping_validate',
  'subtitle_derive',
  'extract',
  'reconcile',
  'score',
  'enrich',
  'process',
  'materialize',
]

const STAGE_LABELS: Record<string, string> = {
  collect: '수집',
  subtitle_derive: '자막 유도',
  mapping_validate: '매핑 검증',
  extract: '추출',
  reconcile: '정합',
  enrich: '보강',
  process: '가공',
  score: '채점',
  materialize: '물질화',
}

/** 「사실만 반영」의 물질화 단계는 뷰를 만들지 않고 다시 만들 뷰를 기록한다. */
const FACT_APPLY_STAGE_LABELS: Record<string, string> = {
  materialize: '다시 만들 뷰 기록',
}

const STAGE_STATUS_LABELS: Record<string, string> = {
  pending: '대기',
  running: '진행 중',
  done: '완료',
  failed: '실패',
}

/** 실패한 단계 뒤에 남은 대기를 부르는 이름 — 순서에서 파생되는 화면 표기다. */
export const HALTED_STAGE_LABEL = '중단'

/** 그 잡 유형이 돌지 않는 단계를 부르는 이름 — 완료로 그리지 않는다. */
export const SKIPPED_STAGE_LABEL = '건너뜀'

export function describeStage(key: string, jobType?: string) {
  const factApplyLabel =
    jobType === FACT_APPLY_JOB_TYPE ? FACT_APPLY_STAGE_LABELS[key] : undefined
  return factApplyLabel ?? STAGE_LABELS[key] ?? key
}

export function describeStageStatus(status: string) {
  return STAGE_STATUS_LABELS[status] ?? status
}

export interface StageView {
  key: string
  state: StageState
  /**
   * 실패한 단계 뒤에 남은 대기. 잡이 거기서 멈췄으니 화면은 '중단'이라 부르지만,
   * 응답이 실은 pending 그대로다 — 값이 아니라 순서에서 나오는 표기다.
   */
  isHalted: boolean
  /** 그 잡 유형이 돌지 않는 단계 — 응답은 완료로 오지만 화면은 건너뜀으로 그린다. */
  isSkipped: boolean
}

/**
 * 화면에 그릴 단계 줄을 만든다. 알려진 9키를 고정 순서로 먼저, 계약이 새로 더한 키는
 * 받은 순서대로 뒤에 붙인다 — 모르는 단계 하나가 아는 단계들의 순서를 흔들지 않는다.
 */
export function buildStageViews(
  stageStates: Record<string, StageState>,
  jobType?: string,
): StageView[] {
  const known = STAGE_ORDER.filter((key) => key in stageStates)
  const unknown = Object.keys(stageStates).filter(
    (key) => !STAGE_ORDER.includes(key),
  )
  const ordered = [...known, ...unknown]
  const failedAt = ordered.findIndex(
    (key) => stageStates[key].status === 'failed',
  )
  return ordered.map((key, index) => ({
    key,
    state: stageStates[key],
    isHalted:
      failedAt !== -1 &&
      index > failedAt &&
      stageStates[key].status === 'pending',
    isSkipped:
      jobType === FACT_APPLY_JOB_TYPE &&
      STAGE_ORDER.includes(key) &&
      !FACT_APPLY_RUN_STAGES.includes(key),
  }))
}

/**
 * 구간은 값과 표식 한 쌍이라 상태가 셋이다 — 정상 구간 / 아직 말할 수 없음 / 공집합.
 * 공집합은 신규 회차 0인 명령 소화 전용 잡이라 "모른다"와 뭉뚱그리면 안 된다.
 */
export function formatEpisodeRange(
  range: { start: number; end: number } | null,
  isEmpty: boolean | null,
  jobType?: string,
) {
  // 「사실만 반영」은 회차를 다루지 않는다 — 공집합 표식이 아니라 유형으로 가른다.
  if (jobType === FACT_APPLY_JOB_TYPE) return '회차 없음(사실만 반영)'
  if (isEmpty) return '신규 회차 없음(명령 소화)'
  if (!range) return '아직 말할 수 없음'
  return `${range.start}–${range.end}화`
}

// 시각 서식은 활동 기록 탭이 두 번째 사용처가 되면서 `lib/format-timestamp.ts`로 올렸다
// (SPEC-FDH-144-commands §3). 기존 호출부가 그대로 읽도록 여기서 다시 내보낸다.
export { formatTimestamp } from '@/lib/format-timestamp'
