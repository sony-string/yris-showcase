import type { z } from 'zod'
import { ApiError } from '@/lib/fetch-client'
import { MASK_TOKEN } from './masking'

/**
 * 검수 작업대 화면 문구. 스펙의 문구 표가 원천이고, 코드에서는 이 파일이 그 표다 —
 * 같은 문장이 여러 컴포넌트에 흩어지면 표와 어긋난 사본이 남는다.
 */
export const REVIEW_MESSAGES = {
  loading: '불러오는 중',
  isolationItem: '격리됨 — 블록 재생성으로 해소',
  quarantineItem: '미래 내용 누출 의심 — 해제하거나 유지 확인이 필요합니다',
  noVerdictItems: '검수 판단에 걸린 항목이 없습니다',
  missingReason: '원천이 사유를 싣지 않았습니다',
  advisoryHeading: '참고 축 — 상태를 내리지 않습니다',
  pickCard: '프리뷰에서 고칠 카드를 클릭하세요.',
  approveBlockedByHuman: '검역·격리는 확인 체크로 넘길 수 없습니다',
  batchInvalidated: '일괄 승인이 무효화됐습니다 — 자격을 다시 확인하세요',
  cancelApprovalConfirm:
    '승인을 취소하면 검수 전으로 내려갑니다 — 이어서 재생성 명령을 적재하세요',
  cancelApprovalRejected: '게시본이 이미 나갔습니다 — 내림은 게시 탭에서',
  activeVersionLocked: '게시 중 — 되돌리기·내림은 게시 탭에서',
  correctionUnavailable:
    '이 카드는 여기서 고칠 수 없습니다 — 값의 원천 탭에서 수정하세요',
  adminEditedBadge: '사람 수정본',
  viewedVersionBadge: '보는 중',
  backToActiveVersion: '대표 판 보기',
  versionBodyFailed: '판 본문을 불러오지 못했습니다',
  correctionMaskingWarning:
    '이 값은 이름 가림 게이트를 지나지 않고 그대로 게시됩니다 — 미공개 이름을 쓰지 마세요',
  correctionJsonHint:
    '숫자·목록·객체·null 값이라 JSON 원문으로 편집합니다 — 형태를 그대로 유지하세요',
  correctionJsonInvalid: '새 값이 올바른 JSON이 아닙니다',
  // 압축 요약 카드·코드가 만드는 카드는 계약이 지목 행을 내지 않는다 — 값 교정이 아니라 재생성으로 고친다.
  correctionNoTargets:
    '이 뷰에는 값 교정으로 고칠 수 있는 카드가 없습니다 — 블록 재생성이나 재번역으로 고칩니다',
  // 재번역은 번역 뷰의 번역 캐시를 지우는 명령이라 원어 뷰에는 지울 번역이 없다 — 소화기가 명시 거부한다.
  retranslateSourceLang:
    '원어 판은 재번역 대상이 아닙니다 — 번역 탭(KO)에서 적재합니다',
  correctionBlockedCollected:
    '삽입곡 값은 곡 저장(삽입곡 링크 탭)에서 고칩니다 — 이 화면의 값 교정은 다음 수집이 되돌리므로 닫아 두었습니다',
  // 계약이 알린 필드가 이 카드 본문에 없으면 값도 형태도 모른다 — 새 키를 심는 길을 막는다.
  correctionNoPresentFields:
    '계약이 알린 필드가 이 카드 본문에 없어 여기서 고칠 수 없습니다',
  // 사실은 영어로 저장된다 — 한국어 값을 원천에 넣으면 번역문이 원천에 섞인다.
  correctionSourceEnglishOnly: '원천 사실은 영어로 적어 주세요',
  correctionKoFollows: '한국어는 다음 잡에서 재번역으로 따라옵니다',
  // 출처가 없으면 카드가 몇 회차 사실을 합친 것인지 알 수 없다 — 합친 문장을 한 사실에 넣으면 다음 잡에서 문장이 겹친다.
  correctionSourcesPending:
    '이 카드의 회차별 사실 정보가 아직 없습니다 — 다음 잡이 돈 뒤 열립니다',
  correctionEarlierEpisode:
    '앞 회차 문단을 고치면 그 회차 이후 모든 경계 카드가 다음 잡에서 함께 바뀝니다',
  correctionNoSourceFact: '이 카드는 원천 사실을 지목할 수 없습니다',
  correctionRemoveNoSourceFact:
    '이 카드는 원천 사실을 지목할 수 없어 삭제할 수 없습니다',
  // 재개전 카드는 원 키를 다른 교전과 공유한다 — 지우면 같은 원 키의 다른 교전까지 사라진다.
  correctionNotRemovable:
    '이 카드는 삭제할 수 없습니다 — 다른 교전과 원천 사실을 함께 쓰는 카드입니다',
  correctionQueuedNotice:
    '명령은 지금 적재만 되고, 다음 잡(반영 실행)에서 처리됩니다',
  correctionConfirmHeading: '적재 전 확인',
  // 재생성은 블록을 다시 쓰지만 사실 목록 자체는 그대로다 — 카드를 지우려면 카드 삭제를 쓴다.
  regenCannotRemoveCards:
    '블록 재생성 지침으로는 카드를 지우거나 더할 수 없습니다 — 카드를 지우려면 카드를 지목해 카드 삭제를 고르세요',
  commandEnqueued: '명령이 쌓였습니다 — 반영은 증분 잡이 소화할 때 이뤄집니다',
  commandCancelConflict:
    '이미 반영된 명령입니다 — 되돌리려면 반대 방향 교정을 새로 적재하세요',
  shortcutsOff: '단축키 꺼짐',
  emptyViews: '블록 뷰가 없습니다 — 물질화가 끝나면 표시됩니다',
  deepLinkMiss: '주소의 뷰를 찾지 못했습니다',
  // 조작으로 상태가 올라가면 미검수 목록에서 빠진다 — 주소가 틀린 것이 아니라 필터에 걸린 것이다.
  unreviewedFilterMiss:
    '이 블록은 미검수 목록에서 빠졌습니다 — 미검수만 보기를 끄면 이어서 볼 수 있습니다',
  unreviewedFilterOff: '미검수만 보기 끄기',
  emptyCommands: '미소화 명령이 없습니다',
  /** 승인 자격은 서버 재료로 판정하고, 그 사유를 이 문장들로 옮긴다. */
  approveBlockedByStatus: '검증 상태의 뷰만 승인할 수 있습니다',
  approveBlockedByCheck: '확인 체크 전에는 승인할 수 없습니다',
  approveBlockedBySource:
    '원어 판이 검증 상태가 아닙니다 — 원어 탭에서 먼저 처리하세요',
  viewLoadingBlocker: '뷰를 불러오는 중입니다',
  transitionChanged: '전이 조건이 바뀌었습니다 — 자격을 다시 확인하세요',
  holdQuarantineFailed: '검역 유지 확인에 실패했습니다',
  holdNoQuarantine:
    '검역이 걸려 있지 않습니다 — 이미 풀렸거나 판이 바뀌었습니다',
  commandEnqueueFailed: '명령 적재에 실패했습니다',
  factListLink: '이 블록의 사실 목록',
  factPickToggle: '이 카드의 사실 보기',
  factPickCancel: '사실 보기 취소',
  factPickNoTargets: '이 뷰에는 원천 사실을 지목할 수 있는 카드가 없습니다',
  factPickHint:
    '사실을 볼 카드를 누르세요 — 원천 사실을 지목할 수 없는 카드는 고를 수 없습니다',
  rebuildPendingBadge: '다시 만들어질 예정',
  rebuildPendingTab: '다음 증분 잡에서 다시 만들어짐',
  revisitTab: '사람이 고친 뷰라 다시 확인 필요',
  revisitBadge: '다시 볼 뷰',
  revisitNotice:
    '대표가 사람이 고친 판이라 바꾸지 않았습니다 — 새 판을 비교해 고르세요',
  rebuildPendingSourceNotice:
    '이 뷰는 다음 증분 잡에서 다시 만들어질 예정입니다 — 카드 값이 지금 원천 사실과 다를 수 있습니다',
  correctionFactNotFound:
    '이 카드의 원천 사실이 그사이 바뀌었습니다(「사실만 반영」 뒤 이 뷰가 아직 다시 만들어지지 않았을 수 있음) — 사실 목록에서 지금 값을 보고 고치세요',
  correctionFactAmbiguous:
    '같은 대상 키 사실이 한 회차에 둘 이상이라 여기서 고칠 수 없습니다 — 사실 목록에서 대상 전체를 지우세요',
  activeVersionSuppressed: '억제 중 — 억제 해제는 게시 탭에서',
  activeVersionAlreadyActive: '이미 대표 판입니다',
  isolationOverlayItem:
    '본문은 온전합니다 — 필러 회차 배지 쪽 산출 문제로 게시 대상에서 빠졌습니다. 블록 재생성으로만 해소됩니다',
  isolationPreview: '격리 시점 본문 — 게시 대상에서 제외됩니다',
  isolationPreviewOverlay:
    '격리 상태 — 필러 회차 배지 산출 문제, 본문은 온전합니다. 게시 대상에서 제외됩니다',
  quarantineHoldScope:
    '유지 확인은 판단 기록만 남깁니다 — 검역이 풀려야 승인 자격이 열립니다',
  hallucinationAdvisory:
    '심판이 원천 근거 없이 쓰였다고 지목한 서술입니다 — 게시를 막지 않습니다. 발췌는 파이프라인이 영어로 추출·보관하는 서술이라 영문으로 보입니다',
  sourceQualityAdvisory:
    '이 판을 승인하면 원어 판도 함께 승인됩니다. 내용 지적은 원어 심판 담당이라 여기서 확인합니다',
  // 내용 축만 말한다 — 원어 판이 승인 가능한 상태인지는 승인 가드가 따로 말하므로 두 문장이
  // 한 화면에 서도 서로 부딪히지 않는다.
  sourceVerdictPass: '원어 내용 지적 없음',
  qualityNoJudgeLabel: '자동 심판 무판정',
  harnessHistoryLabel: '자동 수리 이력',
  evidenceFold: '지적된 대목 보기',
}

/** 본문에 없는 고칠 필드 — 이름이 문장에 들어간다. */
export function formatCorrectionAbsentFields(fields: string[]) {
  return `본문에 없는 필드라 여기서 고칠 수 없습니다 · ${fields.join(' · ')}`
}

/** 사용자 웹 스키마가 거절하는 교정 — 적재하면 사용자 화면에서 그 블록 전체가 숨는다. */
export function formatRelationLinesBroken(count: number) {
  return `이 값이면 사용자 화면에서 관계선 ${count}개가 끊깁니다 — 상대 인물 이름이 이 관계도의 인물 목록에 없습니다`
}

export function formatUserWebBlockHidden(path: string, reason: string) {
  return `이 값이면 사용자 화면에서 이 블록 전체가 숨겨집니다 — ${path || '본문 최상위'}: ${reason}`
}

const USER_WEB_TYPE_LABELS: Record<string, string> = {
  string: '문자열',
  number: '숫자',
  int: '정수',
  boolean: '참·거짓',
  array: '목록',
  object: '객체',
  null: 'null',
  undefined: '빈 칸',
}

function userWebTypeOf(value: unknown) {
  if (value === null) return 'null'
  if (Array.isArray(value)) return 'array'
  return typeof value
}

function userWebTypeLabel(type: string) {
  return USER_WEB_TYPE_LABELS[type] ?? type
}

/**
 * 사용자 웹 스키마가 거절한 사유. 교정으로 생기기 쉬운 갈래만 우리말로 옮기고, 나머지는 스키마의
 * 문장을 그대로 둔다. `received`는 그 경로의 지금 값이다.
 */
export function describeUserWebIssue(
  issue: z.core.$ZodIssue,
  received: unknown,
) {
  switch (issue.code) {
    case 'invalid_type':
      return `${userWebTypeLabel(issue.expected)} 값이어야 합니다 (지금은 ${userWebTypeLabel(userWebTypeOf(received))})`
    case 'too_small':
      if (issue.origin === 'array') {
        return `항목이 ${issue.minimum}개 이상이어야 합니다`
      }
      if (issue.origin === 'string') {
        return `${issue.minimum}자 이상이어야 합니다`
      }
      return issue.inclusive
        ? `${issue.minimum} 이상이어야 합니다`
        : `${issue.minimum}보다 커야 합니다`
    case 'too_big':
      return issue.inclusive
        ? `${issue.maximum} 이하여야 합니다`
        : `${issue.maximum}보다 작아야 합니다`
    case 'unrecognized_keys':
      return `계약에 없는 키입니다 · ${issue.keys.join(' · ')}`
    case 'invalid_value':
      return `${issue.values.map(String).join(' · ')} 중 하나여야 합니다`
    case 'invalid_format':
      if ('prefix' in issue) return `「${issue.prefix}」로 시작해야 합니다`
      return issue.format === 'url'
        ? '주소(URL) 형식이어야 합니다'
        : `${issue.format} 형식이어야 합니다`
    default:
      return issue.message
  }
}

/** 같은 문장을 여러 회차 사실이 함께 내는 경우 — 한쪽만 고치면 다른 쪽이 옛 문장을 계속 낸다. */
export function formatSharedSentence(episodes: number[]) {
  return `같은 문장이 ${episodes.map((n) => `${n}화`).join('·')} 사실에 함께 있습니다 — 모두 고쳐야 바뀝니다`
}

/** 카드 삭제가 함께 지우는 카드 수 — 사실 하나가 카드 여럿을 싣는 블록(추론 보드 등)에서만 선다. */
export function formatRemoveSiblingCards(count: number) {
  return `이 카드의 원천 사실이 이 뷰에서 카드 ${count}장을 냅니다 — ${count}장이 함께 사라집니다`
}

/** 승인 앞의 확인 체크 — 걸린 항목 수가 문장에 들어간다. */
export function formatApproveGateCheck(count: number) {
  return `위 ${count}건을 확인했습니다`
}

/** 참고 축의 이름 가림 항목 — 가려진 대상 표면이 문장에 들어간다. */
export function formatMaskAdvisory(surfaces: string[]) {
  const targets = surfaces.length > 0 ? ` 대상 · ${surfaces.join(' · ')}` : ''
  return `본문의 ${MASK_TOKEN}는 아직 등장하지 않은 이름을 가린 자리입니다.${targets}`
}

/** 미소화 명령 잔존 사유 — 건수가 문장에 들어간다. */
export function formatPendingCommandBlock(count: number) {
  return `미소화 명령 ${count}건 — 소화되거나 취소되어야 승인할 수 있습니다`
}

/** 프리뷰 머리의 현재 판 표기 — 지금 화면에 그려진 본문이 어느 판인지 밝힌다. */
export function formatViewedVersion(version: number, isActive: boolean) {
  return isActive ? `대표 판 v${version}` : `과거 판 v${version}`
}

/**
 * 과거 판을 열람 중이라는 알림. 검수 판단·조작 패널은 그동안에도 대표 판 기준이라,
 * 지금 보는 판과 판단의 대상이 다르다는 것을 이 문장이 밝힌다.
 */
export function formatPastVersionNotice(
  version: number,
  status: string,
  activeVersion: number | null,
) {
  const judgement =
    activeVersion === null
      ? ' 검수 판단·조작은 대표 판 기준입니다.'
      : ` 검수 판단·조작은 대표 판 v${activeVersion} 기준입니다.`
  return `과거 판 열람 중 — v${version}(${status})은 대표 판이 아닙니다.${judgement}`
}

/** 재생성 신판이 자동 대표가 된 뷰의 배지. 직전 게시 판 번호가 문장에 들어간다. */
export function formatRegenBadge(publishedVersion: number) {
  return `재생성 산출(미승인) — 직전 판 v${publishedVersion}은 계속 게시 중`
}

/** 막힌 판정에 단축키를 눌렀을 때의 알림 — 조용히 무시하지 않는다. */
export function formatShortcutBlocked(reasons: string[]) {
  return `승인 불가 — ${reasons.join(' · ')}`
}

/** 하네스 수리 요약 — 사유 코드 라벨 뒤에 시도·채택이 붙는다. */
export function formatHarnessRepairSummary(
  codeLabel: string,
  roundsAttempted: number | null,
  repairAdopted: boolean,
) {
  if (roundsAttempted === null) return codeLabel
  return `${codeLabel} · 자동 수리 ${roundsAttempted}회 시도, ${repairAdopted ? '수리안 채택' : '반영 안 됨'}`
}

/** 품질 미통과의 중단 사유 병기. */
export function formatQualityStop(stopReasonLabel: string) {
  return `중단 사유 · ${stopReasonLabel}`
}

/** 무판정 참고 문면 — 판정 NULL을 불합격으로 읽지 않는다. */
export function formatQualityNoJudge(stopReasonLabel: string) {
  return `품질 판정이 없습니다 — 불합격이 아닙니다. 정지 사유 · ${stopReasonLabel}`
}

/** 환각 자문 라벨 — 건수가 들어간다. */
export function formatHallucinationLabel(count: number) {
  return `환각 자문 ${count}건`
}

/** 원어 지적 카드 라벨 — 지적 건수가 들어간다. */
export function formatSourceQualityLabel(findingCount: number) {
  return `원어 내용 지적 ${findingCount}건 — 동반 승인 전 확인 필요`
}

/** 원어 fail 카드 문면 — 정지 사유가 있으면 병기한다. */
export function formatSourceQualityAdvisory(stopReasonLabel: string | null) {
  return stopReasonLabel
    ? `${REVIEW_MESSAGES.sourceQualityAdvisory} 원어 채점 정지 사유 · ${stopReasonLabel}`
    : REVIEW_MESSAGES.sourceQualityAdvisory
}

/** 미래 내용 누출 검역을 푼 이력 — 위험 신호가 아니라 정체 표시다. */
export function formatQuarantineReleaseStamp(
  releasedBy: string,
  releasedAt: string,
) {
  return `미래 내용 누출 검역 해제 · ${releasedBy} · ${releasedAt}`
}

/** 검역 유지 확인 스탬프. 재확인하면 마지막 확인자·시각으로 갱신된다(계약 함수가 덮어쓴다). */
export function formatQuarantineStamp(
  confirmedBy: string,
  confirmedAt: string,
) {
  return `검역 유지 확인 · ${confirmedBy} · ${confirmedAt}`
}

/**
 * 409 `transition-conflict`의 확장 속성 `conflicts` — 걸린 뷰와 조건. 형태가 다르면 빈 배열이라
 * 공통 문구로 떨어진다(확장 속성이 없는 서버와도 호환).
 */
function conflictConditions(error: ApiError): string[] {
  const raw = error.body?.conflicts
  if (!Array.isArray(raw)) return []
  return raw.flatMap((row) => {
    const condition = (row as { condition?: unknown } | null)?.condition
    return typeof condition === 'string' ? [condition] : []
  })
}

/** 상태 전이 실패 안내 — 일괄 승인의 409는 전량 무효, 단건은 걸린 조건으로 문구를 가른다. */
export function describePromoteFailure(error: unknown, isBatch: boolean) {
  if (error instanceof ApiError && error.status === 409) {
    if (isBatch) return REVIEW_MESSAGES.batchInvalidated
    if (conflictConditions(error).includes('source-not-approvable')) {
      return REVIEW_MESSAGES.approveBlockedBySource
    }
    return REVIEW_MESSAGES.transitionChanged
  }
  return isBatch ? '일괄 승인에 실패했습니다' : '상태 전이에 실패했습니다'
}

/** 승인 취소 실패 안내 — 게시본이 나간 경우(또는 조건 정보가 없는 409)만 내림 안내다. */
export function describeCancelApprovalFailure(error: unknown) {
  if (error instanceof ApiError && error.status === 409) {
    const conditions = conflictConditions(error)
    return conditions.length === 0 || conditions.includes('published')
      ? REVIEW_MESSAGES.cancelApprovalRejected
      : REVIEW_MESSAGES.transitionChanged
  }
  return '승인 취소에 실패했습니다'
}

/** 대표 지정 실패 안내 — 409의 확장 속성 `reason`(게시 중·억제 중·이미 대표)으로 문구를 가른다. */
export function describeActiveVersionFailure(error: unknown) {
  if (error instanceof ApiError && error.status === 409) {
    const reason = error.body?.reason
    if (reason === 'suppressed') return REVIEW_MESSAGES.activeVersionSuppressed
    if (reason === 'already-active') {
      return REVIEW_MESSAGES.activeVersionAlreadyActive
    }
    return REVIEW_MESSAGES.activeVersionLocked
  }
  return '대표 지정에 실패했습니다'
}

/** 검역 유지 확인 실패 안내 — 검역이 없는(그사이 풀린) 409만 다른 문장을 쓴다. */
export function describeHoldQuarantineFailure(error: unknown) {
  if (error instanceof ApiError && error.type === 'no-quarantine') {
    return REVIEW_MESSAGES.holdNoQuarantine
  }
  return REVIEW_MESSAGES.holdQuarantineFailed
}

/** 명령 취소 실패 안내 — 409(이미 소화)만 다른 조치를 안내한다. */
export function describeCommandCancelFailure(error: unknown) {
  if (error instanceof ApiError && error.status === 409) {
    return REVIEW_MESSAGES.commandCancelConflict
  }
  return '명령 취소에 실패했습니다'
}

/** 「사실 교정 반영됨({시각}) — …」 — 다시 만들어질 예정인 뷰의 상세 머리 줄. */
/** 다시 만들어질 까닭과 승인 영향 — 서버가 아직 싣지 않으면(null) 사실 교정으로 읽는다. */
const REBUILD_ORIGIN_LINES = {
  fact: {
    cause: '사실 교정 반영됨',
    approval: '사실 교정만으로 바뀌면 승인은 이어집니다',
  },
  reveal: {
    cause: '공개 회차 변경 반영됨',
    approval:
      '공개 회차를 앞당긴 이름만 바뀌면 승인은 이어지고, 늦춘 이름이 있으면 다시 승인해야 합니다',
  },
  both: {
    cause: '사실 교정·공개 회차 변경 반영됨',
    approval:
      '사실 교정과 공개 회차 앞당김만으로 바뀌면 승인은 이어지고, 늦춘 이름이 있으면 다시 승인해야 합니다',
  },
} as const

export function formatRebuildPendingLine(
  recordedAt: string,
  origin: keyof typeof REBUILD_ORIGIN_LINES | null = null,
) {
  const { cause, approval } = REBUILD_ORIGIN_LINES[origin ?? 'fact']
  return `${cause}(${recordedAt}) — 다음 증분 잡에서 이 뷰가 다시 만들어집니다. ${approval}`
}

/**
 * 블록 뷰 원천 사실 고치기 적재 실패 — 사실이 그사이 바뀌었거나(404) 같은 키가 둘이면(409)
 * 사실 목록으로 안내한다. 그 밖은 기존 적재 실패 문구다.
 */
export function describeCorrectionEnqueueFailure(error: unknown) {
  const type = error instanceof ApiError ? error.type : null
  if (type === 'fact-not-found') {
    return {
      message: REVIEW_MESSAGES.correctionFactNotFound,
      linksFactList: true,
    }
  }
  if (type === 'fact-ambiguous') {
    return {
      message: REVIEW_MESSAGES.correctionFactAmbiguous,
      linksFactList: true,
    }
  }
  return { message: REVIEW_MESSAGES.commandEnqueueFailed, linksFactList: false }
}

export type CorrectionEnqueueFailure = ReturnType<
  typeof describeCorrectionEnqueueFailure
>
