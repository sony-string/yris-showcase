import { describe, expect, it } from 'vitest'
import { cardTargetSchema } from '@/schemas/review'
import { correctionModeBlocker } from './correction-modes'
import { REVIEW_MESSAGES } from './messages'

describe('correctionModeBlocker', () => {
  it('근원 축이 없는 카드의 삭제는 사실을 지목할 수 없다는 이유로 닫힌다', () => {
    const card = cardTargetSchema.parse({
      viewPath: 'timeline.0',
      editableFields: ['title'],
    })

    expect(
      correctionModeBlocker('remove', {
        card,
        hasViewFields: true,
        hasSourceFields: false,
      }),
    ).toStrictEqual(REVIEW_MESSAGES.correctionRemoveNoSourceFact)
  })

  it('근원 축이 있는데 삭제가 막힌 카드는 재개전 카드 이유로 닫힌다', () => {
    const card = cardTargetSchema.parse({
      viewPath: 'battle.0',
      editableFields: ['title'],
      foldKey: '4:battle:k',
      removable: false,
    })

    expect(
      correctionModeBlocker('remove', {
        card,
        hasViewFields: true,
        hasSourceFields: false,
      }),
    ).toStrictEqual(REVIEW_MESSAGES.correctionNotRemovable)
  })
})
