import type { TFunction } from 'i18next'
import { formatResetTime } from '@/components/chat/chat-time'
import { isApiError } from '@/lib/api-client'
import type { Language } from '@/lib/i18n'
import { ERROR_TYPES } from '@/schemas/problem-detail'

/**
 * 프로필 저장 실패 사유 — §9 문구 키와, 그 문구에 끼울 값의 원천.
 *
 * 시각을 문자열로 그려 두지 않고 원천 값으로 든다. 퍼널은 사유를 스토어에 넣어 두고 그리므로,
 * 여기서 그려 두면 그 사이 표시 언어가 바뀌어도 옛 언어 그대로 남는다.
 */
export interface ProfileSaveError {
  key: string
  /** 다시 바꿀 수 있는 시각(epoch ms) — 쿨다운 429가 읽을 수 있는 `nextChangeAt`을 실었을 때만. */
  nextChangeAtMs?: number
  /** 다시 시도할 수 있는 시각(epoch ms) — 시도 한도 429가 읽을 수 있는 `nextAttemptAt`을 실었을 때만. */
  nextAttemptAtMs?: number
}

/**
 * 프로필 저장 실패 → §9 문구 키 (SPEC-FDH-128-fe §3.4 · SPEC-FDH-327-web §3.2).
 *
 * 퍼널 2/2와 `/profile`이 **같은 저장 계약**을 쓰므로 사유 분기도 한 곳이다 — 두 벌이면
 * "가입에선 금칙어 안내가 뜨는데 수정에선 일시 오류로 보인다"가 된다.
 *
 * `funnel.nickname.`으로 시작하는 키만 입력칸 밴드로 내려간다. 나머지는 재시도로 끝나는
 * 일시 오류라 표면 단위 안내다.
 */
export function profileSaveError(error: unknown): ProfileSaveError {
  if (!isApiError(error)) return { key: 'common.error.temporary' }
  if (error.type === ERROR_TYPES.nicknameRejected) {
    return { key: 'funnel.nickname.blocked' }
  }
  if (error.type === ERROR_TYPES.nicknameAttemptsExceeded) {
    // 거절이 쌓여 잠시 막혔다. 사용자가 고칠 것은 닉네임이라 안내도 입력칸에 둔다(3D).
    const nextAttemptAtMs = parseInstant(error.problem.nextAttemptAt)
    return nextAttemptAtMs === undefined
      ? { key: 'funnel.nickname.attemptsExceeded' }
      : { key: 'funnel.nickname.attemptsExceededUntil', nextAttemptAtMs }
  }
  if (error.type === ERROR_TYPES.nicknameChangeCooldown) {
    // 가입 퍼널에선 사실상 나지 않는다 — 발급 이름에서 처음 바꾸는 것은 제한을 남기지 않는다.
    // 같은 분기를 쓰므로 두 화면 모두 처리된다.
    const nextChangeAtMs = parseInstant(error.problem.nextChangeAt)
    return nextChangeAtMs === undefined
      ? { key: 'funnel.nickname.cooldown' }
      : { key: 'funnel.nickname.cooldownUntil', nextChangeAtMs }
  }
  if (error.type === ERROR_TYPES.nicknameCheckUnavailable) {
    // 503이지만 표면 일시 오류로 보내지 않는다 — 막힌 것은 닉네임 검사라, 사용자가 볼 곳이 입력칸이다.
    return { key: 'funnel.nickname.checkUnavailable' }
  }
  if (error.type === ERROR_TYPES.invalidRequest) {
    // 화면 검증이 먼저 막아 정상 경로엔 없다 — 계약이 갈렸을 때만 도달한다(§3.4).
    return { key: 'funnel.nickname.invalidChars' }
  }
  return { key: 'common.error.temporary' }
}

/** 시각이 없거나 읽을 수 없으면 `undefined` — 사유는 그대로 두고 시각 없는 문구로 간다. */
function parseInstant(value: string | undefined): number | undefined {
  const epochMs = Date.parse(value ?? '')
  return Number.isNaN(epochMs) ? undefined : epochMs
}

/** 입력칸 밴드로 내려갈 사유인가 — 표면 밴드와 갈리는 지점이 이 접두사 하나다. */
export function isNicknameFieldErrorKey(errorKey: string | undefined): boolean {
  return errorKey?.startsWith('funnel.nickname.') === true
}

/**
 * 사유 → 표시 문구. 시각은 그리는 순간의 표시 언어로, 시간대는 기기 것으로 쓴다.
 *
 * 분 단위로 **올려** 적는다 — 문구가 「이 시각 이후에」라서, 12:00:27을 12:00으로 내려 적으면
 * 그 시각에 다시 눌러도 막힌다. 시각은 브라우저 기본 꼴이다(`hourCycle`을 주지 않는다).
 *
 * - 12시간 제한(3A): 월·일과 시각. 12시간 안쪽이라 연도는 적지 않는다.
 * - 시도 한도(3D): 오늘이면 시각만, 내일이면 「내일」, 그 밖은 월·일을 시각에 붙인다. 「오늘」은
 *   그리는 순간의 기기 날짜라, 안내를 띄운 채 자정을 넘기면 다시 그릴 때 날짜 말이 바뀐다.
 */
export function profileSaveErrorText(
  error: ProfileSaveError,
  t: TFunction,
  language: Language,
): string {
  if (error.nextAttemptAtMs !== undefined) {
    const reset = formatResetTime(
      new Date(ceilToMinute(error.nextAttemptAtMs)).toISOString(),
      Date.now(),
      language,
    )
    if (reset === null) return t('funnel.nickname.attemptsExceeded')
    return reset.day === null
      ? t('funnel.nickname.attemptsExceededUntil', { time: reset.time })
      : t('funnel.nickname.attemptsExceededUntilDay', {
          time: reset.time,
          day: reset.day,
        })
  }
  if (error.nextChangeAtMs !== undefined) {
    const time = new Intl.DateTimeFormat(language, {
      month: 'long',
      day: 'numeric',
      hour: 'numeric',
      minute: '2-digit',
    }).format(ceilToMinute(error.nextChangeAtMs))
    return t(error.key, { time })
  }
  return t(error.key)
}

function ceilToMinute(epochMs: number): number {
  return Math.ceil(epochMs / 60_000) * 60_000
}
