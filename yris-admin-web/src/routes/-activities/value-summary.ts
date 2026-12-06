/**
 * 전후 값 요약 (SPEC-FDH-144-commands §3 전후 값 요약).
 *
 * 유형별 규칙을 두지 않고 **키 우선순위 하나**로 값을 고른다 — 유형이 늘어도 규칙이 늘지 않는다.
 * 요약이 값을 못 고르면 값들을 ` · `로 잇고 100자에서 자른다. 정확한 원형은 펼침에 있다.
 */

/** 처음 있는 키의 값을 쓴다 — 표기 교정·매핑 교정·링크·보강 후보·링크 상태 순으로 각 유형의 핵심 칸이다. */
const SUMMARY_KEYS = [
  'display_ko',
  'ordinal',
  'episode_ordinal',
  'url',
  'state',
  'status',
] as const

/** 폴백 요약이 넘지 않는 길이 — 한 줄에 들어가야 하는 값이다. */
const SUMMARY_LIMIT = 100

/** 값이 없음을 그리는 자리 — 한쪽만 빈 「전 → 후」에서 쓴다. */
const ABSENT = '—'

function stringify(value: unknown): string {
  if (typeof value === 'string') return value
  if (typeof value === 'number' || typeof value === 'boolean') {
    return String(value)
  }
  return JSON.stringify(value)
}

function isPresent(value: unknown) {
  return value !== undefined && value !== null
}

/**
 * 객체 하나를 한 값으로 접는다. `null`이면 값 없음이다.
 *
 * 키가 있어도 값이 `null`이면 «있는 키»로 치지 않는다 — 아직 아무 통산도 안 붙은 매핑의
 * `{episode_ordinal: null, is_resolved: false}` 같은 값이 `null`로 요약되면 안 된다.
 */
export function summarizeValue(
  value: Record<string, unknown> | null,
): string | null {
  if (value === null) return null
  for (const key of SUMMARY_KEYS) {
    if (isPresent(value[key])) return stringify(value[key])
  }
  const joined = Object.values(value)
    .filter(isPresent)
    .map(stringify)
    .join(' · ')
  if (joined === '') return null
  return joined.length > SUMMARY_LIMIT
    ? `${joined.slice(0, SUMMARY_LIMIT)}…`
    : joined
}

/** 「전 → 후」 한 줄. 둘 다 비면 `null`이라 그 줄을 생략한다(재생성·내림처럼 고칠 값이 없는 유형). */
export function describeValueChange(
  prior: Record<string, unknown> | null,
  correction: Record<string, unknown> | null,
): string | null {
  const before = summarizeValue(prior)
  const after = summarizeValue(correction)
  if (before === null && after === null) return null
  return `${before ?? ABSENT} → ${after ?? ABSENT}`
}
