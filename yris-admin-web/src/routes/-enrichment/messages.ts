import { FAILED_CONDITIONS } from '@/api/enrichment'
import { ApiError } from '@/lib/fetch-client'

/**
 * 보강 후보 탭의 화면 문구 — 스펙의 표(빈 값 여덟 갈래·조건 배지·오류 슬러그)가 원천이고
 * 코드에서는 이 파일이 그 표다(SPEC-FDH-143-web §3). 같은 문장이 여러 컴포넌트에 흩어지면
 * 표와 어긋난 사본이 남는다.
 *
 * **슬러그가 분기 기준이고 한국어 문면은 화면이 정한다** — 서버가 내리는 `detail`은 진단용
 * 영문이라 그리지 않는다(`lib/fetch-client.ts` 규약).
 */

/**
 * 미통과 조건 5종의 화면 이름 — 조건 배지와 좁히기 드롭다운이 **같은 말**을 쓴다.
 *
 * 어휘가 서버와 갈리면 400이 아니라 조용히 0건이 오므로, 슬러그의 원천은 `api/enrichment.ts`
 * 하나이고 여기는 그 어휘의 화면 이름만 든다(SPEC §8).
 */
export const CONDITION_BADGES = [
  { condition: FAILED_CONDITIONS[0], label: '① 줄 인용' },
  { condition: FAILED_CONDITIONS[1], label: '② 신뢰도' },
  { condition: FAILED_CONDITIONS[2], label: '③ 전방 누출 없음' },
  { condition: FAILED_CONDITIONS[3], label: '④ 하네스' },
  { condition: FAILED_CONDITIONS[4], label: '⑤ 신규 엔티티 없음' },
] as const

/** 하네스가 멈춘 갈래의 한국어 이름. 모르는 값은 계약값 원문 그대로다(ARCH §5). */
const STOP_REASON_NAMES: Record<string, string> = {
  pass: '통과',
  k_reached: '수리 한도 도달',
  rejected_unsafe: '안전 사유 기각',
  no_progress: '수리 진전 없음',
  round0_unsafe: '첫 판정에서 안전 사유',
}

export function describeStopReason(stopReason: string) {
  return STOP_REASON_NAMES[stopReason] ?? stopReason
}

export const ENRICHMENT_MESSAGES = {
  loading: '불러오는 중…',
  listLabel: '보강 후보 목록',
  /** 좁히기 없이 전체가 0건 — 큐가 실제로 비었다(FR-9). */
  emptyQueue: '대기 후보가 없습니다',
  /** 좁힌 결과만 0건 — 데이터가 없는 것인지 조건이 좁은 것인지 갈라 적는다. */
  emptyNarrowed: '조건에 맞는 후보가 없습니다',

  // 빈 값 여덟 갈래 — 컬럼마다 뜻이 달라 하나의 「없음」으로 뭉치지 않는다(SD-7).
  missingTargetLabel: '회차 제목 미확보',
  missingConfidence: '점수 없음',
  missingThreshold: '임계값 기록 없음',
  brokenContent: '구조 파손 — 본문 키가 없는 후보',
  emptyCitations: '인용 0건',
  emptyEntityRefs: '참조 0건',
  emptyFindings: '지적 없음',
  harnessNotRun: '하네스 미실행',

  // 카드 재료의 자리 이름.
  targetLabelTitle: '회차 제목',
  blockTypeTitle: '블록 종류',
  confidenceTitle: '신뢰도',
  thresholdTitle: '임계값',
  contentTitle: '본문',
  payloadTitle: '구조 본문 전량',
  citationTitle: '인용 줄 번호',
  entityRefTitle: '참조 엔티티 키',
  conditionTitle: '수용 조건',
  findingTitle: '하네스 지적',
  stopReasonTitle: '하네스 정지 사유',
  findingCriterion: '채점 기준',
  findingTarget: '대상',
  findingReason: '사유',
  findingEvidenceLine: '근거 줄',

  /** 뷰가 등재 여부를 싣지 않는다 — 간극을 문장으로 드러내고 글로서리 탭 길을 낸다(ARCH §7). */
  entityRefGap: '어느 참조가 미등재인지는 이 탭이 말하지 못합니다',
  entityRefGapLink: '글로서리 탭에서 대조',

  // 판정 축 — 「반영 대기」라는 사람 말은 화면이 만든다. 서버는 세 값만 내린다(ARCH §5).
  promotePendingBadge: '승격 요청함 · 반영 대기',
  rejectPendingBadge: '반려 요청함 · 반영 대기',
  pendingNotice: '즉시 반영이 아니며 다음 증분 잡이 소화합니다',

  // 조작.
  promoteAction: '승격',
  rejectAction: '반려',
  withdrawAction: '취소',
  promoteDialogTitle: '후보 승격',
  rejectDialogTitle: '후보 반려',
  withdrawDialogTitle: '판정 취소',
  promoteSubmit: '승격 요청',
  rejectSubmit: '반려 요청',
  withdrawSubmit: '취소 요청',
  dialogClose: '닫기',
  promoteReasonLabel: '승격 사유',
  rejectReasonLabel: '반려 사유',
  withdrawReasonLabel: '취소 사유',
  optionalReason: '선택',
  requiredReason: '필수',
  /** 사유 칸이 승격·반려에서 같은 모양이라, 한쪽만 관문인 것을 문장으로도 적는다(SD-8). */
  optionalReasonHint: '사유는 선택 입력입니다 — 비워도 요청이 나갑니다',
  requiredReasonHint: '사유를 적어야 반려 요청이 나갑니다',
  withdrawNotice: '취소는 롤백이 아니라 소화 전 회수입니다',

  // 좁히기.
  filterLabel: '보강 후보 좁히기',
  blockTypeFilterLabel: '블록 종류',
  failedConditionFilterLabel: '미통과 조건',
  episodeFromLabel: '회차 시작',
  episodeToLabel: '회차 끝',
  allOption: '전체',
  reversedRange: '시작 회차가 끝 회차보다 큽니다',

  // 쪽 나누기.
  paginationLabel: '보강 후보 목록 페이지',

  // 실패 문면 — 분기 기준은 슬러그 하나다(SPEC §3 오류 표).
  invalidRequest: '반려 사유를 입력하세요',
  invalidQuery: '조회 조건이 올바르지 않습니다',
  notFound: '그 후보가 더 이상 대기 목록에 없습니다',
  decisionPending: '이미 판정이 걸린 후보입니다',
  commandConsumed: '이미 반영된 판정이라 거둘 수 없습니다',
  contractRejected: '계약이 이 요청을 받지 않았습니다 — 다시 시도해도 같습니다',
  upstreamUnavailable: '잠시 후 다시 시도해 주세요',
  unknownFailure: '요청에 실패했습니다',
  retry: '다시 시도',
} as const

export interface RequestFailure {
  /** 슬러그가 무엇이든 화면이 정한 한국어 한 줄. */
  message: string
  /** 재시도가 곧 복구인 갈래에서만 참이다 — 영영 실패하는 갈래에 재시도 수단을 내지 않는다. */
  retryable: boolean
  /** 「화면이 낡았다」는 사실 자체인 갈래 — 목록을 다시 받아야 카드가 옳은 축으로 선다(FR-8). */
  refreshes: boolean
  /** 입력 자체가 거부된 갈래 — 다이얼로그를 닫지 않고 입력칸 옆에 사유를 붙인다. */
  keepsDialogOpen: boolean
  /** 좁히기가 거부된 갈래 — 기본값으로 되돌려 다시 읽는다. */
  resetsFilters: boolean
}

const BASE_FAILURE = {
  retryable: false,
  refreshes: false,
  keepsDialogOpen: false,
  resetsFilters: false,
}

/** 실패를 화면 문면과 후속 행동으로 옮긴다 — 목록 조회와 쓰기 셋이 같은 표를 읽는다. */
export function describeFailure(error: unknown): RequestFailure {
  const type = error instanceof ApiError ? error.type : null
  switch (type) {
    case 'invalid-request':
      return {
        ...BASE_FAILURE,
        message: ENRICHMENT_MESSAGES.invalidRequest,
        keepsDialogOpen: true,
      }
    case 'invalid-query':
      return {
        ...BASE_FAILURE,
        message: ENRICHMENT_MESSAGES.invalidQuery,
        resetsFilters: true,
      }
    case 'not-found':
      return {
        ...BASE_FAILURE,
        message: ENRICHMENT_MESSAGES.notFound,
        refreshes: true,
      }
    case 'decision-pending':
      return {
        ...BASE_FAILURE,
        message: ENRICHMENT_MESSAGES.decisionPending,
        refreshes: true,
      }
    case 'command-consumed':
      return {
        ...BASE_FAILURE,
        message: ENRICHMENT_MESSAGES.commandConsumed,
        refreshes: true,
      }
    // 재시도가 영영 실패한다 — 계약이 형태 검증 사유로 거부한 것이다(ARCH §6 D-5).
    case 'contract-rejected':
      return { ...BASE_FAILURE, message: ENRICHMENT_MESSAGES.contractRejected }
    case 'upstream-unavailable':
      return {
        ...BASE_FAILURE,
        message: ENRICHMENT_MESSAGES.upstreamUnavailable,
        retryable: true,
      }
    default:
      return {
        ...BASE_FAILURE,
        message: ENRICHMENT_MESSAGES.unknownFailure,
        retryable: true,
      }
  }
}

/** 건수 줄 — 「1–20 / 121건 · 쪽당 20건」 꼴. 빈 쪽이면 범위를 적지 않는다. */
export function formatCountLine(
  page: number,
  size: number,
  rowCount: number,
  totalCount: number,
) {
  const sizeNote = `쪽당 ${size}건`
  if (rowCount === 0) return `${totalCount}건 · ${sizeNote}`
  const first = (page - 1) * size + 1
  return `${first}–${first + rowCount - 1} / ${totalCount}건 · ${sizeNote}`
}
