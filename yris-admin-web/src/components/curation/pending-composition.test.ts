import { describe, expect, it } from 'vitest'
import type { CurationReleaseEvent, CurationSection } from '@/schemas/curation'
import {
  describePendingChanges,
  loadComposition,
  moveIntoArchive,
  moveIntoPublished,
  publishedSectionIds,
  reconcileComposition,
  rowChangeOf,
  stepRow,
  summarizePendingChanges,
} from './pending-composition'

function section(
  sectionId: number,
  publishedOrder: number | null,
): CurationSection {
  return {
    sectionId,
    slug: `section-${sectionId}`,
    title: { ko: `섹션 ${sectionId}`, en: null },
    subtitle: { ko: null, en: null },
    publishedOrder,
    updatedAt: '2026-08-12T19:58:00+09:00',
    items: [],
  }
}

const SECTIONS = [section(41, 1), section(7, 2), section(12, null)]

describe('publishedSectionIds', () => {
  it('게시 중 섹션만 서버가 준 순서 그대로 모은다', () => {
    expect(publishedSectionIds(SECTIONS)).toStrictEqual([41, 7])
  })
})

describe('summarizePendingChanges', () => {
  it('포함 전환 1·보관 전환 1·순서 변경 1이면 보류 변경은 3건이다', () => {
    const summary = summarizePendingChanges([41, 7], [7, 12])

    expect(summary).toStrictEqual({
      total: 3,
      included: 1,
      archived: 1,
      reordered: 1,
    })
  })

  it('현재 구성과 같으면 보류 변경이 0건이다', () => {
    expect(summarizePendingChanges([41, 7], [41, 7]).total).toBe(0)
  })

  it('자리를 맞바꾼 두 섹션을 각각 센다', () => {
    expect(summarizePendingChanges([41, 7], [7, 41]).reordered).toBe(2)
  })
})

describe('describePendingChanges', () => {
  it('바뀐 축만 문장에 남긴다', () => {
    const summary = summarizePendingChanges([41, 7], [7, 41, 12])

    expect(describePendingChanges(summary)).toBe(
      '보류 변경 3건 — 포함 전환 1 · 순서 변경 2',
    )
  })
})

describe('rowChangeOf', () => {
  it('보류에서만 게시로 들어온 섹션을 포함 전환으로 표시한다', () => {
    expect(rowChangeOf(12, [41, 7], [41, 7, 12])).toBe('included')
  })

  it('보류에서 빠진 섹션을 보관 전환으로 표시한다', () => {
    expect(rowChangeOf(7, [41, 7], [41])).toBe('archived')
  })

  it('자리만 달라진 섹션을 순서 변경으로 표시한다', () => {
    expect(rowChangeOf(41, [41, 7], [7, 41])).toBe('reordered')
  })

  it('그대로인 섹션은 표시가 없다', () => {
    expect(rowChangeOf(41, [41, 7], [41, 7])).toBeNull()
  })
})

describe('moveIntoPublished', () => {
  it('보관 행을 게시 구역의 그 자리에 꽂는다', () => {
    expect(moveIntoPublished([41, 7], 12, 1)).toStrictEqual([41, 12, 7])
  })

  it('이미 게시 중인 행은 자리만 옮긴다', () => {
    expect(moveIntoPublished([41, 7, 12], 12, 0)).toStrictEqual([12, 41, 7])
  })

  it('목록 길이를 넘는 자리는 맨 끝으로 붙인다', () => {
    expect(moveIntoPublished([41, 7], 12, 9)).toStrictEqual([41, 7, 12])
  })
})

describe('moveIntoArchive', () => {
  it('게시 구성에서 빼는 것이 곧 보관이다', () => {
    expect(moveIntoArchive([41, 7, 12], 7)).toStrictEqual([41, 12])
  })
})

describe('stepRow', () => {
  it('게시 행을 위로 한 칸 올린다', () => {
    expect(stepRow([41, 7, 12], 7, 'up')).toStrictEqual([7, 41, 12])
  })

  it('맨 위 행을 더 올려도 그대로다', () => {
    expect(stepRow([41, 7], 41, 'up')).toStrictEqual([41, 7])
  })

  it('맨 아래 행을 더 내리면 보관으로 넘어간다', () => {
    expect(stepRow([41, 7], 7, 'down')).toStrictEqual([41])
  })

  it('보관 행을 올리면 게시 구성 맨 끝에 들어간다', () => {
    expect(stepRow([41, 7], 12, 'up')).toStrictEqual([41, 7, 12])
  })

  it('보관 행을 더 내려도 그대로다', () => {
    expect(stepRow([41, 7], 12, 'down')).toStrictEqual([41, 7])
  })
})

describe('reconcileComposition', () => {
  it('그 사이 사라진 섹션을 보류에서 뺀다', () => {
    expect(reconcileComposition([41, 99, 7], SECTIONS)).toStrictEqual([41, 7])
  })
})

describe('loadComposition', () => {
  function event(
    composition: CurationReleaseEvent['composition'],
  ): CurationReleaseEvent {
    return {
      eventId: 55,
      appliedAt: '2026-08-12T20:15:00+09:00',
      actorName: '김민우',
      composition,
    }
  }

  it('살아 있는 섹션을 그때 순서 그대로 되살린다', () => {
    const loaded = loadComposition(
      event([
        { sectionId: 7, titleKo: '가을 신작 미리보기', displayOrder: 1 },
        { sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 2 },
      ]),
      SECTIONS,
    )

    expect(loaded).toStrictEqual({ sectionIds: [7, 41], missingTitles: [] })
  })

  it('삭제된 섹션은 빼고 그때 이름을 건져 온다', () => {
    const loaded = loadComposition(
      event([
        { sectionId: 41, titleKo: '이번 주 신작 픽', displayOrder: 1 },
        { sectionId: 99, titleKo: '여름 특집', displayOrder: 2 },
      ]),
      SECTIONS,
    )

    expect(loaded).toStrictEqual({
      sectionIds: [41],
      missingTitles: ['여름 특집'],
    })
  })

  it('전부 삭제된 구성은 되살릴 섹션이 하나도 남지 않는다', () => {
    const loaded = loadComposition(
      event([{ sectionId: 99, titleKo: '여름 특집', displayOrder: 1 }]),
      SECTIONS,
    )

    expect(loaded.sectionIds).toStrictEqual([])
    expect(loaded.missingTitles).toStrictEqual(['여름 특집'])
  })
})
