import { i18n } from '@/lib/i18n'
import { isKnownFieldKind } from '@/components/inquiry/form-schema'
import type { InquiryFormField } from '@/schemas/inquiry'

/**
 * 폼 문구 조회 — 라벨·입력 안내·선택지.
 *
 * 카테고리별 문구와 공통 문구를 **키 두 단계**로 나눈다. 같은 `content` 칸이라도 작품 추가
 * 요청에서는 「덧붙일 내용」이고 버그 리포트에서는 「내용」이라, 카테고리 키를 먼저 찾고 없으면
 * 공통 키로 내려간다. 이렇게 두면 문구가 다른 카테고리만 키를 하나 더 두면 되고, 나머지는
 * 공통 키 하나를 공유한다.
 *
 * 라벨과 입력 안내의 결손 취급이 다르다: **라벨이 없으면 폼을 그리지 않고**(이름 없는 칸은
 * 무엇을 채울지 알 수 없다), 입력 안내는 없으면 비워 둔다(있으면 돕고 없어도 성립한다).
 */

function firstExistingKey(keys: string[]): string | null {
  return keys.find((key) => i18n.exists(key)) ?? null
}

export function fieldLabelKey(slug: string, name: string): string | null {
  return firstExistingKey([
    `support.field.${slug}.${name}`,
    `support.field.${name}`,
  ])
}

export function fieldPlaceholderKey(slug: string, name: string): string | null {
  return firstExistingKey([
    `support.placeholder.${slug}.${name}`,
    `support.placeholder.${name}`,
  ])
}

/**
 * 선택지 문구. `blockType`만 가이드 화면의 블록 이름을 그대로 쓴다 — 같은 목차를 신고 화면에서
 * 다른 이름으로 부르면 사용자가 방금 읽던 그 자리를 짚지 못한다.
 */
export function optionLabelKey(fieldName: string, value: string): string {
  return fieldName === 'blockType'
    ? `guide.block.${value}`
    : `support.option.${fieldName}.${value}`
}

/**
 * 그릴 수 있는 선택지만 남긴다.
 *
 * 번들에 이름이 없는 값은 사용자에게 슬러그 원문을 보여 주는 수밖에 없어 빼는 쪽이 낫다는
 * 판단이고, 기존 화면들(장르 칩·블록 목차)과 같은 처리다. 다만 **선택지가 통째로 빠지는 것은
 * 서버와 화면의 어휘가 어긋났다는 신호**이므로, 빠진 값이 보이면 원인을 어휘 쪽에서 찾아야 한다.
 */
export function renderableOptions(
  fieldName: string,
  options: string[] | null,
): string[] {
  return (options ?? []).filter((value) =>
    i18n.exists(optionLabelKey(fieldName, value)),
  )
}

/** 이름 있는 칸 — 라벨이 있어야 그릴 수 있는 종류다. 나머지는 자기 라벨을 쓰지 않는다. */
const LABELLED_KINDS = ['text', 'textarea', 'email', 'select']

/**
 * 폼을 그릴 수 있는가.
 *
 * 모르는 입력 종류와 이름 없는 칸, 둘 다 "이 버전의 화면으로는 채울 수 없는 폼"이다. 한 칸만
 * 빼고 그리지 않는 이유는 그 칸이 필수일 수 있어서다 — 채울 수 없는 폼을 제출까지 시키면
 * 사용자는 서버의 400을 보게 된다.
 */
export function canAssembleForm(
  slug: string,
  fields: InquiryFormField[],
): boolean {
  return fields.every((field) => {
    if (!isKnownFieldKind(field.kind)) return false
    if (!LABELLED_KINDS.includes(field.kind)) return true
    return fieldLabelKey(slug, field.name) !== null
  })
}

/** 제출 버튼 문구는 카테고리별 키가 있으면 그것, 없으면 공통 문구다. */
export function submitLabelKey(slug: string): string {
  const key = `support.submit.${slug}`
  return i18n.exists(key) ? key : 'support.submit.default'
}
