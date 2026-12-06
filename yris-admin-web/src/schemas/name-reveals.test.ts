import { describe, expect, it } from 'vitest'
import {
  revealConflictRowsSchema,
  revealGroupSummarySchema,
  revealResultSchema,
} from './name-reveals'

const ROW = {
  nameKey: 'registry:zoro',
  role: 'registry',
  source: 'registry',
  surfaces: ['Roronoa Zoro'],
  displayKo: '롤로노아 조로',
  revealStart: 3,
  basis: 'registry',
  pinned: false,
  lastHumanActor: null,
  lastHumanAt: null,
  recheck: false,
  recheckSurfaces: [],
  recheckReleasedRevealStart: null,
  maskedCount: 8,
  maskPending: false,
}

describe('revealGroupSummarySchema', () => {
  it('계약이 늘린 종류 글자와 널 칸을 그대로 받는다', () => {
    const parsed = revealGroupSummarySchema.parse({
      groupRef: 'Y2hhcmFjdGVyOnpvcm8',
      groupKey: 'character:zoro',
      kind: 'creature',
      nameKo: null,
      nameEn: null,
      surfaceCount: 0,
      maskedCount: 0,
      firstAppearance: null,
      revealStart: null,
      revealUniform: true,
      laterThanFirst: false,
      pinned: false,
      lastHumanActor: null,
      lastHumanAt: null,
      recheck: true,
      recheckNote: { surfaces: ['Zolo'], releasedRevealStart: null },
      maskPending: false,
    })

    expect(parsed.kind).toBe('creature')
    expect(parsed.recheckNote).toStrictEqual({
      surfaces: ['Zolo'],
      releasedRevealStart: null,
    })
  })
})

describe('revealConflictRowsSchema', () => {
  it('상세 줄 모양이면 받고 모양이 다르면 실패를 돌려준다', () => {
    expect(revealConflictRowsSchema.safeParse([ROW]).success).toBe(true)
    expect(
      revealConflictRowsSchema.safeParse([{ nameKey: 'registry:zoro' }])
        .success,
    ).toBe(false)
    expect(revealConflictRowsSchema.safeParse(undefined).success).toBe(false)
  })
})

describe('revealResultSchema', () => {
  it('바뀌지 않은 줄의 구간 널과 빈 변경 번호를 받는다', () => {
    const parsed = revealResultSchema.parse({
      rows: [
        {
          nameKey: 'registry:zoro',
          before: 3,
          after: 3,
          direction: 'none',
          rangeFrom: null,
          rangeTo: null,
        },
      ],
      views: {
        total: 0,
        approved: 0,
        published: 0,
        hidden: 0,
        other: 0,
        adminEdited: 0,
        mask: 0,
        unmask: 0,
      },
      changeIds: [],
    })

    expect(parsed.rows[0].direction).toBe('none')
    expect(parsed.changeIds).toStrictEqual([])
  })
})
