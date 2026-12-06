import { describe, expect, it } from 'vitest'
import type { CurationItem, CurationSection } from '@/schemas/curation'
import { applyConsumptionRules, previewSourceSections } from './preview-model'

function item(animeId: number, isOpened: boolean): CurationItem {
  return {
    animeId,
    displayTitle: `작품 ${animeId}`,
    coverUrl: null,
    genreCode: null,
    totalEpisodes: null,
    isOpened,
    displayOrder: 1,
    recommendationReason: { ko: null, en: null },
  }
}

function section(
  sectionId: number,
  publishedOrder: number | null,
  items: CurationItem[],
): CurationSection {
  return {
    sectionId,
    slug: `section-${sectionId}`,
    title: { ko: `섹션 ${sectionId}`, en: null },
    subtitle: { ko: null, en: null },
    publishedOrder,
    updatedAt: '2026-08-12T19:58:00+09:00',
    items,
  }
}

const SECTIONS = [
  section(41, 1, [item(23, true), item(55, false)]),
  section(7, 2, [item(99, true)]),
  section(12, null, [item(66, false)]),
]

describe('previewSourceSections', () => {
  it('선택 섹션 모드는 고른 섹션 하나만 그린다', () => {
    const result = previewSourceSections('selected', {
      sections: SECTIONS,
      composition: [41, 7],
      selectedSectionId: 7,
    })

    expect(result.map((section) => section.sectionId)).toStrictEqual([7])
  })

  it('선택 섹션 모드는 저장 전 편집분이 있으면 그쪽을 그린다', () => {
    const draft = { ...section(7, 2, []), slug: 'edited-in-place' }

    const result = previewSourceSections('selected', {
      sections: SECTIONS,
      composition: [41, 7],
      selectedSectionId: 7,
      editorDraft: draft,
    })

    expect(result).toStrictEqual([draft])
  })

  it('편집기가 다른 섹션을 들고 있으면 저장된 값을 그린다', () => {
    const result = previewSourceSections('selected', {
      sections: SECTIONS,
      composition: [41, 7],
      selectedSectionId: 7,
      editorDraft: { ...section(41, 1, []), slug: 'stale-draft' },
    })

    expect(result.map((section) => section.sectionId)).toStrictEqual([7])
  })

  it('조립 중 구성 모드는 보류 순서를 따른다', () => {
    const result = previewSourceSections('pending', {
      sections: SECTIONS,
      composition: [12, 41],
      selectedSectionId: null,
    })

    expect(result.map((section) => section.sectionId)).toStrictEqual([12, 41])
  })

  it('현재 게시 구성 모드는 게시 중 섹션만 서버 순서로 그린다', () => {
    const result = previewSourceSections('published', {
      sections: SECTIONS,
      composition: [12],
      selectedSectionId: null,
    })

    expect(result.map((section) => section.sectionId)).toStrictEqual([41, 7])
  })

  it('아직 고른 섹션이 없으면 그릴 것이 없다', () => {
    const result = previewSourceSections('selected', {
      sections: SECTIONS,
      composition: [],
      selectedSectionId: null,
    })

    expect(result).toStrictEqual([])
  })
})

describe('applyConsumptionRules', () => {
  it('닫힌 작품 카드를 뺀다', () => {
    const [first] = applyConsumptionRules([SECTIONS[0]])

    expect(first.items.map((item) => item.animeId)).toStrictEqual([23])
  })

  it('카드가 모두 빠진 섹션은 통째로 숨긴다', () => {
    expect(applyConsumptionRules([SECTIONS[2]])).toStrictEqual([])
  })
})
