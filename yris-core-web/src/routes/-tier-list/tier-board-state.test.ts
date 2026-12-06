import { describe, expect, it } from 'vitest'
import type {
  TierBoardSnapshot,
  TierItem,
  TierMoveEvent,
} from '@/schemas/tier-list'
import {
  applyMove,
  buildLanes,
  isOwnMove,
  keyBetween,
  keyForDrop,
  mergePositions,
  positionsFromSnapshot,
  type LaneEntry,
} from './tier-board-state'

function item(id: number, archived = false): TierItem {
  return {
    id,
    title: `작품 ${id}`,
    posterUrl: null,
    archived,
    firstAiredYear: null,
    firstAiredQuarter: null,
    popularity: null,
  }
}

function snapshot(fields: Partial<TierBoardSnapshot> = {}): TierBoardSnapshot {
  return {
    boardId: 't_1',
    title: '티어표',
    isMine: false,
    isPrivate: false,
    isLocked: false,
    likeCount: 0,
    liked: false,
    commentCount: 0,
    viewerCount: 0,
    createdAt: '2026-10-29T00:00:00Z',
    epoch: 'e1',
    seq: 10,
    items: [item(1), item(2), item(3), item(4), item(5, true)],
    placements: [
      { itemId: 2, tier: 'S', key: 'a1', seq: 4 },
      { itemId: 1, tier: 'S', key: 'a0', seq: 3 },
      { itemId: 5, tier: 'C', key: 'a0', seq: 2 },
    ],
    ...fields,
  }
}

function move(fields: Partial<TierMoveEvent>): TierMoveEvent {
  return {
    t: 'move',
    itemId: 3,
    tier: 'A',
    key: 'a0',
    seq: 11,
    epoch: 'e1',
    by: '졸린펭귄',
    ...fields,
  }
}

function entries(...keys: (string | null)[]): LaneEntry[] {
  return keys.map((key, index) => ({ item: item(index + 100), key }))
}

describe('배치 그리기', () => {
  it('줄 안은 키 순서, 미선정은 풀 순서에서 놓인 작품과 보관 작품을 뺀다', () => {
    const board = snapshot()
    const lanes = buildLanes(
      board.items,
      positionsFromSnapshot(board),
      new Map(),
    )

    expect(lanes.S.map((entry) => entry.item.id)).toEqual([1, 2])
    expect(lanes.C.map((entry) => entry.item.id)).toEqual([5])
    expect(lanes.U.map((entry) => entry.item.id)).toEqual([3, 4])
  })

  it('같은 키면 작품 ID 순이고, 키는 문자 코드 순으로 비교한다', () => {
    const board = snapshot({
      placements: [
        { itemId: 4, tier: 'B', key: 'a0', seq: 1 },
        { itemId: 3, tier: 'B', key: 'a0', seq: 2 },
        { itemId: 1, tier: 'B', key: 'Zz', seq: 3 },
      ],
    })
    const lanes = buildLanes(
      board.items,
      positionsFromSnapshot(board),
      new Map(),
    )

    // 대문자가 소문자보다 앞이다(`COLLATE "C"`) — 사전 순이면 a0가 앞에 선다.
    expect(lanes.B.map((entry) => entry.item.id)).toEqual([1, 3, 4])
  })

  it('대기 중인 이동은 확인한 배치를 덮는다', () => {
    const board = snapshot()
    const pending = new Map([[3, { lane: 'S' as const, key: 'Zz', sentAt: 0 }]])
    const lanes = buildLanes(board.items, positionsFromSnapshot(board), pending)

    expect(lanes.S.map((entry) => entry.item.id)).toEqual([3, 1, 2])
    expect(lanes.U.map((entry) => entry.item.id)).toEqual([4])
  })
})

describe('줄 경계 키', () => {
  it('맨 앞·사이·맨 뒤·빈 줄에 놓으면 (null,첫)·(앞,뒤)·(끝,null)·(null,null) 사이 키다', () => {
    const lane = entries('a0', null, 'a1')
    const dropped = (at: number, keys: LaneEntry[]) =>
      keyForDrop(keys, keys[at]?.item.id ?? -1)

    const first = keyForDrop(
      [{ item: item(9), key: null }, ...entries('a0')],
      9,
    )
    expect(first).not.toBeNull()
    expect(String(first) < 'a0').toBe(true)

    const middle = String(dropped(1, lane))
    expect(middle > 'a0' && middle < 'a1').toBe(true)

    const last = keyForDrop([...entries('a1'), { item: item(9), key: null }], 9)
    expect(last).not.toBeNull()
    expect(String(last) > 'a1').toBe(true)

    expect(keyForDrop([{ item: item(9), key: null }], 9)).toBe('a0')
  })

  it('만든 키가 60자를 넘으면 보내지 않는다(null)', () => {
    const long = `a0${'V'.repeat(58)}`
    expect(long.length).toBe(60)

    expect(keyBetween(long, `${long}1`)).toBeNull()
  })

  it('앞뒤 키가 같으면 키를 만들 수 없다(null)', () => {
    expect(keyBetween('a1', 'a1')).toBeNull()
  })
})

describe('LWW 반영', () => {
  it('seq 작은 이벤트가 늦게 오면 버린다', () => {
    const positions = applyMove(
      positionsFromSnapshot(snapshot()),
      move({ seq: 12 }),
    )
    const stale = move({ tier: 'D', seq: 11 })

    expect(applyMove(positions, stale)).toBe(positions)
    expect(positions.get(3)).toEqual({ lane: 'A', key: 'a0', seq: 12 })
  })

  it('다시 받은 스냅샷이 더 오래되면 작품마다 seq 큰 쪽을 유지한다', () => {
    const current = applyMove(
      positionsFromSnapshot(snapshot()),
      move({ seq: 12 }),
    )
    const older = snapshot({ seq: 11 })

    const merged = mergePositions(current, 'e1', older)

    expect(merged.get(3)).toEqual({ lane: 'A', key: 'a0', seq: 12 })
    expect(merged.get(1)).toEqual({ lane: 'S', key: 'a0', seq: 3 })
  })

  it('epoch가 다른 스냅샷은 통째로 바꾼다', () => {
    const current = applyMove(
      positionsFromSnapshot(snapshot()),
      move({ seq: 12 }),
    )

    const merged = mergePositions(
      current,
      'e1',
      snapshot({ epoch: 'e2', seq: 1 }),
    )

    expect(merged.get(3)).toEqual({ lane: 'U', key: null, seq: 1 })
  })

  it('서버가 꼬리를 붙인 키도 내가 보낸 이동으로 본다', () => {
    const pending = { lane: 'B' as const, key: 'a1', sentAt: 0 }

    expect(isOwnMove(pending, move({ tier: 'B', key: 'a1x7Qa' }))).toBe(true)
    expect(isOwnMove(pending, move({ tier: 'C', key: 'a1' }))).toBe(false)
    expect(isOwnMove(pending, move({ tier: 'B', key: 'a2' }))).toBe(false)
  })
})
