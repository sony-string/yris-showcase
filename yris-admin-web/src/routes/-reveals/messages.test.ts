import { describe, expect, it } from 'vitest'
import type { RevealResult } from '@/schemas/name-reveals'
import { describePreview, formatRecheck, roleLabel } from './messages'

const VIEWS = {
  total: 12,
  approved: 4,
  published: 6,
  hidden: 0,
  other: 2,
  adminEdited: 0,
  mask: 0,
  unmask: 12,
}

function result(
  rows: Partial<RevealResult['rows'][number]>[],
  views: Partial<RevealResult['views']> = {},
): RevealResult {
  return {
    rows: rows.map((row, index) => ({
      nameKey: `row-${index}`,
      before: 5,
      after: 3,
      direction: 'unmask',
      rangeFrom: 3,
      rangeTo: 4,
      ...row,
    })),
    views: { ...VIEWS, ...views },
    changeIds: [],
  }
}

describe('describePreview', () => {
  it('앞당김만이면 초록 갈래로 구간·뷰 수·승인 유지를 적는다', () => {
    expect(describePreview(result([{}]))).toStrictEqual({
      tone: 'unmask',
      text: '앞당김 · 3~4화 뷰 12개 다시 만듦 · 승인 유지',
    })
  })

  it('늦춤만이면 재승인 필요, 섞이면 일부 재승인이고 구간은 시작 최소~끝 최대다', () => {
    const mask = describePreview(
      result([{ direction: 'mask', rangeFrom: 5, rangeTo: 8 }], {
        mask: 24,
        unmask: 0,
        total: 24,
      }),
    )
    const mixed = describePreview(
      result(
        [
          { direction: 'unmask', rangeFrom: 2, rangeTo: 3 },
          { direction: 'mask', rangeFrom: 5, rangeTo: 6 },
        ],
        { mask: 12, unmask: 12, total: 24 },
      ),
    )

    expect(mask).toStrictEqual({
      tone: 'mask',
      text: '늦춤 · 5~8화 뷰 24개 다시 만듦 · 재승인 필요',
    })
    expect(mixed).toStrictEqual({
      tone: 'mixed',
      text: '앞당김·늦춤 · 2~6화 뷰 24개 다시 만듦 · 일부 재승인',
    })
  })

  it('사람 수정본이 있으면 다시 볼 뷰 수를 붙이고 움직인 줄이 없으면 null이다', () => {
    expect(describePreview(result([{}], { adminEdited: 1 }))?.text).toBe(
      '앞당김 · 3~4화 뷰 12개 다시 만듦 · 승인 유지 · 다시 볼 뷰 1개',
    )
    expect(describePreview(result([{ direction: 'none' }]))).toBe(null)
  })
})

describe('roleLabel', () => {
  it('레지스트리 줄은 종류에 따라 인물·능력·전투 정보이고 나머지는 역할 이름이다', () => {
    expect([
      roleLabel('registry', 'person'),
      roleLabel('registry', 'ability'),
      roleLabel('registry', 'battle'),
      roleLabel('roster', 'person'),
      roleLabel('alias', 'person'),
      roleLabel('subtitle', 'person'),
      roleLabel('manual', 'person'),
      roleLabel('future', 'person'),
    ]).toStrictEqual([
      '인물 정보',
      '능력 정보',
      '전투 정보',
      '인물 목록',
      '별칭',
      '자막',
      '수동',
      'future',
    ])
  })
})

describe('formatRecheck', () => {
  it('새 표기는 조사 없이 「추가로」로 잇고 풀린 값이 회차면 「가」, 끝까지 가림이면 「이」를 붙인다', () => {
    expect(formatRecheck(['Zolo'], 1)).toBe(
      '새 표기 Zolo 추가로 직접 고친 1화가 풀림 — 다시 확인',
    )
    expect(formatRecheck(['Zolo'], null)).toBe(
      '새 표기 Zolo 추가로 직접 고친 끝까지 가림(미정)이 풀림 — 다시 확인',
    )
  })
})
