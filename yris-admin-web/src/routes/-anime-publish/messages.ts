import { ApiError } from '@/lib/fetch-client'
import { missingLanguagesSchema } from '@/schemas/publish'
import type {
  BoundaryPublishResult,
  MetaPublishResult,
  PublishFailureReason,
} from '@/schemas/publish'

/**
 * 화면 문구 한 곳 (큐레이션·개요 탭 선례). JSX에 흩지 않는다 — 스펙의 문안이 바뀌면 고칠 곳이
 * 하나여야 한다(SPEC-FDH-146-publish-web §3.6 5항).
 *
 * 화면 문구는 **한국어 고정**이다. 어드민에 표시 언어 전환이 없다(§5.3 1항) — `lang` 토글은
 * 뷰 콘텐츠의 언어 축이지 화면 언어가 아니다.
 */
export const PUBLISH_MESSAGES = {
  publishPanelEyebrow: 'ANIME PUBLISH',
  publishPanelTitle: '게시 대상 선택과 DynamoDB 업로드',
  publishPanelDescription:
    '승인을 마친 블록만 실립니다. 경계(회차)를 고르면 그 경계의 게시 대기가 통째로 나갑니다 — 노출할 블록 구성은 노출 설정 탭이 정합니다.',
  uploadEyebrow: 'DYNAMODB UPLOAD',
  uploadTitle: '업로드 대상 아이템',
  uploadDescription:
    '승격 큐가 집어갈 아이템입니다. payload는 변환 없이 그대로 올라갑니다.',
  uploadEmpty: '이 경계에 업로드할 대기가 없습니다.',
  visibilityPanelEyebrow: 'CATALOG VISIBILITY',
  visibilityPanelTitle: '작품·회차 공개 상태',
  visibilityPanelDescription:
    '게시된 가이드가 있어도 여기서 닫으면 사용자에게 보이지 않습니다. 작품 축과 회차 축은 서로 전파되지 않습니다.',
  episodeAxisEyebrow: 'EPISODE AXIS',
  episodeAxisTitle: '회차 공개 상태',
  episodeAxisDescription:
    'episode.publish_status — 회차를 눌러 개별로 여닫습니다.',
  episodeAxisEmpty: '적재된 회차가 없습니다',

  metaEyebrow: 'META · core-db',
  metaDescription: '작품 제목·회차·제목 번역을 서빙 DB에 적재',
  metaNotPublished: '아직 적재되지 않았습니다',
  metaPublishAction: '메타 게시',

  boundaryLabel: '게시 경계',
  boundaryEmpty: '적재된 회차가 없어 고를 경계가 없습니다',
  langLabel: '뷰 콘텐츠 언어',

  metricGeneratedViews: '생성된 뷰',
  metricPublished: '게시 중',
  metricPending: '게시 대기',
  /** 지표만 양 언어 합산이라는 사실을 표기로 못 박는다 — 없으면 목록 건수와의 차이가 결함으로 읽힌다. */
  metricLanguageNote: 'ko·en 합산',

  tableBlockColumn: '블록',
  tableStatusColumn: '상태',
  tableCurrentColumn: '현재 게시본',
  tableCompareAction: '비교',
  tableEmptyBeforeApproval: '이 경계는 아직 승인 전입니다.',
  tableEmptyHint:
    '블록 뷰 탭에서 검수·승인하면 여기에 게시 대상으로 나타납니다.',
  publishHintBeforeApproval:
    '승인은 회차 단위로 한꺼번에 이뤄집니다 — 블록 뷰 탭에서 검수를 마치면 여기에 나타납니다.',
  tableCurrentNone: '—',

  visibilityOpened: '공개 중',
  visibilityClosed: '가려짐',
  episodeHideAction: '이 회차 가리기',
  episodeOpenAction: '이 회차 공개',
  animeVisibilityRowTitle: '작품 공개',
  animeVisibilityRowSubtitle:
    'anime.publish_status · 목록·검색·큐레이션 카드 노출을 결정',
  animeHideAction: '작품 숨기기',
  animeOpenAction: '작품 다시 공개',
  animeHideConfirmPrompt: '사용자 화면에서 이 작품을 내립니다.',
  listBadgeRowTitle: '목록 강조',
  listBadgeRowSubtitle:
    '사용자 사이트 작품 목록 맨 앞에 세우고 배지를 붙입니다. 가이드가 준비 중인 작품에는 적용되지 않습니다.',
  listBadgeNone: '없음',
  listBadgeNew: 'NEW',
  listBadgeUpdate: 'UPDATE',

  publishAction: '이 회차 게시',
  publishConfirmAction: '게시 실행',
  cancelAction: '취소',
  retryAction: '재시도',
  publishRunning: '게시하는 중입니다…',
  allPublished: '이 경계는 전부 게시된 상태입니다.',
  metaFirst: '메타를 먼저 올려야 블록을 게시할 수 있습니다.',
  publishHint:
    '확정 전까지 현재 게시본은 그대로 유지됩니다. 되돌리기는 블록 뷰 탭에서 합니다.',
  ceilingFailed:
    '게시 상한 회차를 반영하지 못했습니다. 상한 아이템만 다시 올려야 합니다.',

  comparisonTitle: '게시 대조',
  comparisonCurrentSide: '현재 게시본',
  comparisonActiveSide: '내보낼 활성 판',
  comparisonEmptyCurrent: '한 번도 게시된 적이 없습니다.',
  comparisonCloseAction: '닫기',
  comparisonFooter:
    '지금 나가는 본문과 내보낼 본문을 나란히 확인합니다 — 이 대조는 어떤 상태도 바꾸지 않습니다.',
  comparisonNoVersionControl: '판 선택·되돌리기는 이 화면에 없습니다',
  previewUnknownType:
    '사용자 화면에 이 블록을 그리는 렌더러가 없습니다 — 아래 원문으로 확인해 주세요.',
  previewSchemaMismatch:
    '이 판의 payload가 블록 계약과 어긋나 미리보기를 그릴 수 없습니다 — 아래 원문으로 확인해 주세요.',

  loading: '불러오는 중',
} as const

/** 적재 상태 줄 — `meta.publishedAt`의 `null` 여부 하나가 두 상태를 가른다(§3.3). */
export function formatMetaLoaded(
  loadedEpisodeCount: number,
  publishedAt: string,
): string {
  return `${loadedEpisodeCount}화까지 적재됨 · ${formatDateTime(publishedAt)}`
}

/**
 * 시각은 서버가 준 ISO-8601을 표기로만 바꾼다 — 반올림하거나 상대 시간으로 바꾸지 않는다
 * (§3.3 2항).
 */
export function formatDateTime(iso: string): string {
  const at = new Date(iso)
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${pad(at.getMonth() + 1)}-${pad(at.getDate())} ${pad(at.getHours())}:${pad(at.getMinutes())}`
}

/** 현재 게시본 칸 — 판 번호와 게시 시각. 없으면 `—`다(US-6.2와 같은 사실의 표 표현). */
export function formatCurrentPublished(
  current: { version: number; publishedAt: string } | null,
): string {
  if (current === null) return PUBLISH_MESSAGES.tableCurrentNone
  return `v${current.version} · ${formatDate(current.publishedAt)}`
}

function formatDate(iso: string): string {
  const at = new Date(iso)
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${pad(at.getMonth() + 1)}-${pad(at.getDate())}`
}

/** 메타 게시 결과 — 증가분 3종을 싣는다. 셋이 다 0이면 늘어난 것이 없다고 적는다. */
export function formatMetaPublishResult(result: MetaPublishResult): string {
  const added =
    result.addedSeasonCount +
    result.addedEpisodeCount +
    result.addedTranslationCount
  if (added === 0) return '늘어난 회차가 없습니다'
  return `시즌 ${result.addedSeasonCount}건 · 회차 ${result.addedEpisodeCount}건 · 제목 번역 ${result.addedTranslationCount}건을 적재했습니다`
}

/**
 * 영향 범위 — **두 수를 각각 응답에서 가져온다.**
 *
 * `N`은 업로드 목록의 길이, `M`은 지표다. 승인이 회차 단위 원자라 보통 `M = 2N`이지만
 * (PRD §8 가정), 그 등식을 화면 산식으로 굳히면 가정이 깨질 때 화면이 거짓말한다(§2 블록 4-1항).
 */
export function formatPublishImpact(
  blockCount: number,
  viewCount: number,
): string {
  return `${blockCount}개 블록(뷰 ${viewCount}건)을 DynamoDB에 올리고 published로 마킹합니다.`
}

/** 대기 요약 — 확인 줄을 띄우기 전에 그리는 한 줄. */
export function formatPendingSummary(
  blockCount: number,
  viewCount: number,
): string {
  return `${blockCount}개 블록(${viewCount}개 뷰)이 게시 대기 중입니다.`
}

export function formatPublishSuccess(result: BoundaryPublishResult): string {
  const ceiling =
    result.publishedCeiling === null
      ? PUBLISH_MESSAGES.ceilingFailed
      : `게시 상한 회차는 ${result.publishedCeiling}화입니다.`
  return `${result.published.length}건을 게시했습니다. ${ceiling}`
}

/** 실패 알림은 **성공분이 남는다는 사실을 함께 적는다** — 되돌리지 않기 때문이다(SD-4). */
export function formatPublishFailure(result: BoundaryPublishResult): string {
  return `${result.failed.length}건을 게시하지 못했습니다. 성공한 ${result.published.length}건은 게시된 채 남습니다.`
}

/** 서버 영문 코드를 그대로 노출하지 않는다(§2 블록 16항). */
const FAILURE_REASONS: Record<PublishFailureReason, string> = {
  'upload-failed': 'DynamoDB 업로드가 실패했습니다',
  'marking-rejected': '업로드 뒤 published 마킹이 거부됐습니다',
  'ceiling-upload-failed': '게시 상한 회차 아이템을 올리지 못했습니다',
}

export function failureReasonLabel(reason: PublishFailureReason): string {
  return FAILURE_REASONS[reason]
}

/** 사라질 게시본 경고 — 그 수는 **작품 전체** 기준이다(ARCH §4.1 · FR-13). */
export function formatVisibilityWarning(
  publishedViewCount: number,
  isConfirming: boolean,
): string {
  return isConfirming
    ? `게시된 가이드 ${publishedViewCount}건이 즉시 사라집니다. DynamoDB 아이템과 회차 개별 상태는 그대로 보존되며, 다시 열면 복귀합니다.`
    : `작품을 숨기면 게시된 가이드 ${publishedViewCount}건이 사용자 화면에서 즉시 사라집니다. DynamoDB 아이템은 유지되며, 다시 열면 그대로 복귀합니다.`
}

/** 두 축이 갈렸다는 사실 — 게시 축 pill과 공개 축 chip이 다른 자리에 있어도 놓칠 수 있다. */
export function formatAxisDivergence(absoluteNumber: number): string {
  return `블록은 게시 중이지만 ${absoluteNumber}화는 가려져 있습니다 — 게시 축과 공개 축은 별개입니다.`
}

/** 격리 제외 안내 — 화면이 「빠졌다」를 스스로 판정하지 않고 응답이 준 수만 적는다. */
export function formatExcludedIsolated(
  count: number,
  reasons: string[],
): string {
  const suffix = reasons.length > 0 ? `(${reasons.join(' · ')})` : ''
  return `격리 마커가 붙은 뷰 ${count}건${suffix}은 승격 큐에서 자동 제외됩니다. 목록에 없어도 정상입니다.`
}

const SLUG_MESSAGES: Record<string, string> = {
  'meta-not-published': '메타를 먼저 올려야 블록을 게시할 수 있습니다.',
  'nothing-to-publish': '내보낼 게시 대기가 없습니다. 화면을 새로 읽습니다.',
  'season-axis-unresolved':
    '시즌 정보가 맞지 않아 적재하지 못했습니다. 파이프라인 시즌 축을 확인해 주세요.',
  'absolute-number-conflict':
    '통산 회차 번호가 저장된 값과 어긋나 적재하지 못했습니다.',
  'anime-not-found': '작품을 찾을 수 없습니다.',
  'episode-not-found': '그 회차를 찾을 수 없습니다. 화면을 새로 읽습니다.',
  'invalid-request': '요청이 올바르지 않습니다.',
  'contract-unavailable':
    '파이프라인 계약을 읽지 못했습니다. 잠시 뒤 다시 시도해 주세요.',
}

const FALLBACK_MESSAGE = '처리하지 못했습니다.'

const TITLE_LANGUAGE_NAMES = { ko: '한국어', en: '영어' } as const

/**
 * 작품 공개 거절 — 비어 있는 언어를 문구에 넣는다(§3.5 5~7항). 이 슬러그만 확장 필드를 읽어 고정
 * 문구 표 하나로 끝나지 않는다. 확장 필드가 깨졌으면 언어 없이 적는다 — 무엇이 막혔는지는 그래도 전한다.
 */
function describeTitleMissing(error: ApiError): string {
  const parsed = missingLanguagesSchema.safeParse(error.body?.missingLanguages)
  const subject = parsed.success
    ? `${parsed.data.map((lang) => TITLE_LANGUAGE_NAMES[lang]).join('·')} 작품 제목이`
    : '작품 제목이'
  return `${subject} 비어 있어 공개할 수 없습니다. 작품 관리 화면에서 제목을 채운 뒤 다시 공개해 주세요.`
}

/**
 * 실패 → 화면 문구 (§3.5).
 *
 * 분기의 기준은 `ApiError.type` 슬러그 **하나**다 — HTTP 상태·`detail`로 가르지 않는다.
 * 서버 `detail`은 진단용 영문이라 문구에 붙이지 않는다. 표에 없거나 `null`이면 폴백을 써
 * 화면이 멈추지 않게 한다(§2 오류 5항).
 */
export function describeFailure(error: unknown): string {
  if (!(error instanceof ApiError) || error.type === null) {
    return FALLBACK_MESSAGE
  }
  if (error.type === 'anime-title-missing') return describeTitleMissing(error)
  return SLUG_MESSAGES[error.type] ?? FALLBACK_MESSAGE
}

/** 화면이 낡았다는 뜻의 실패 — 문구에 재조회를 적었으면 실제로도 다시 읽는다(§3.5 3항). */
export function isStaleScreenFailure(error: unknown): boolean {
  if (!(error instanceof ApiError)) return false
  return (
    error.type === 'nothing-to-publish' || error.type === 'episode-not-found'
  )
}
