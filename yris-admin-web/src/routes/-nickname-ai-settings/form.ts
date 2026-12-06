import { NICKNAME_AI_QUESTIONS } from '@/schemas/nickname-ai-thresholds'
import type {
  NicknameAiQuestion,
  NicknameAiThresholds,
  NicknameAiThresholdsUpdate,
} from '@/schemas/nickname-ai-thresholds'

/**
 * 기준값 입력 칸의 검사와 바뀐 칸 계산 — 화면 밖 순수 함수다.
 *
 * 칸은 글자를 든다. 숫자로 들면 쓰는 중인 값(`0.`)이나 틀린 값을 화면에 남길 수 없다 — 틀린 값은 그대로
 * 보이고 칸 아래 오류를 세워야 고칠 수 있다.
 */

/** 질문마다 입력 칸 글자. */
export type ThresholdDrafts = Record<NicknameAiQuestion, string>

/** 칸 하나의 오류 갈래 — 문면은 `messages.ts`가 정한다. */
export type ThresholdError = 'not-number' | 'out-of-range' | 'too-precise'

export type ParsedThreshold =
  { ok: true; value: number } | { ok: false; error: ThresholdError }

/**
 * 기준값 표기 — 소수 둘째 자리까지 채운다(`0.7` → `0.70`). 둘째 자리보다 잘게 저장된 값(다른 경로로
 * 들어간 값)은 반올림하지 않고 그대로 보인다 — 반올림해 보이면 「바꾸기 전」이 거짓이 된다.
 */
export function thresholdText(value: number): string {
  return Math.round(value * 100) / 100 === value
    ? value.toFixed(2)
    : String(value)
}

/** 서버 값으로 채운 칸 — 아직 손대지 않은 화면의 입력값이다. */
export function draftsFrom(settings: NicknameAiThresholds): ThresholdDrafts {
  return {
    inappropriate: thresholdText(settings.inappropriate.value),
    political: thresholdText(settings.political.value),
    impersonation: thresholdText(settings.impersonation.value),
  }
}

/** 부호 · 정수부 · 소수부만 — 지수 표기(`1e-2`)는 받지 않는다. */
const DECIMAL = /^[+-]?(\d+\.?\d*|\.\d+)$/

/**
 * 칸 하나를 검사한다 — 0 이상 1 이하, 소수 둘째 자리까지. 끝의 0은 자리로 세지 않는다(`0.700`은
 * `0.70`이다). 숫자 칸은 브라우저가 해석하지 못한 글자를 빈 값으로 넘기므로 빈 값도 「숫자 아님」이다.
 */
export function parseThreshold(draft: string): ParsedThreshold {
  const text = draft.trim()
  if (!DECIMAL.test(text)) return { ok: false, error: 'not-number' }
  const value = Number(text)
  if (!Number.isFinite(value)) return { ok: false, error: 'not-number' }
  if (value < 0 || value > 1) return { ok: false, error: 'out-of-range' }
  const fraction = text.split('.')[1] ?? ''
  if (fraction.replace(/0+$/, '').length > 2) {
    return { ok: false, error: 'too-precise' }
  }
  return { ok: true, value }
}

/** 바뀐 질문 하나 — 확인 창과 성공 안내가 「전 → 후」로 적는다. */
export interface ThresholdChange {
  question: NicknameAiQuestion
  before: number
  after: number
}

export interface ThresholdFormState {
  /** 오류가 있는 칸만. */
  errors: Partial<Record<NicknameAiQuestion, ThresholdError>>
  /** 서버 값과 다른 칸만, 질문 순서대로. 오류 칸은 들어가지 않는다. */
  changes: ThresholdChange[]
  /** 모든 칸이 맞고 하나 이상 바뀌었을 때의 변경 본문. 아니면 `null` — 「저장」이 꺼진다. */
  body: NicknameAiThresholdsUpdate | null
}

export function evaluateThresholdForm(
  settings: NicknameAiThresholds,
  drafts: ThresholdDrafts,
): ThresholdFormState {
  const errors: ThresholdFormState['errors'] = {}
  const changes: ThresholdChange[] = []
  const values: Partial<NicknameAiThresholdsUpdate> = {}

  for (const question of NICKNAME_AI_QUESTIONS) {
    const parsed = parseThreshold(drafts[question])
    if (!parsed.ok) {
      errors[question] = parsed.error
      continue
    }
    values[question] = parsed.value
    const before = settings[question].value
    if (parsed.value !== before) {
      changes.push({ question, before, after: parsed.value })
    }
  }

  const isValid = Object.keys(errors).length === 0
  return {
    errors,
    changes,
    body:
      isValid && changes.length > 0
        ? (values as NicknameAiThresholdsUpdate)
        : null,
  }
}
