import { Link } from '@tanstack/react-router'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import type { StepNumber } from './display'
import { BUTTON } from './ui'

/**
 * 단계 바닥 줄(카드 밖 · 시안 ActionRow)의 이동 버튼 — 이동만 한다. 저장은 하지 않는다.
 * 주 버튼(「②단계로」)은 진한 모양, 나머지(「이전」)는 테두리 모양이다.
 */
export function StepLink({
  title,
  step,
  label,
  isPrimary = false,
}: {
  title: CowatchTitle
  step: StepNumber
  label: string
  isPrimary?: boolean
}) {
  return (
    <Link
      to="/cowatch/titles/$cowatchTitleId"
      params={{ cowatchTitleId: String(title.cowatchTitleId) }}
      search={{ step }}
      className={isPrimary ? BUTTON.dark : BUTTON.outline}
    >
      {label}
    </Link>
  )
}
