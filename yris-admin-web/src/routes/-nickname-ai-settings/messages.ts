import { ApiError } from '@/lib/fetch-client'
import { formatTimestamp } from '@/lib/format-timestamp'
import type {
  NicknameAiAttemptLimit,
  NicknameAiAttemptLimitField,
} from '@/schemas/nickname-ai-attempt-limit'
import type { NicknameAiQuestion } from '@/schemas/nickname-ai-thresholds'
import { limitText } from './attempt-limit-form'
import type {
  AttemptLimitChange,
  AttemptLimitError,
} from './attempt-limit-form'
import { thresholdText } from './form'
import type { ThresholdChange, ThresholdError } from './form'

/**
 * 닉네임 판정 설정 화면의 문구 표 (SPEC-FDH-327-admin-web §3.4가 정본).
 *
 * **슬러그가 분기 기준이고 한국어 문면은 화면이 정한다** — 서버의 `detail`은 진단용 영문이라 그리지
 * 않는다(닉네임 검토·회원 화면과 같은 규칙).
 */

/** 설정 카드 둘 — 열린 확인 창도, 저장 실패 문구도 이 이름으로 가른다. */
export type SettingsCard = 'thresholds' | 'attempt-limit'

export const NICKNAME_AI_SETTINGS_MESSAGES = {
  /** 사이드바 메뉴 라벨과 h1이 이 문면이다. */
  title: '닉네임 판정 설정',
  intro:
    'AI가 질문마다 0~1 점수를 매기고, 점수가 그 질문의 기준값 이상이면 닉네임을 막아요. 낮출수록 더 많이 막아요. 문자 검사·금칙어·예약어에서 먼저 막힌 닉네임은 기준값과 상관없어요.',
  loading: '불러오는 중',
  configured: '설정됨',
  neverChanged: '아직 바꾼 적 없음',
  save: '저장',
  confirmAction: '바꾸기',
  cancel: '취소',
  storeUnavailable:
    '설정 저장소에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.',
  saveUnknown: '저장 결과를 받지 못했어요. 지금 값을 다시 불러왔어요.',
} as const

/** 기준값 카드 문구. */
export const THRESHOLD_MESSAGES = {
  /** 카드 이름 — `AreaError`가 「{영역} 다시 시도」로 잇고, 폼의 접근 이름이다. */
  area: '닉네임 판정 기준값',
  loadFailed: '기준값을 불러오지 못했어요.',
  confirmTitle: '기준값 변경 확인',
  confirmDescription: '아래 기준값만 바뀌어요.',
  /** 확인 창 목록의 접근 이름. */
  confirmListLabel: '바뀌는 기준값',
  savedTitle: '기준값을 저장했어요',
  invalid:
    '서버가 이 값을 받지 않았어요. 세 값이 0~1, 소수 둘째 자리까지인지 확인해 주세요.',
} as const

/** 거절 시도 한도 카드 문구. */
export const ATTEMPT_LIMIT_MESSAGES = {
  /** 카드 제목 — `AreaError`가 「{영역} 다시 시도」로 잇고, 폼의 접근 이름이다. */
  area: '거절 시도 한도',
  description:
    '닉네임 저장이 문자 검사·판정으로 시간 창 안에 이 횟수만큼 거절되면, 그 회원의 새 닉네임 저장을 잠시 막아요. 기준값과 따로 저장해요.',
  loadFailed: '거절 시도 한도를 불러오지 못했어요.',
  partlyDefault: '일부 기본값 사용 중',
  confirmTitle: '거절 시도 한도 변경 확인',
  confirmDescription:
    '횟수는 다음 판정부터, 시간 창은 새로 세기 시작하는 회원부터 쓰여요.',
  /** 확인 창 목록의 접근 이름. */
  confirmListLabel: '바뀌는 거절 시도 한도',
  savedTitle: '거절 시도 한도를 저장했어요',
  invalid:
    '서버가 이 값을 받지 않았어요. 횟수는 1~100, 시간 창은 1~1440분 정수인지 확인해 주세요.',
} as const

/** 기준값 행의 이름과 한 줄 설명 — 순서는 `NICKNAME_AI_QUESTIONS`를 따른다. */
export const QUESTION_COPY: Record<
  NicknameAiQuestion,
  { label: string; description: string }
> = {
  inappropriate: {
    label: '부적절',
    description: '욕설·비하·혐오·성적 표현 등',
  },
  political: { label: '정치', description: '정치인·정당·이념·정치 은어' },
  impersonation: {
    label: '운영진 사칭',
    description: '운영진·관리자·공식 계정 흉내',
  },
}

/** 한도 행의 이름·한 줄 설명·단위 — 순서는 `NICKNAME_AI_ATTEMPT_LIMIT_FIELDS`를 따른다. */
export const ATTEMPT_LIMIT_FIELD_COPY: Record<
  NicknameAiAttemptLimitField,
  { label: string; description: string; unit: string }
> = {
  maxRejections: {
    label: '횟수',
    description: '시간 창 안에서 이만큼 거절되면 저장을 막아요',
    unit: '번',
  },
  windowMinutes: {
    label: '시간 창',
    description: '1분~24시간(1~1440분)',
    unit: '분',
  },
}

export const THRESHOLD_ERROR_MESSAGES: Record<ThresholdError, string> = {
  'not-number': '0~1 사이 숫자를 넣어 주세요.',
  'out-of-range': '0 이상 1 이하로 넣어 주세요.',
  'too-precise': '소수 둘째 자리까지만 넣을 수 있어요.',
}

/** 한도 칸 오류 — 범위 문구만 칸마다 다르다. */
export function attemptLimitErrorText(
  field: NicknameAiAttemptLimitField,
  error: AttemptLimitError,
): string {
  if (error === 'not-integer') return '정수를 넣어 주세요.'
  return field === 'maxRejections'
    ? '1 이상 100 이하로 넣어 주세요.'
    : '1 이상 1440 이하로 넣어 주세요.'
}

/** 기준값 칩 — 따로 정했으면 「설정됨」, 아니면 「기본값 사용 중 (<기본값>)」. */
export function stateChipText(configured: boolean, defaultValue: number) {
  return configured
    ? NICKNAME_AI_SETTINGS_MESSAGES.configured
    : `기본값 사용 중 (${thresholdText(defaultValue)})`
}

/**
 * 한도 칩 — 카드 머리에 하나. 둘 다 따로 정했으면 「설정됨」(기준값 「설정됨」 칩 색), 아니면 기본값 칩
 * 색이다. 둘 다 기본값이면 기본 한도를 함께 적는다.
 */
export function attemptLimitChip(limit: NicknameAiAttemptLimit): {
  text: string
  isConfigured: boolean
} {
  const configured = [
    limit.maxRejections.configured,
    limit.windowMinutes.configured,
  ]
  if (configured.every(Boolean)) {
    return {
      text: NICKNAME_AI_SETTINGS_MESSAGES.configured,
      isConfigured: true,
    }
  }
  if (configured.some(Boolean)) {
    return { text: ATTEMPT_LIMIT_MESSAGES.partlyDefault, isConfigured: false }
  }
  return {
    text: `기본값 사용 중 · ${limitText(
      limit.defaultValue.windowMinutes,
      limit.defaultValue.maxRejections,
    )}`,
    isConfigured: false,
  }
}

/** 바뀐 질문 한 줄 — 「부적절 0.70 → 0.50」. */
export function changeText(change: ThresholdChange) {
  return `${QUESTION_COPY[change.question].label} ${thresholdText(change.before)} → ${thresholdText(change.after)}`
}

/** 바뀐 한도 한 줄 — 「1시간 10번 → 30분 5번」. */
export function attemptLimitChangeText(change: AttemptLimitChange) {
  const { before, after } = change
  return `${limitText(before.windowMinutes, before.maxRejections)} → ${limitText(after.windowMinutes, after.maxRejections)}`
}

/**
 * 마지막 변경 줄 — 「마지막 변경 2026-10-21 17:05 · admin-example2」 또는 「아직 바꾼 적 없음」. 시각은 공용
 * 서식(브라우저 시간대)이고, 읽지 못하면 받은 글자 그대로다. 바꾼 사람이 비면 시각만 적는다.
 */
export function lastChangeText(
  updatedAt: string | null,
  updatedBy: string | null,
) {
  if (updatedAt === null) return NICKNAME_AI_SETTINGS_MESSAGES.neverChanged
  const by = updatedBy === null ? '' : ` · ${updatedBy}`
  return `마지막 변경 ${formatTimestamp(updatedAt)}${by}`
}

/**
 * 저장 실패의 안내와 다시 불러오기 여부. 입력 칸은 어느 경우에도 그대로 둔다. 슬러그로만 가른다.
 *
 * - `invalid-request`: 서버가 값을 받지 않았다 — 그 카드의 범위 안내를 보이고 다시 받지 않는다.
 * - `upstream-unavailable`: 설정 저장소에 닿지 못했다 — 다시 받지 않는다(서버가 실제로는 썼을 수
 *   있지만 감수한다. 화면을 다시 열면 실제 값이 보인다).
 * - 그 밖(네트워크 오류·슬러그 없는 응답·성공 응답 검증 실패): 저장됐는지 모른다. 그 카드만 다시 받아
 *   지금 값을 보인다 — 저장됐다면 칸과 서버 값이 같아져 「저장」이 꺼진다.
 */
export interface SaveFailure {
  message: string
  reload: boolean
}

export function classifySaveError(
  error: unknown,
  card: SettingsCard,
): SaveFailure {
  const slug = error instanceof ApiError ? error.type : null
  switch (slug) {
    case 'invalid-request':
      return {
        message:
          card === 'thresholds'
            ? THRESHOLD_MESSAGES.invalid
            : ATTEMPT_LIMIT_MESSAGES.invalid,
        reload: false,
      }
    case 'upstream-unavailable':
      return {
        message: NICKNAME_AI_SETTINGS_MESSAGES.storeUnavailable,
        reload: false,
      }
    default:
      return {
        message: NICKNAME_AI_SETTINGS_MESSAGES.saveUnknown,
        reload: true,
      }
  }
}
