import { describe, expect, it } from 'vitest'
import type { LinkSuggestionRow } from '@/schemas/cowatch-titles'
import {
  createDraft,
  draftChips,
  duplicateRows,
  isDirty,
  rowState,
  toLinks,
} from './link-draft'

/** ③ 우리 회차 연결 초안 (SPEC-FDH-230-web §4 케이스 94 · §3.5 ③ 표). */

function row(
  episodeId: number,
  patch: Partial<LinkSuggestionRow> = {},
): LinkSuggestionRow {
  const absoluteNumber = episodeId - 4102
  return {
    episodeId,
    absoluteNumber,
    seasonNumber: 1,
    episodeNumber: absoluteNumber,
    suggestedCowatchEpisodeId: 500 + absoluteNumber,
    currentCowatchEpisodeId: null,
    usedByCowatchTitleId: null,
    ...patch,
  }
}

describe('toLinks', () => {
  // 케이스 94
  it('우리 회차 줄 초안을 같이보기 회차 기준 links로 뒤집고 매칭 안 됨 줄은 뺀다', () => {
    expect(toLinks({ 4105: 501, 4103: 503, 4104: null })).toStrictEqual([
      { cowatchEpisodeId: 501, episodeId: 4105 },
      { cowatchEpisodeId: 503, episodeId: 4103 },
    ])
  })
})

describe('createDraft', () => {
  it('이은 우리 작품이면 저장된 짝, 새로 고른 작품이면 제안이 처음 값이다', () => {
    const rows = [row(4103, { currentCowatchEpisodeId: 510 }), row(4104)]

    expect(createDraft(rows, true)).toStrictEqual({ 4103: 510, 4104: null })
    expect(createDraft(rows, false)).toStrictEqual({ 4103: 501, 4104: 502 })
  })

  it('다른 같이보기 작품이 쓴 줄은 비워 둔다', () => {
    expect(
      createDraft([row(4103, { usedByCowatchTitleId: 7 })], false),
    ).toStrictEqual({ 4103: null })
  })
})

describe('rowState', () => {
  it('비었으면 매칭 안 됨, 제안과 같으면 자동, 다르면 직접, 쓰인 줄은 따로다', () => {
    expect(rowState(row(4103), null)).toBe('unmatched')
    expect(rowState(row(4103), 501)).toBe('auto')
    expect(rowState(row(4103), 520)).toBe('manual')
    expect(rowState(row(4103, { usedByCowatchTitleId: 7 }), null)).toBe('used')
  })
})

describe('duplicateRows', () => {
  it('같은 같이보기 회차를 고른 두 줄을 돌려준다', () => {
    expect([
      ...duplicateRows({ 4103: 501, 4104: 501, 4105: 502 }),
    ]).toStrictEqual([4103, 4104])
  })
})

describe('isDirty', () => {
  it('고쳤다 되돌리면 바뀐 것이 없다', () => {
    const initial = { 4103: 501, 4104: 502 }
    expect(isDirty({ 4103: 520, 4104: 502 }, initial)).toBe(true)
    expect(isDirty({ 4103: 501, 4104: 502 }, initial)).toBe(false)
  })
})

describe('draftChips', () => {
  it('자동·직접·매칭 안 됨을 센다', () => {
    const rows = [row(4103), row(4104), row(4105)]
    expect(
      draftChips(rows, { 4103: 501, 4104: 520, 4105: null }),
    ).toStrictEqual({
      auto: 1,
      manual: 1,
      unmatched: 1,
    })
  })
})
