import { ApiError } from '@/lib/fetch-client'
import type { GlossaryEntry } from '@/schemas/glossary'
import { hasAutoProvenanceReason, hasCanonConflictReason } from './filters'

/**
 * 글로서리 탭의 화면 문구 — 스펙의 표(오류 슬러그 표·판정 표)가 원천이고 코드에서는 이 파일이
 * 그 표다. 같은 문장이 여러 컴포넌트에 흩어지면 표와 어긋난 사본이 남는다.
 *
 * **슬러그가 분기 기준이고 한국어 문면은 화면이 정한다** — 서버가 내리는 `detail`은 진단용
 * 영문이라 그리지 않는다.
 */

/** 표기의 유래. 계약이 값을 늘릴 수 있어 모르는 값은 원값을 그대로 그린다. */
const PROVENANCE_LABELS: Record<string, string> = {
  'exact-match': '정확 대조',
  'llm-generated': '자동 산출',
  manual: '수기 교정',
}

/** 표기를 얻은 단계 — 교정 패널이 「이 표기가 어디서 나왔나」를 보이는 재료다. */
const MATCH_STAGE_LABELS: Record<string, string> = {
  'exact-key': '정확 키 대조',
  fuzzy: '유사 대조',
  'llm-judge': 'LLM 판정',
  transliteration: '음차',
  semantic: '의미역',
  'manual-dict': '수기 사전',
}

/** 수기 사전에서 온 표기는 유래 대신 그 사실을 적는다 — 어드민이 스스로 박은 값이라는 뜻이다. */
const MANUAL_DICT_STAGE = 'manual-dict'

export const GLOSSARY_MESSAGES = {
  loading: '불러오는 중',
  entrySectionTitle: '표기 등재',
  entrySectionBadge: '교정은 명령 적재 · 다음 증분 잡이 소화',
  entrySectionDescription:
    '인물과 비인물 용어를 한 표에 싣습니다 — 처리 대기 목록이 아니라 등재 전체라 검수 필요가 아닌 행이 다수인 것이 정상입니다',
  manualSectionTitle: '비인물 수기 사전',
  manualSectionBadge: '즉시 반영',
  manualSectionDescription:
    '기계가 표기를 못 구하거나 표기가 갈리는 비인물 용어를 사람이 직접 박습니다',
  manualFormHint:
    '같은 표면을 다시 등재하는 것이 곧 교정이고, 철회된 표면의 해제이기도 합니다 — 공백·하이픈·마침표를 턴 키가 같으면 같은 행입니다',
  applyNotice:
    '표기 교정은 즉시 반영이 아닙니다 — 명령으로 적재되고 다음 증분 잡이 소화합니다. 반영 실행은 작품 개요 탭에서 합니다',
  correctionQueued:
    '교정 명령을 적재했습니다 — 즉시 반영이 아니며 반영 실행은 작품 개요 탭에서 합니다',
  correctionCanceled: '명령을 회수했습니다',
  entryWithdrawn:
    '등재를 철회했습니다 — 되살리는 수단은 재등재(표기 교정)뿐입니다',
  manualRegistered: '수기 사전에 즉시 반영했습니다',
  manualWithdrawn: '수기 사전 등재를 철회했습니다',
  emptyEntries: '등재가 없습니다',
  emptyFiltered: '조건에 맞는 표기가 없습니다',
  emptyManualTerms: '수기 사전 등재가 없습니다',
  displayMissing: '표기 미확보 — 음차 유지',
  canonConflictHint:
    '이 행의 표기를 고쳐도 풀리지 않을 수 있습니다 — 모순의 상대가 다른 등재입니다',
  reasonRequired: '철회 사유를 입력하세요',
  blankDisplay: '표기를 입력하세요',
  retry: '다시 시도',
} as const

/** 유래 표시 — 수기 사전에서 온 표기는 그 사실이 유래보다 앞선다. */
export function describeProvenance(entry: GlossaryEntry) {
  if (entry.matchStage === MANUAL_DICT_STAGE) {
    return MATCH_STAGE_LABELS[MANUAL_DICT_STAGE]
  }
  return PROVENANCE_LABELS[entry.provenance] ?? entry.provenance
}

/** 매칭 단계 표시 — 모르는 값은 원값을 그대로 그린다. */
export function describeMatchStage(matchStage: string) {
  return MATCH_STAGE_LABELS[matchStage] ?? matchStage
}

/** 첫 등장은 **통산 회차**다 — 사용자 표면의 (시즌, 시즌 내 회차)와 다른 축임이 문면에 드러난다. */
export function formatFirstAppearance(ordinal: number | null) {
  return ordinal === null ? '기록 없음' : `통산 ${ordinal}화`
}

/** 검수 필요 사유 — 한 행이 둘 다면 둘 다 보인다. 접으면 고쳐도 안 풀리는 갈래가 사라진다. */
export function describeReviewReasons(entry: GlossaryEntry) {
  const reasons: string[] = []
  if (hasAutoProvenanceReason(entry)) reasons.push('자동 산출 표기')
  if (hasCanonConflictReason(entry)) {
    reasons.push(`정본 모순 — 관측된 수렴본 「${entry.canonConflict}」`)
  }
  return reasons
}

/** 소화 대기 행이 보이는 값 — 「무엇으로 고쳐 뒀는가」가 없으면 대기 표시가 재적재를 막지 못한다. */
export function formatPendingCorrection(entry: GlossaryEntry) {
  return `적재한 후 값 「${entry.pendingDisplayKo ?? ''}」`
}

/** 철회 스탬프 한 줄 — 누가 언제 왜 물렀나가 재등재 판단의 근거다. */
export function formatWithdrawStamp(entry: {
  withdrawnBy: string | null
  withdrawnAt: string | null
  withdrawReason: string | null
}) {
  const who = entry.withdrawnBy ?? '알 수 없음'
  const when = entry.withdrawnAt === null ? '' : ` · ${entry.withdrawnAt}`
  const why = entry.withdrawReason === null ? '' : ` · ${entry.withdrawReason}`
  return `${who}${when}${why}`
}

/** 이전 표기 — 마지막 원소가 직전까지 쓰이던 표기다. 교정 패널이 전체를 보인다. */
export function formatSupersededList(superseded: string[]) {
  return superseded.length === 0
    ? '이전 표기 없음'
    : `이전 표기 ${superseded.map((value) => `「${value}」`).join(' → ')}`
}

export interface WriteFailure {
  message: string
  /** 재시도가 곧 복구인 갈래에서만 참이다 — 영영 실패하는 갈래에 재시도 수단을 내지 않는다. */
  retryable: boolean
  /** 목록을 다시 읽어야 화면이 사실과 맞는 갈래인가. */
  stale: boolean
}

/**
 * 실패를 화면 문면으로 옮긴다 — **분기 기준은 슬러그 하나**다.
 *
 * 계약이 규칙 위반으로 거부한 것과 일시 장애로 실패한 것을 가르는 것이 이 함수의 존재
 * 이유다. 앞은 재시도가 영영 실패하고 뒤는 재시도가 곧 복구라, 한 덩어리로 두면 어드민이
 * 원인을 모른 채 무한 재시도한다(NFR-2).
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
        message: '그 행이 더 이상 없습니다',
        retryable: false,
        stale: true,
      }
    case 'correction-pending':
      return {
        message: '이미 교정 명령이 걸려 있습니다',
        retryable: false,
        stale: true,
      }
    case 'command-consumed':
      return {
        message: '이미 소화된 명령입니다',
        retryable: false,
        stale: true,
      }
    case 'contract-rejected':
      return {
        message: '계약이 이 값을 받지 않았습니다 — 다시 시도해도 같습니다',
        retryable: false,
        stale: false,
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
