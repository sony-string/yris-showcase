import type { CurationReleaseEvent, CurationSection } from '@/schemas/curation'

/**
 * 보류 조립 규칙 — 게시 구성은 순서 있는 섹션 식별자 배열 하나이며 반영 요청과 같은 형태다.
 *
 * 이 배열은 화면에만 산다. 새로고침·이탈로 사라지고, 서버에 저장되지 않으며, 「게시 구성
 * 반영」이 눌린 순간에만 서버로 나간다. 조작(드래그·키보드)은 전부 이 파일의 순수 함수를
 * 지나므로 규칙 검증은 화면 없이도 성립한다.
 */

export interface PendingChangeSummary {
  /** 포함 전환 + 보관 전환 + 순서가 달라진 섹션 수 */
  total: number
  included: number
  archived: number
  reordered: number
}

export type RowChange = 'included' | 'archived' | 'reordered' | null

/** 현재 게시 구성 — 서버가 매긴 순서 그대로다. */
export function publishedSectionIds(sections: CurationSection[]) {
  return sections
    .filter((section) => section.publishedOrder !== null)
    .map((section) => section.sectionId)
}

/** 그 사이 사라진 섹션은 보류에서 조용히 빠진다 — 반영이 400으로 튕기는 자리를 미리 지운다. */
export function reconcileComposition(
  composition: number[],
  sections: CurationSection[],
) {
  const alive = new Set(sections.map((section) => section.sectionId))
  return composition.filter((sectionId) => alive.has(sectionId))
}

export function summarizePendingChanges(
  current: number[],
  composition: number[],
): PendingChangeSummary {
  const included = composition.filter(
    (sectionId) => !current.includes(sectionId),
  ).length
  const archived = current.filter(
    (sectionId) => !composition.includes(sectionId),
  ).length
  const reordered = composition.filter((sectionId, index) => {
    const before = current.indexOf(sectionId)
    return before >= 0 && before !== index
  }).length

  return {
    total: included + archived + reordered,
    included,
    archived,
    reordered,
  }
}

/** 바뀐 축만 문장에 남긴다 — 0인 축까지 늘어놓으면 무엇이 바뀌었는지가 묻힌다. */
export function describePendingChanges(summary: PendingChangeSummary) {
  const parts: string[] = []
  if (summary.included > 0) parts.push(`포함 전환 ${summary.included}`)
  if (summary.archived > 0) parts.push(`보관 전환 ${summary.archived}`)
  if (summary.reordered > 0) parts.push(`순서 변경 ${summary.reordered}`)
  return `보류 변경 ${summary.total}건 — ${parts.join(' · ')}`
}

export function rowChangeOf(
  sectionId: number,
  current: number[],
  composition: number[],
): RowChange {
  const before = current.indexOf(sectionId)
  const after = composition.indexOf(sectionId)
  if (before < 0 && after >= 0) return 'included'
  if (before >= 0 && after < 0) return 'archived'
  if (before >= 0 && after >= 0 && before !== after) return 'reordered'
  return null
}

export const ROW_CHANGE_LABELS: Record<Exclude<RowChange, null>, string> = {
  included: '포함 전환',
  archived: '보관 전환',
  reordered: '순서 변경',
}

/** 게시 구역의 특정 자리에 놓기 — 이미 게시 중이던 행이면 자리만 옮긴다. */
export function moveIntoPublished(
  composition: number[],
  sectionId: number,
  index: number,
) {
  const without = composition.filter((id) => id !== sectionId)
  const position = Math.max(0, Math.min(index, without.length))
  return [...without.slice(0, position), sectionId, ...without.slice(position)]
}

/** 보관 구역에 놓기 — 게시 구성에서 빠지는 것이 곧 보관이다. */
export function moveIntoArchive(composition: number[], sectionId: number) {
  return composition.filter((id) => id !== sectionId)
}

/**
 * 키보드로 한 칸 옮기기 — 드래그와 같은 규칙을 손 대신 화살표로 밟는다.
 *
 * 게시 구역 맨 아래에서 한 칸 더 내리면 보관으로, 보관 행을 올리면 게시 구성 맨 끝으로
 * 간다. 두 구역이 위아래로 이어진 한 줄처럼 움직여야 드래그로 되는 일이 키보드로도 된다.
 */
export function stepRow(
  composition: number[],
  sectionId: number,
  direction: 'up' | 'down',
) {
  const index = composition.indexOf(sectionId)

  if (index < 0) {
    return direction === 'up' ? [...composition, sectionId] : [...composition]
  }
  if (direction === 'up') {
    return index === 0
      ? [...composition]
      : moveIntoPublished(composition, sectionId, index - 1)
  }
  return index === composition.length - 1
    ? moveIntoArchive(composition, sectionId)
    : moveIntoPublished(composition, sectionId, index + 1)
}

export interface LoadedComposition {
  sectionIds: number[]
  /** 그 사이 삭제된 섹션의 그때 이름 — 무엇이 빠졌는지 안내하는 재료다. */
  missingTitles: string[]
}

/**
 * 이력의 구성을 보류로 되살린다. 스냅샷은 적용 시점 순서로 굳어 있으므로 순서를 다시
 * 계산하지 않는다 — 살아 있는 섹션만 그 순서대로 남기고, 사라진 섹션은 이름만 건져 온다.
 */
export function loadComposition(
  event: CurationReleaseEvent,
  sections: CurationSection[],
): LoadedComposition {
  const alive = new Set(sections.map((section) => section.sectionId))
  return {
    sectionIds: event.composition
      .filter((entry) => alive.has(entry.sectionId))
      .map((entry) => entry.sectionId),
    missingTitles: event.composition
      .filter((entry) => !alive.has(entry.sectionId))
      .map((entry) => entry.titleKo),
  }
}
