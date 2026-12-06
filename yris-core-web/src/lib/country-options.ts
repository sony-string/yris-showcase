import { UNKNOWN_COUNTRY_CODE } from '@/lib/signup-rules'
import type { Language } from '@/lib/i18n'

/**
 * 프로필 국가 선택지 (SPEC-FDH-28-auth-fe §3.6 선택 항목의 값 집합).
 *
 * 코드 목록을 소스에 적어 두지 않고 **런타임의 CLDR에서 뽑는다** — 손으로 적은 249행짜리
 * 표는 언젠가 실물과 어긋나고, 그 어긋남은 "특정 국가만 저장이 안 된다"로만 드러난다.
 * 표시명도 `Intl.DisplayNames`가 표시 언어로 만들므로 국가명이 i18n 번들에 들어가지 않는다
 * (§9는 문구 표이지 데이터 테이블이 아니다).
 */

/**
 * 국가가 아닌 집계 코드 — CLDR은 이것들에도 이름을 주지만 `countryCode`의 값이 될 수 없다.
 * (`EU` 유럽 연합 · `EZ` 유로존 · `UN` 국제 연합 · `QO` 오세아니아 외곽 · `XA`·`XB` 의사 로캘 · `ZZ` 알 수 없음)
 */
const NON_COUNTRY_CODES = new Set(['EU', 'EZ', 'UN', 'QO', 'XA', 'XB', 'ZZ'])

const LETTERS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ'.split('')

export interface CountryOption {
  value: string
  label: string
}

// 언어별로 한 번만 만든다 — 676회 순회 + 정렬을 렌더마다 돌릴 이유가 없다.
const cache = new Map<Language, CountryOption[]>()

/** 표시 언어 기준으로 이름을 붙이고 그 언어의 정렬 순서로 늘어놓는다. */
export function countryOptions(language: Language): CountryOption[] {
  const cached = cache.get(language)
  if (cached) return cached

  const displayNames = new Intl.DisplayNames([language], { type: 'region' })
  const options: CountryOption[] = []

  for (const first of LETTERS) {
    for (const second of LETTERS) {
      const value = `${first}${second}`
      if (NON_COUNTRY_CODES.has(value)) continue
      // 이름이 없는 코드는 `of()`가 코드를 그대로 돌려준다 — 그것이 '존재하지 않음'의 신호다.
      const label = displayNames.of(value)
      if (!label || label === value) continue
      options.push({ value, label })
    }
  }

  options.sort((left, right) => left.label.localeCompare(right.label, language))
  cache.set(language, options)
  return options
}

/**
 * 「응답 안 함」(`ZZ`)을 맨 앞에 붙인 목록 (SPEC-FDH-128-fe §3.5 · SD-32).
 *
 * `ZZ`는 CLDR에 이름이 있지만 국가가 아니라 위 목록에서 빠진다. 가입 때 서버가 채우는 값이고
 * (ARCH §6 D-6) 사용자가 그대로 두거나 되돌릴 수 있어야 하므로 선택지로 되살린다. 라벨은
 * 표시 언어 번들(§9 `profile.country.unknown`)이 정하므로 호출부가 넘긴다 — 이 모듈은
 * `Intl`만 쓰고 i18n 번들을 모른다.
 */
export function countryOptionsWithUnknown(
  language: Language,
  unknownLabel: string,
): CountryOption[] {
  return [
    { value: UNKNOWN_COUNTRY_CODE, label: unknownLabel },
    ...countryOptions(language),
  ]
}

/** 저장된 코드의 표시명. 목록에 없는 코드(서버가 준 낯선 값)는 코드 그대로 보여 준다. */
export function countryLabel(code: string, language: Language): string {
  return new Intl.DisplayNames([language], { type: 'region' }).of(code) ?? code
}
