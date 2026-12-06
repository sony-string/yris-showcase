import { NICKNAME_AI_ATTEMPT_LIMIT_FIELDS } from '@/schemas/nickname-ai-attempt-limit'
import type {
  NicknameAiAttemptLimit,
  NicknameAiAttemptLimitField,
  NicknameAiAttemptLimitUpdate,
} from '@/schemas/nickname-ai-attempt-limit'

/**
 * 거절 시도 한도 입력 칸의 검사와 바뀐 값 계산, 한도 표기 — 화면 밖 순수 함수다(기준값 `form.ts` 짝).
 *
 * 칸은 글자를 든다. 숫자로 들면 틀린 값을 화면에 남길 수 없다 — 틀린 값은 그대로 보이고 칸 아래 오류를
 * 세워야 고칠 수 있다.
 */

/** 칸마다 입력 글자. */
export type AttemptLimitDrafts = Record<NicknameAiAttemptLimitField, string>

/** 칸 하나의 오류 갈래 — 문면은 `messages.ts`가 정한다. */
export type AttemptLimitError = 'not-integer' | 'out-of-range'

export type ParsedAttemptLimit =
  { ok: true; value: number } | { ok: false; error: AttemptLimitError }

/** 칸마다 허용 범위 — admin-api 검사와 같다. 횟수 1~100번, 시간 창 1~1440분(1분~24시간). */
export const ATTEMPT_LIMIT_RANGES: Record<
  NicknameAiAttemptLimitField,
  { min: number; max: number }
> = {
  maxRejections: { min: 1, max: 100 },
  windowMinutes: { min: 1, max: 1440 },
}

/** 시간 창 표기 — 「1분」·「1시간」·「1시간 30분」·「24시간」. */
export function windowText(minutes: number): string {
  if (minutes < 60) return `${minutes}분`
  const hours = Math.floor(minutes / 60)
  const rest = minutes - hours * 60
  return rest === 0 ? `${hours}시간` : `${hours}시간 ${rest}분`
}

/** 한도 표기 — 「1시간 10번」·「30분 5번」. */
export function limitText(windowMinutes: number, maxRejections: number) {
  return `${windowText(windowMinutes)} ${maxRejections}번`
}

/** 서버 값으로 채운 칸 — 아직 손대지 않은 화면의 입력값이다. 정수가 아니게 와도 그대로 보인다. */
export function attemptLimitDraftsFrom(
  limit: NicknameAiAttemptLimit,
): AttemptLimitDrafts {
  return {
    maxRejections: String(limit.maxRejections.value),
    windowMinutes: String(limit.windowMinutes.value),
  }
}

/** 0~9만 — 부호·소수점·지수 표기는 받지 않는다. 앞의 0은 받는다(`060`은 60). */
const INTEGER = /^\d+$/

/**
 * 칸 하나를 검사한다 — 정수 글자인지, 그다음 범위. 숫자 칸은 브라우저가 해석하지 못한 글자를 빈 값으로
 * 넘기므로 빈 값도 「정수 아님」이다.
 */
export function parseAttemptLimitField(
  field: NicknameAiAttemptLimitField,
  draft: string,
): ParsedAttemptLimit {
  const text = draft.trim()
  if (!INTEGER.test(text)) return { ok: false, error: 'not-integer' }
  const value = Number(text)
  const { min, max } = ATTEMPT_LIMIT_RANGES[field]
  if (value < min || value > max) return { ok: false, error: 'out-of-range' }
  return { ok: true, value }
}

/** 바뀐 한도 — 확인 창과 성공 안내가 「전 → 후」 한 줄로 적는다. */
export interface AttemptLimitChange {
  before: NicknameAiAttemptLimitUpdate
  after: NicknameAiAttemptLimitUpdate
}

export interface AttemptLimitFormState {
  /** 오류가 있는 칸만. */
  errors: Partial<Record<NicknameAiAttemptLimitField, AttemptLimitError>>
  /** 모든 칸이 맞고 하나 이상 바뀌었을 때의 「전 → 후」. 아니면 `null`. */
  change: AttemptLimitChange | null
  /** 모든 칸이 맞고 하나 이상 바뀌었을 때의 변경 본문(두 칸 모두). 아니면 `null` — 「저장」이 꺼진다. */
  body: NicknameAiAttemptLimitUpdate | null
}

export function evaluateAttemptLimitForm(
  limit: NicknameAiAttemptLimit,
  drafts: AttemptLimitDrafts,
): AttemptLimitFormState {
  const errors: AttemptLimitFormState['errors'] = {}
  const values: Partial<NicknameAiAttemptLimitUpdate> = {}
  let isChanged = false

  for (const field of NICKNAME_AI_ATTEMPT_LIMIT_FIELDS) {
    const parsed = parseAttemptLimitField(field, drafts[field])
    if (!parsed.ok) {
      errors[field] = parsed.error
      continue
    }
    values[field] = parsed.value
    if (parsed.value !== limit[field].value) isChanged = true
  }

  if (Object.keys(errors).length > 0 || !isChanged) {
    return { errors, change: null, body: null }
  }
  const after = values as NicknameAiAttemptLimitUpdate
  return {
    errors,
    change: {
      before: {
        maxRejections: limit.maxRejections.value,
        windowMinutes: limit.windowMinutes.value,
      },
      after,
    },
    body: after,
  }
}
