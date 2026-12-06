import type { CorrectionMode } from '@/api/review'
import type { CardTarget } from '@/schemas/review'
import { REVIEW_MESSAGES } from './messages'

/**
 * 값 교정 세 방식의 화면 표기 — 무엇이 바뀌고 어디까지 번지는지를 검수자 어휘로 적는다.
 *
 * 세 방식은 같은 명령 유형이고 서버가 교정값 모양으로 가른다. 방식마다 반영 범위가 달라서
 * 고르기 전에 범위를 읽을 수 있어야 한다.
 */
export const CORRECTION_MODES: {
  value: CorrectionMode
  label: string
  description: string
}[] = [
  {
    value: 'view',
    label: '이 뷰만 고치기',
    description:
      '지금 보는 뷰 한 장만 바뀝니다. 다음 잡에서 이 뷰가 다시 만들어지면 사라지고, 다른 회차·한국어·챗봇에는 반영되지 않습니다. 한국어 표현만 틀렸을 때 씁니다. 「사실만 반영」도 이 명령은 처리하지 않습니다.',
  },
  {
    value: 'source',
    label: '원천 사실 고치기',
    description:
      '이 카드의 원천(영어 사실)을 고칩니다. 다음 증분 잡(반영 실행·새 회차 발주)에서 이 사실이 실린 모든 회차·영어·한국어 뷰가 다시 만들어지고 챗봇 데이터도 바뀝니다. 사실 목록의 「사실만 반영」으로 뷰는 그대로 두고 챗봇에 먼저 반영할 수 있습니다. 영어 내용 자체가 틀렸을 때 씁니다.',
  },
  {
    value: 'remove',
    label: '카드 삭제',
    description:
      '이 카드의 원천 사실(대상 전체)을 지웁니다. 다음 증분 잡에서 모든 회차·두 언어 뷰에서 빠지고, 「사실만 반영」으로 챗봇에서 먼저 뺄 수 있습니다. 한 회차 사실이나 항목 하나만 지우려면 사실 목록을 쓰세요. 카드 자체가 없어야 할 때(능력이 아닌 것, 중복 카드) 씁니다.',
  },
]

/** 방식 판정 재료 — 이 뷰 카드와 고른 회차 사실에 고칠 필드가 있는가. */
export interface CorrectionModeInputs {
  card: CardTarget
  hasViewFields: boolean
  hasSourceFields: boolean
}

/**
 * 방식을 고를 수 없는 이유 — 고를 수 있으면 `null`이다.
 *
 * 언어는 보지 않는다 — 한국어 화면에서 지적하고 영어 원문을 고쳐 넣는다. 판정의 정본은
 * 서버가 카드마다 내린 가능 여부이고, 화면은 닫힌 이유만 가른다.
 */
export function correctionModeBlocker(
  mode: CorrectionMode,
  inputs: CorrectionModeInputs,
): string | null {
  if (mode === 'view') {
    return inputs.hasViewFields
      ? null
      : REVIEW_MESSAGES.correctionNoPresentFields
  }
  if (mode === 'remove') {
    if (inputs.card.removable) return null
    // 근원 축이 없는 카드(화면이 보강한 행 포함)는 지울 사실 자체를 모른다 — 재개전 카드 문면과 가른다.
    return inputs.card.foldKey === null
      ? REVIEW_MESSAGES.correctionRemoveNoSourceFact
      : REVIEW_MESSAGES.correctionNotRemovable
  }
  if (inputs.card.foldKey === null)
    return REVIEW_MESSAGES.correctionNoSourceFact
  if (inputs.card.sources === null) {
    return REVIEW_MESSAGES.correctionSourcesPending
  }
  if (!inputs.card.sourceEditable || !inputs.hasSourceFields) {
    return REVIEW_MESSAGES.correctionNoPresentFields
  }
  return null
}
