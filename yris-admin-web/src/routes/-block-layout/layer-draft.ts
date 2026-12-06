import type { BlockRow, BlockType } from '@/schemas/block-layout'

/**
 * 층 하나의 편집 상태와 그 규칙 (SPEC-FDH-145-admin-web §5).
 *
 * **편집본은 서버에 없다**(SD-14). 그래서 「반영하지 않은 변경이 있는가」는 저장된 깃발이 아니라
 * **비교 결과**다 — 고쳤다가 원래대로 되돌리면 다시 「반영됨」이 된다.
 *
 * 여기 있는 것은 전부 순수 함수다. 화면 상태를 들고 있는 것은 훅이고, 규칙은 이 파일이 진다.
 */

/** 한 층의 편집분. 손대지 않은 층에는 이것이 아예 없다 — 「없음」이 곧 「반영됨」이다. */
export interface LayerDraft {
  /** 지금 선택된 블록을 자리 순으로. 자리 번호는 이 배열의 순서 그 자체다. */
  blockTypes: BlockType[]
  /** 편집을 시작한 시점에 나가고 있던 구성. 「되돌리면 반영됨」의 기준이다. */
  baseline: BlockType[]
  /**
   * 그 기준이 **상속받은 값**이었나.
   *
   * 상속 중인 회차에서 예외를 만들면 값이 작품 기본과 똑같아도 반영할 것이 있다 — 그 회차에
   * 구성 «행»을 새로 만드는 조작이기 때문이다. 값 비교만으로는 그 차이가 보이지 않는다.
   */
  inheritedBaseline: boolean
}

/** 지금 나가고 있는 선택을 자리 순으로 뽑는다 — 편집의 시작값이자 비교 기준이다. */
export function publishedSelection(blocks: BlockRow[]): BlockType[] {
  return blocks
    .filter((block) => block.selected)
    .sort((left, right) => (left.displayOrder ?? 0) - (right.displayOrder ?? 0))
    .map((block) => block.blockType)
}

export function createDraft(
  blocks: BlockRow[],
  { inherited = false }: { inherited?: boolean } = {},
): LayerDraft {
  const baseline = publishedSelection(blocks)
  return { blockTypes: baseline, baseline, inheritedBaseline: inherited }
}

function sameOrder(left: BlockType[], right: BlockType[]): boolean {
  return (
    left.length === right.length &&
    left.every((blockType, index) => blockType === right[index])
  )
}

/** 반영할 것이 있는가 — 종류 집합과 순서를 함께 본다(§3.3). */
export function isDirty(draft: LayerDraft | undefined): boolean {
  if (!draft) return false
  return draft.inheritedBaseline || !sameOrder(draft.blockTypes, draft.baseline)
}

/** 체크를 넣으면 맨 뒤에 붙고, 풀면 빠진다. 자리 번호는 배열 순서라 저절로 다시 매겨진다. */
export function toggle(draft: LayerDraft, blockType: BlockType): LayerDraft {
  const selected = draft.blockTypes.includes(blockType)
  return {
    ...draft,
    blockTypes: selected
      ? draft.blockTypes.filter((each) => each !== blockType)
      : [...draft.blockTypes, blockType],
  }
}

/**
 * 자리를 옮긴다. 경계 밖이거나 제자리면 **아무 일도 하지 않는다**(케이스 9 · §8).
 *
 * 같은 배열을 그대로 돌려주므로 호출부가 「바뀌었는가」를 참조 비교로 알 수 있다.
 */
export function move(draft: LayerDraft, from: number, to: number): LayerDraft {
  const last = draft.blockTypes.length - 1
  if (from < 0 || from > last || to < 0 || to > last || from === to) {
    return draft
  }
  const blockTypes = [...draft.blockTypes]
  const [moved] = blockTypes.splice(from, 1)
  blockTypes.splice(to, 0, moved)
  return { ...draft, blockTypes }
}

/** 위·아래 화살표 한 칸. 키보드만 쓰는 어드민이 순서를 바꾸는 경로다(케이스 10). */
export function moveBy(
  draft: LayerDraft,
  blockType: BlockType,
  step: -1 | 1,
): LayerDraft {
  const from = draft.blockTypes.indexOf(blockType)
  return move(draft, from, from + step)
}

/**
 * 반영 본문의 항목 배열.
 *
 * **자리 번호를 여기서 1부터 다시 매긴다**(§5.2). 서버가 1부터 빠짐없이 이어지는 번호만 받으므로,
 * 체크를 넣고 빼거나 순서를 바꾼 뒤 그대로 보내면 400으로 거절된다.
 */
export function toPublishItems(blockTypes: BlockType[]) {
  return blockTypes.map((blockType, index) => ({
    blockType,
    displayOrder: index + 1,
  }))
}

/**
 * 회차 목록 행의 두 표시를 만든다 (§3.3 덧칠 표 · ARCH §6 D-14).
 *
 * 서버는 화면의 편집분을 모른다. 그래서 **방금 예외를 만들어 둔 회차**는 서버 응답만으로는
 * 상속 중으로 보이고, 그 어긋남을 여기서 메운다.
 */
export function overlayEpisodeRow(
  serverOverridden: boolean,
  draft: LayerDraft | undefined,
): { overridden: boolean; unpublished: boolean } {
  if (!draft) return { overridden: serverOverridden, unpublished: false }
  return { overridden: true, unpublished: isDirty(draft) }
}
