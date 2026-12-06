import { ApiError } from '@/lib/fetch-client'

/**
 * 삽입곡 링크 탭의 화면 문구 — 스펙의 표(오류 슬러그 표·판정 표)가 원천이고 코드에서는 이
 * 파일이 그 표다(SPEC §3). 같은 문장이 여러 컴포넌트에 흩어지면 표와 어긋난 사본이 남는다.
 *
 * **슬러그가 분기 기준이고 한국어 문면은 화면이 정한다** — 서버가 내리는 `detail`은 진단용이라
 * 그리지 않는다. 예외는 `contract-rejected` 하나다: 계약 예외 메시지에 회차 범위가 받는 형태
 * 안내가 실려 있어 그 문면을 그대로 보인다(ARCH §6 LD-4).
 */

/** 곡 종류 — 저장 폼이 받는 계약 어휘 셋. 목록 표시는 모르는 값이면 원값을 그대로 그린다. */
export const SONG_KINDS = [
  { value: 'OP', label: '오프닝' },
  { value: 'ED', label: '엔딩' },
  { value: 'insert', label: '삽입곡' },
] as const

const KIND_LABELS: Record<string, string> = {
  OP: '오프닝',
  ED: '엔딩',
  insert: '삽입곡',
}

/** 등록 실패 사유 셋 — 모르는 값은 원값 그대로다(계약에 값이 늘어도 목록이 서야 한다). */
const ISSUE_LABELS: Record<string, string> = {
  music_kind_unknown: '종류를 못 읽음',
  music_range_unparsed: '회차 표기 파싱 실패',
  music_range_off_axis: '없는 번호',
}

const PLATFORM_LABELS: Record<string, string> = {
  youtube: 'YouTube',
  spotify: 'Spotify',
}

export const SONG_MESSAGES = {
  loading: '불러오는 중',
  sectionTitle: '삽입곡 검수',
  sectionBadge: '곡은 즉시 반영 · 링크 판정은 명령 적재',
  sectionDescription:
    '파이프라인이 수집한 곡과 외부 링크(YouTube·Spotify)를 한 표에 싣습니다 — 곡 등재·교정은 누르는 즉시 반영되고, 링크 승인·반려·수기 등록은 다음 증분 잡이 소화합니다',
  applyNotice:
    '링크 판정은 즉시 반영이 아닙니다 — 명령으로 적재되고 다음 증분 잡이 소화합니다. 반영 실행은 작품 개요 탭에서 합니다',
  emptySongs: '수집된 곡이 없습니다 — 직접 등록으로 시작하세요',
  emptyFiltered: '조건에 맞는 곡이 없습니다',
  noRemaining: '남은 처리 대상이 없습니다',
  manualProvenance: '사람 입력',
  awaitingRecollection:
    '재수집 대기 — 다음 수집 잡이 링크 후보를 다시 모읍니다',
  platformDegraded:
    'Spotify 접근이 차단돼 자동 수집이 멈춰 있습니다 — 주소 직접 입력으로 세워 주세요',
  songSaved: '즉시 반영됐습니다',
  judgmentQueued:
    '판정을 적재했습니다 — 가이드 반영은 다음 증분 잡 소화 후이고, 반영 실행은 작품 개요 탭에서 합니다',
  judgmentCanceled: '판정을 회수했습니다 — 자리가 판정 전 상태로 돌아갑니다',
  slotLocked:
    '이 자리에 판정이 적재돼 있습니다 — 소화 전에는 회수만 가능합니다',
  episodeRangeHint: '받는 형태: 7 · 1-47 · 100- · 1-47, 1000',
  urlMirrorRejected:
    'youtube.com·youtu.be·open.spotify.com 주소만, 자리의 플랫폼과 맞게 넣어 주세요',
  verifyDueBadge: '확인 기한 지남',
  verifyRecordConfirmTitle:
    '재확인 완료를 기록할까요? 기록 즉시 재검증 기한이 재설정되며 되돌릴 수 없습니다',
  verifyRecorded: '재확인을 기록했습니다 — 재검증 기한이 재설정됩니다',
  verifyFailedBadge: '확인 실패 — 원본 삭제 아님',
  removedBadge: '원본 삭제됨',
  inUseBadge: '사용 중',
  pendingBadge: '소화 대기',
  retry: '다시 시도',
} as const

export function describeKind(kind: string) {
  return KIND_LABELS[kind] ?? kind
}

export function describeIssue(issue: string) {
  return ISSUE_LABELS[issue] ?? issue
}

export function describePlatform(platform: string) {
  return PLATFORM_LABELS[platform] ?? platform
}

/** 원 표기와 저장값을 나란히 — 파싱 결과가 맞는지 눈으로 대조하는 두 축이다(US-1.1). */
export function describeOrdinalSpan(song: {
  startOrdinal: number | null
  endOrdinal: number | null
}) {
  if (song.startOrdinal === null) return null
  if (song.endOrdinal === null) return `${song.startOrdinal}화~ (방영 중)`
  if (song.startOrdinal === song.endOrdinal) return `${song.startOrdinal}화`
  return `${song.startOrdinal}화~${song.endOrdinal}화`
}

/** 적재한 판정의 표기 — 「무엇을 적재해 뒀는가」가 없으면 대기 표시가 재적재를 막지 못한다. */
export function describePendingJudgment(pending: {
  commandType: string
  url: string | null
}) {
  if (pending.url !== null) return `수기 등록 대기 — ${pending.url}`
  if (pending.commandType === 'song_link_reject') return '반려 적재됨'
  if (pending.commandType === 'song_link_confirm') return '승인 적재됨'
  return pending.commandType
}

export interface WriteFailure {
  message: string
  /** 재시도가 곧 복구인 갈래에서만 참이다 — 영영 실패하는 갈래에 재시도 수단을 내지 않는다. */
  retryable: boolean
  /** 목록을 다시 읽어야 화면이 사실과 맞는 갈래인가. */
  stale: boolean
}

/**
 * 실패를 화면 문면으로 옮긴다 — **분기 기준은 슬러그 하나**다(SPEC §3 표).
 *
 * `contract-rejected`만 계약 문면(`detail`)을 그대로 보인다 — 회차 범위가 받는 형태 안내가
 * 그 문면에 실려 오는 경로라, 화면이 다른 말로 바꾸면 안내가 사라진다.
 */
export function describeWriteFailure(error: unknown): WriteFailure {
  const type = error instanceof ApiError ? error.type : null
  switch (type) {
    case 'invalid-request':
      return {
        message: '입력값을 받지 못했습니다',
        retryable: false,
        stale: false,
      }
    case 'not-found':
      return {
        message: '그 링크가 더 이상 없습니다',
        retryable: false,
        stale: true,
      }
    case 'judgment-pending':
      return {
        message: '이 자리에 이미 판정이 걸려 있습니다',
        retryable: false,
        stale: true,
      }
    case 'command-consumed':
      return {
        message: '이미 소화된 판정입니다 — 바꾸려면 다른 후보를 승인하세요',
        retryable: false,
        stale: true,
      }
    case 'contract-rejected': {
      const detail =
        error instanceof ApiError && typeof error.body?.detail === 'string'
          ? error.body.detail
          : null
      return {
        message:
          detail ?? '계약이 이 값을 받지 않았습니다 — 다시 시도해도 같습니다',
        retryable: false,
        stale: false,
      }
    }
    case 'upstream-unavailable':
      return {
        message: '잠시 후 다시 시도해 주세요',
        retryable: true,
        stale: false,
      }
    default:
      return { message: '요청에 실패했습니다', retryable: true, stale: false }
  }
}
