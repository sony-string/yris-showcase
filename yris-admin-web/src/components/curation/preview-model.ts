import type { CurationSection } from '@/schemas/curation'

/**
 * 미리보기가 재현하는 소비 규칙.
 *
 * "실제 메인에서 어떻게 보이나"가 목적이라 숨김도 사실로 그린다 — 닫힌 작품은 카드가 빠지고,
 * 그래서 비게 된 섹션은 통째로 사라진다. 왜 빠졌는지는 편집기 행의 미노출 배지가 설명한다.
 * 언어는 한국어 고정이다(어드민 화면 언어 — 미리보기에 언어 전환을 두지 않는다).
 */

export type PreviewMode = 'selected' | 'pending' | 'published'

export const PREVIEW_MODES: { mode: PreviewMode; label: string }[] = [
  { mode: 'selected', label: '선택 섹션' },
  { mode: 'pending', label: '조립 중 구성' },
  { mode: 'published', label: '현재 게시 구성' },
]

export function previewModeTitle(mode: PreviewMode) {
  const found = PREVIEW_MODES.find((entry) => entry.mode === mode)
  return `${found?.label ?? ''} 미리보기`
}

interface PreviewSourceInput {
  sections: CurationSection[]
  /** 조립 중 구성 — 보류까지 반영한 순서 있는 식별자 배열 */
  composition: number[]
  selectedSectionId: number | null
  /** 편집기가 들고 있는 저장 전 상태 — 선택 섹션·조립 중 구성이 겹쳐 그린다. 없으면 서버 값이다. */
  editorDraft?: CurationSection | null
}

/**
 * 모드별로 어떤 섹션이 어떤 순서로 들어가는지만 고른다 — 거르기는 소비 규칙이 맡는다.
 *
 * 저장 전 편집분은 「선택 섹션」과 「조립 중 구성」이 읽는다 — 둘 다 «지금 만들고 있는 것»을
 * 보는 자리라, 편집 중 섹션이 구성 안에서는 옛 모습으로 그려지면 두 모드가 같은 섹션을 다른
 * 물건으로 보여 준다. 「현재 게시 구성」만 저장·반영을 거친 것으로 그린다 — 실제 메인의
 * 사실이라 저장 전 상태를 겹치면 거짓이 된다.
 */
export function previewSourceSections(
  mode: PreviewMode,
  { sections, composition, selectedSectionId, editorDraft }: PreviewSourceInput,
): CurationSection[] {
  const draft =
    editorDraft && editorDraft.sectionId === selectedSectionId
      ? editorDraft
      : null
  if (mode === 'selected') {
    if (draft) {
      return [draft]
    }
    const selected = sections.find(
      (section) => section.sectionId === selectedSectionId,
    )
    return selected ? [selected] : []
  }
  if (mode === 'pending') {
    return composition.flatMap((sectionId) => {
      if (draft && draft.sectionId === sectionId) {
        return [draft]
      }
      const found = sections.find((section) => section.sectionId === sectionId)
      return found ? [found] : []
    })
  }
  return sections.filter((section) => section.publishedOrder !== null)
}

/** 닫힌 작품 카드 제외 · 빈 섹션 숨김 — 메인이 하는 그대로다. */
export function applyConsumptionRules(sections: CurationSection[]) {
  return sections
    .map((section) => ({
      ...section,
      items: section.items.filter((item) => item.isOpened),
    }))
    .filter((section) => section.items.length > 0)
}
