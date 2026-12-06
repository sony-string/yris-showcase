import { describe, expect, it } from 'vitest'
import { describeFactCommandFailure, factCommandResultNotice } from './messages'

describe('describeFactCommandFailure', () => {
  it('슬러그마다 문구와 창이 할 일을 가른다', () => {
    expect(
      describeFactCommandFailure('fact-not-found', 'correct'),
    ).toMatchObject({
      effect: 'close',
      refreshesSubject: true,
    })
    expect(describeFactCommandFailure('fact-ambiguous', 'remove').effect).toBe(
      'stay',
    )
    expect(
      describeFactCommandFailure('field-not-editable', 'correct'),
    ).toMatchObject({
      effect: 'stay',
      refreshesRules: true,
    })
    expect(
      describeFactCommandFailure('field-not-editable', 'remove'),
    ).toMatchObject({
      message:
        '이 대상에 곡 목록에서 수집된 삽입곡 사실이 있어 지울 수 없습니다 — 삽입곡 링크 탭에서 다루세요',
      refreshesSubject: false,
    })
    expect(
      describeFactCommandFailure('item-removal-below-bound', 'remove').effect,
    ).toBe('back')
  })

  it('모르는 슬러그·본문 없는 실패는 동작별 일반 문구다', () => {
    expect(describeFactCommandFailure(null, 'correct').message).toBe(
      '저장하지 못했습니다',
    )
    expect(describeFactCommandFailure('teapot', 'remove').message).toBe(
      '지우지 못했습니다',
    )
  })
})

describe('factCommandResultNotice', () => {
  it('올린 수와 다른 어드민 명령을 대신한 수를 알린다', () => {
    expect(
      factCommandResultNotice({
        commandIds: ['a', 'b'],
        replaced: [{ mine: false }, { mine: true }],
      }),
    ).toBe(
      '명령 2건을 올렸습니다 — 「사실만 반영」 또는 다음 반영 실행에서 처리됩니다 · 다른 어드민 명령 1건을 대신했습니다',
    )
  })

  it('적재 없이 대신만 했으면 되돌렸다고 알린다', () => {
    expect(
      factCommandResultNotice({ commandIds: [], replaced: [{ mine: true }] }),
    ).toBe('되돌렸습니다 — 대기 명령 1건을 거두었습니다')
  })
})
