import { describe, expect, it } from 'vitest'
import type { BlockRow, BlockType } from '@/schemas/block-layout'
import { BLOCK_TYPES } from '@/schemas/block-layout'
import {
  createDraft,
  isDirty,
  move,
  moveBy,
  overlayEpisodeRow,
  publishedSelection,
  toPublishItems,
  toggle,
} from './layer-draft'

/**
 * 층 편집 규칙 (SPEC-FDH-145-admin-web 케이스 5·6·9·10 · §3.3 · §5.2).
 *
 * 화면을 띄우지 않고 규칙만 본다 — 상태가 「비교 결과」라는 성질과 자리 번호 재부여는 DOM과
 * 무관하고, 그 둘이 틀리면 서버가 400·409로 거절한다.
 */

function blocks(selected: BlockType[]): BlockRow[] {
  return BLOCK_TYPES.map((blockType) => {
    const index = selected.indexOf(blockType)
    return {
      blockType,
      generated: true,
      selected: index >= 0,
      displayOrder: index >= 0 ? index + 1 : null,
    }
  })
}

describe('publishedSelection', () => {
  it('자리 번호 순으로 뽑는다 — 응답 배열 순서가 아니다', () => {
    const rows = blocks(['timeline', 'clue-board'])

    expect(publishedSelection(rows)).toEqual(['timeline', 'clue-board'])
  })
})

describe('isDirty', () => {
  it('손대지 않은 층은 반영할 것이 없다', () => {
    expect(isDirty(undefined)).toBe(false)
  })

  it('고쳤다가 원래대로 되돌리면 다시 「반영됨」이다 — 상태는 깃발이 아니라 비교 결과다', () => {
    const draft = createDraft(blocks(['timeline', 'clue-board']))

    const changed = toggle(draft, 'world-memo')
    const restored = toggle(changed, 'world-memo')

    expect(isDirty(changed)).toBe(true)
    expect(isDirty(restored)).toBe(false)
  })

  it('순서만 바뀌어도 반영할 것이 있다', () => {
    const draft = createDraft(blocks(['timeline', 'clue-board']))

    expect(isDirty(moveBy(draft, 'clue-board', -1))).toBe(true)
  })

  it('상속 중이던 회차는 값이 같아도 반영할 것이 있다 — 구성 행을 새로 만드는 조작이다', () => {
    const draft = createDraft(blocks(['timeline']), { inherited: true })

    expect(isDirty(draft)).toBe(true)
  })
})

describe('toggle', () => {
  it('체크하면 맨 뒤에 붙는다', () => {
    const draft = createDraft(blocks(['timeline']))

    expect(toggle(draft, 'clue-board').blockTypes).toEqual([
      'timeline',
      'clue-board',
    ])
  })

  it('체크를 풀면 빠지고 나머지 순서는 유지된다', () => {
    const draft = createDraft(blocks(['timeline', 'clue-board', 'world-memo']))

    expect(toggle(draft, 'clue-board').blockTypes).toEqual([
      'timeline',
      'world-memo',
    ])
  })
})

describe('move · moveBy', () => {
  const draft = createDraft(blocks(['timeline', 'clue-board', 'world-memo']))

  it('맨 위로 옮긴다', () => {
    expect(move(draft, 2, 0).blockTypes).toEqual([
      'world-memo',
      'timeline',
      'clue-board',
    ])
  })

  it('화살표 한 칸은 이웃과 자리를 바꾼다', () => {
    expect(moveBy(draft, 'clue-board', -1).blockTypes).toEqual([
      'clue-board',
      'timeline',
      'world-memo',
    ])
  })

  it('경계 밖이면 아무 일도 하지 않는다 — 같은 객체가 그대로 온다', () => {
    expect(moveBy(draft, 'timeline', -1)).toBe(draft)
    expect(moveBy(draft, 'world-memo', 1)).toBe(draft)
  })

  it('제자리에 놓으면 아무 일도 하지 않는다', () => {
    expect(move(draft, 1, 1)).toBe(draft)
  })
})

describe('toPublishItems', () => {
  it('자리 번호를 1부터 다시 매긴다 — 서버는 빠짐없이 이어지는 번호만 받는다', () => {
    expect(toPublishItems(['world-memo', 'timeline'])).toEqual([
      { blockType: 'world-memo', displayOrder: 1 },
      { blockType: 'timeline', displayOrder: 2 },
    ])
  })

  it('빈 구성은 빈 배열이다 — 「아무 블록도 세우지 않는다」이고 오류가 아니다', () => {
    expect(toPublishItems([])).toEqual([])
  })
})

describe('overlayEpisodeRow', () => {
  const draft = createDraft(blocks(['timeline']), { inherited: true })

  it('편집분이 없으면 서버 응답 그대로다', () => {
    expect(overlayEpisodeRow(true, undefined)).toEqual({
      overridden: true,
      unpublished: false,
    })
    expect(overlayEpisodeRow(false, undefined)).toEqual({
      overridden: false,
      unpublished: false,
    })
  })

  it('방금 만들어 둔 예외는 서버가 상속 중이라 해도 「직접 설정됨 + 미반영」이다', () => {
    expect(overlayEpisodeRow(false, draft)).toEqual({
      overridden: true,
      unpublished: true,
    })
  })

  it('반영까지 끝난 회차를 다시 열어 두기만 하면 미반영이 아니다', () => {
    const untouched = createDraft(blocks(['timeline']))

    expect(overlayEpisodeRow(true, untouched)).toEqual({
      overridden: true,
      unpublished: false,
    })
  })
})
