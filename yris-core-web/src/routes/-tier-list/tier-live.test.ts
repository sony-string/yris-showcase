import { describe, expect, it } from 'vitest'
import {
  tierBoardEventSchema,
  type TierBoardSnapshot,
  type TierMoveEvent,
} from '@/schemas/tier-list'
import { buildLanes } from './tier-board-state'
import {
  dragMarksByItem,
  initialLiveState,
  LIVE_EXPIRY_MS,
  liveReducer,
  nextExpiryAt,
  type LiveAction,
  type LiveState,
} from './tier-live'

const board: TierBoardSnapshot = {
  boardId: 't_1',
  title: '티어표',
  isMine: false,
  isPrivate: false,
  isLocked: false,
  likeCount: 0,
  liked: false,
  commentCount: 0,
  viewerCount: 4,
  createdAt: '2026-10-29T00:00:00Z',
  epoch: 'e1',
  seq: 10,
  items: [1, 2, 3].map((id) => ({
    id,
    title: `작품 ${id}`,
    posterUrl: null,
    archived: false,
    firstAiredYear: null,
    firstAiredQuarter: null,
    popularity: null,
  })),
  placements: [{ itemId: 1, tier: 'S', key: 'a0', seq: 3 }],
}

function move(fields: Partial<TierMoveEvent>): TierMoveEvent {
  return {
    t: 'move',
    itemId: 2,
    tier: 'B',
    key: 'a0',
    seq: 11,
    epoch: 'e1',
    by: '졸린펭귄',
    ...fields,
  }
}

function run(...actions: LiveAction[]): LiveState {
  return actions.reduce(liveReducer, initialLiveState(board))
}

function laneOf(state: LiveState, itemId: number): string | undefined {
  const lanes = buildLanes(board.items, state.positions, state.pending)
  return Object.entries(lanes).find(([, entries]) =>
    entries.some((entry) => entry.item.id === itemId),
  )?.[0]
}

describe('실시간 반영', () => {
  it('다른 epoch 이벤트는 버리고 스냅샷을 다시 받는다', () => {
    const state = run({ type: 'move', event: move({ epoch: 'e2' }), at: 0 })

    expect(laneOf(state, 2)).toBe('U')
    expect(state.resync).toBe(1)
  })

  it('연결될 때마다 스냅샷을 다시 받는다', () => {
    const state = run(
      { type: 'status', status: 'connected' },
      { type: 'status', status: 'disconnected' },
      { type: 'status', status: 'connected' },
    )

    expect(state.resync).toBe(2)
  })

  it('내 move 이벤트(꼬리 붙은 키)가 오면 대기를 걷고 이벤트 자리에 둔다', () => {
    const state = run(
      { type: 'sent', itemId: 2, lane: 'A', key: 'a0', at: 0 },
      { type: 'move', event: move({ tier: 'A', key: 'a0x7Qa' }), at: 10 },
    )

    expect(state.pending.size).toBe(0)
    expect(state.positions.get(2)).toEqual({
      lane: 'A',
      key: 'a0x7Qa',
      seq: 11,
    })
    // 내 이동은 미끄러뜨리지 않는다 — 놓은 자리에 이미 그려져 있다.
    expect(state.slide).toBeNull()
  })

  it('/user/queue/errors가 오면 알림 없이 원래 자리로 돌아간다', () => {
    const sent = run({ type: 'sent', itemId: 2, lane: 'A', key: 'a0', at: 0 })
    expect(laneOf(sent, 2)).toBe('A')

    const state = liveReducer(sent, { type: 'rejected', itemId: 2 })

    expect(laneOf(state, 2)).toBe('U')
  })

  it('5초 안에 확정되지 않으면 대기를 걷고 스냅샷을 다시 받는다', () => {
    const sent = run({
      type: 'sent',
      itemId: 2,
      lane: 'A',
      key: 'a0',
      at: 1000,
    })
    expect(nextExpiryAt(sent)).toBe(1000 + LIVE_EXPIRY_MS)

    const early = liveReducer(sent, {
      type: 'expire',
      at: 1000 + LIVE_EXPIRY_MS - 1,
    })
    expect(early.pending.size).toBe(1)

    const state = liveReducer(sent, {
      type: 'expire',
      at: 1000 + LIVE_EXPIRY_MS,
    })
    expect(state.pending.size).toBe(0)
    expect(state.resync).toBe(1)
  })

  it('다른 사람의 move는 이동 알림에 남는다', () => {
    const state = run({ type: 'move', event: move({ by: '구름' }), at: 50 })

    expect(state.remoteMove).toEqual({
      itemId: 2,
      lane: 'B',
      by: '구름',
      seq: 11,
    })
  })

  it('내 move는 앞서 받은 이동 알림을 덮지 않는다', () => {
    const state = run(
      { type: 'move', event: move({ by: '구름' }), at: 50 },
      { type: 'sent', itemId: 3, lane: 'A', key: 'a0', at: 60 },
      {
        type: 'move',
        event: move({ itemId: 3, tier: 'A', key: 'a0x7Qa', seq: 12 }),
        at: 70,
      },
    )

    expect(state.remoteMove?.seq).toBe(11)
    expect(state.lastMove?.itemId).toBe(3)
  })

  it('이미 반영된 move로는 이동 알림이 다시 뜨지 않는다', () => {
    const first = run({ type: 'move', event: move({ by: '구름' }), at: 50 })

    const state = liveReducer(first, {
      type: 'move',
      event: move({ by: '구름' }),
      at: 60,
    })

    expect(state.remoteMove).toBe(first.remoteMove)
  })

  it('다른 사람의 move를 받으면 마지막 이동 줄을 바꾸고 그 작품을 미끄러뜨린다', () => {
    const state = run({ type: 'move', event: move({ by: null }), at: 50 })

    expect(state.lastMove).toEqual({ itemId: 2, lane: 'B', by: null, at: 50 })
    expect(state.slide).toEqual({ itemId: 2, seq: 11 })
  })

  it('첫 viewers 전에는 스냅샷 값이고, viewers {count: 3}을 받으면 3이다', () => {
    expect(run().viewerCount).toBeNull()
    expect(run({ type: 'viewers', count: 3 }).viewerCount).toBe(3)
  })
})

describe('드래그 표시', () => {
  it('drag를 받으면 칩이 보였다가 5초 동안 갱신이 없으면 사라진다', () => {
    const shown = run({
      type: 'drag',
      sid: 's1',
      itemId: 3,
      by: '애니고인물',
      at: 0,
    })
    expect(dragMarksByItem(shown).get(3)).toBe('애니고인물')

    const kept = liveReducer(shown, { type: 'expire', at: LIVE_EXPIRY_MS - 1 })
    expect(dragMarksByItem(kept).has(3)).toBe(true)

    const gone = liveReducer(shown, { type: 'expire', at: LIVE_EXPIRY_MS })
    expect(dragMarksByItem(gone).has(3)).toBe(false)
  })

  it('같은 sid의 itemId: null이 오면 바로 사라진다', () => {
    const state = run(
      { type: 'drag', sid: 's1', itemId: 3, by: '애니고인물', at: 0 },
      { type: 'drag', sid: 's1', itemId: null, by: '애니고인물', at: 10 },
    )

    expect(dragMarksByItem(state).size).toBe(0)
  })

  it('그 작품의 move가 오면 표시를 걷는다', () => {
    const state = run(
      { type: 'drag', sid: 's1', itemId: 2, by: '애니고인물', at: 0 },
      { type: 'move', event: move({}), at: 10 },
    )

    expect(dragMarksByItem(state).has(2)).toBe(false)
  })
})

describe('이벤트 읽기', () => {
  it('null 필드가 빠져 와도 null로 읽는다', () => {
    expect(
      tierBoardEventSchema.parse({
        t: 'move',
        itemId: 2,
        tier: 'U',
        seq: 12,
        epoch: 'e1',
      }),
    ).toMatchObject({ key: null })
    expect(tierBoardEventSchema.parse({ t: 'comment', id: 7 })).toMatchObject({
      parentId: null,
    })
    expect(tierBoardEventSchema.parse({ t: 'drag', sid: 's1' })).toMatchObject({
      itemId: null,
    })
  })
})
