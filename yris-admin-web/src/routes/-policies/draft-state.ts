import type { PolicyBodiesInput, PolicyVersion } from '@/schemas/policies'

/**
 * 작성 중 편집의 판정 (SPEC-FDH-289-admin-fe §2 작성 중 편집 · §5).
 *
 * - 기준값: 버전 응답의 `bodyKo`·`bodyEn`, null은 빈 문자열.
 * - 저장 안 한 변경(dirty): 기준값과 편집 값이 다른 언어가 하나라도 있음. 되돌리면 깨끗하다.
 * - 시행 가능: 기준값 두 언어가 비어 있지 않음 + dirty 아님 + 쓰는 중 아님.
 *   공백만 있는 본문은 비어 있지 않은 값이다(§8) — 서버도 공백을 그대로 저장한다.
 */

export type PolicyLang = 'ko' | 'en'

export const POLICY_LANGS: readonly PolicyLang[] = ['ko', 'en']

export type PolicyBodies = Record<PolicyLang, string>

export function baselineOf(
  version: Pick<PolicyVersion, 'bodyKo' | 'bodyEn'>,
): PolicyBodies {
  return { ko: version.bodyKo ?? '', en: version.bodyEn ?? '' }
}

export function dirtyLangs(
  baseline: PolicyBodies,
  edits: PolicyBodies,
): PolicyLang[] {
  return POLICY_LANGS.filter((lang) => baseline[lang] !== edits[lang])
}

export function isDirty(baseline: PolicyBodies, edits: PolicyBodies): boolean {
  return dirtyLangs(baseline, edits).length > 0
}

/** 저장된 본문이 빈 언어 — 「지금 시행」을 막는 이유다. */
export function emptyLangs(baseline: PolicyBodies): PolicyLang[] {
  return POLICY_LANGS.filter((lang) => baseline[lang] === '')
}

export function canPublish({
  baseline,
  edits,
  isWriting,
}: {
  baseline: PolicyBodies
  edits: PolicyBodies
  isWriting: boolean
}): boolean {
  return (
    emptyLangs(baseline).length === 0 && !isDirty(baseline, edits) && !isWriting
  )
}

/**
 * 언어 세그먼트 옆 점 — 저장 안 한 변경(주황)이 빈 본문(빨강)보다 앞선다(§3.3).
 */
export function langDot(
  lang: PolicyLang,
  baseline: PolicyBodies,
  edits: PolicyBodies,
): 'unsaved' | 'empty' | null {
  if (baseline[lang] !== edits[lang]) return 'unsaved'
  if (baseline[lang] === '') return 'empty'
  return null
}

/** 저장 요청 본문 — 두 언어를 함께 보낸다. 빈 칸은 `""` 그대로 보내고 서버가 null로 바꾼다. */
export function toBodiesInput(edits: PolicyBodies): PolicyBodiesInput {
  return { bodyKo: edits.ko, bodyEn: edits.en }
}
