import { TextInput } from '@astryxdesign/core/TextInput'
import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'

import {
  formatBirthDateText,
  toBirthDateText,
  toIsoBirthDate,
} from '@/lib/birth-date'

/**
 * 생년월일 입력 — 숫자만 받아 `YYYY.MM.DD`로 점을 끼워 보여 준다(PRD FR-17 · SD-20).
 *
 * 달력 피커(`DateInput`)를 쓰지 않는 이유: 생년월일은 오늘에서 수십 년 떨어진 날짜라 월 화살표로
 * 고를 수 없고, 포커스만 해도 달력이 열려 아래 안내를 가린다. 숫자 8자리를 치는 것이 가장 빠르다.
 * 점·대시·슬래시를 섞어 쳐도 숫자만 남기므로 `2001-04-16`·`20010416`이 같은 값이 된다.
 *
 * 부모에게는 **완성된 ISO 날짜만** 올린다(`2001-04-16`). 8자리가 안 됐거나 달력에 없는 날짜
 * (2월 30일)는 빈 문자열이다 — 제출 버튼이 비활성으로 남는 조건이 그 하나라(케이스 2·3)
 * 부모가 형식 검증을 따로 들지 않는다.
 */

interface BirthDateInputProps {
  /** ISO `YYYY-MM-DD` 또는 빈 문자열. */
  value: string
  onChange?: (iso: string) => void
  /** 부모 판정(만 14세 미달)의 오류 표시 — 문구는 부모의 밴드가 낸다. */
  hasError?: boolean
  isDisabled?: boolean
}

export function BirthDateInput({
  value,
  onChange,
  hasError = false,
  isDisabled = false,
}: BirthDateInputProps) {
  const { t } = useTranslation()
  const inputRef = useRef<HTMLInputElement>(null)
  const [text, setText] = useState(() => toBirthDateText(value))

  // 부모가 값을 갖고 있으면 그 표기가 이기고, 아니면 입력 중인 텍스트다.
  const shown = value ? toBirthDateText(value) : text
  const isImpossibleDate = value === '' && text.replace(/\D/g, '').length === 8
  const status = hasError
    ? { type: 'error' as const }
    : isImpossibleDate
      ? {
          type: 'error' as const,
          message: t('profile.field.birthDateInvalid'),
        }
      : undefined

  // `inputMode`는 Astryx 타입이 막아 두었지만 `<input>`에는 그대로 닿는다 — 모바일 숫자 키패드용.
  useEffect(() => {
    inputRef.current?.setAttribute('inputmode', 'numeric')
  }, [])

  function handleChange(next: string) {
    const formatted = formatBirthDateText(next)
    setText(formatted)
    onChange?.(toIsoBirthDate(formatted) ?? '')
  }

  return (
    <TextInput
      ref={inputRef}
      label={t('profile.field.birthDate')}
      placeholder={t('profile.field.birthDatePlaceholder')}
      // 값을 비우는 것이 정상 조작이라 지우기를 둔다 — 잠긴 필드에는 없다.
      hasClear={!isDisabled}
      isDisabled={isDisabled}
      status={status}
      value={shown}
      onChange={handleChange}
    />
  )
}
