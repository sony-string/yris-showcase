/**
 * 생년월일 표기 변환 — 화면은 `YYYY.MM.DD`, 계약은 ISO `YYYY-MM-DD`다(PRD FR-17).
 *
 * 숫자만 남기고 판단하므로 `2001-04-16`·`2001/04/16`·`20010416`이 전부 같은 값이다.
 */

const DIGITS_MAX = 8

/** 숫자만 남겨 `YYYY.MM.DD`로 점을 끼운다 — 8자리를 넘는 입력은 버린다. */
export function formatBirthDateText(raw: string): string {
  const digits = raw.replace(/\D/g, '').slice(0, DIGITS_MAX)
  return [digits.slice(0, 4), digits.slice(4, 6), digits.slice(6, 8)]
    .filter((part) => part.length > 0)
    .join('.')
}

/** ISO → 화면 표기. 빈 값은 빈 문자열이다. */
export function toBirthDateText(iso: string): string {
  return formatBirthDateText(iso)
}

/** 점 표기 8자리를 ISO로. 달력에 없는 날짜(2월 30일)는 `undefined`다. */
export function toIsoBirthDate(text: string): string | undefined {
  const digits = text.replace(/\D/g, '')
  if (digits.length !== DIGITS_MAX) return undefined
  const year = Number(digits.slice(0, 4))
  const month = Number(digits.slice(4, 6))
  const day = Number(digits.slice(6, 8))
  const probe = new Date(Date.UTC(year, month - 1, day))
  const isRealDate =
    probe.getUTCFullYear() === year &&
    probe.getUTCMonth() === month - 1 &&
    probe.getUTCDate() === day
  if (!isRealDate) return undefined
  return `${digits.slice(0, 4)}-${digits.slice(4, 6)}-${digits.slice(6, 8)}`
}
