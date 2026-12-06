import { afterEach, describe, expect, expectTypeOf, it, vi } from 'vitest'
import {
  registerSyncActions,
  resetSyncActions,
  syncActions,
  type SyncActions,
} from '@/sync/engine/sync-actions'
import type { SyncAction } from '@/sync/engine/types'

afterEach(() => resetSyncActions())

describe('syncActions', () => {
  it('함수 이름은 SyncAction의 a 값과 같다', () => {
    expectTypeOf<keyof SyncActions>().toEqualTypeOf<SyncAction['a']>()
    expect(Object.keys(syncActions('A')).sort()).toStrictEqual(
      ['nextEpisode', 'openRoomEpisode', 'reconnect', 'resync'].sort(),
    )
  })

  it('함수마다 그 방 받는 쪽에 같은 이름의 SyncAction 하나를 넘긴다', () => {
    const received: SyncAction[] = []
    registerSyncActions('A', (action) => received.push(action))
    const actions = syncActions('A')

    actions.resync()
    actions.openRoomEpisode()
    actions.reconnect()
    actions.nextEpisode()

    expect(received).toStrictEqual([
      { a: 'resync' },
      { a: 'openRoomEpisode' },
      { a: 'reconnect' },
      { a: 'nextEpisode' },
    ])
  })

  it('다른 방의 받는 쪽은 부르지 않고, 받는 쪽이 없는 방은 아무 일도 하지 않는다', () => {
    const roomA = vi.fn()
    registerSyncActions('A', roomA)

    syncActions('B').resync()
    expect(() => syncActions('C').resync()).not.toThrow()

    expect(roomA).not.toHaveBeenCalled()
  })

  it('먼저 받은 묶음도 부르는 순간 등록된 받는 쪽으로 간다', () => {
    const actions = syncActions('A')
    const handler = vi.fn()

    actions.resync()
    registerSyncActions('A', handler)
    actions.resync()

    expect(handler).toHaveBeenCalledExactlyOnceWith({ a: 'resync' })
    expect(syncActions('A')).toBe(actions)
  })

  it('같은 방에 다시 두면 새 받는 쪽이 이기고, 옛 해제는 새 받는 쪽을 빼지 않는다', () => {
    const first = vi.fn()
    const second = vi.fn()
    const offFirst = registerSyncActions('A', first)
    const offSecond = registerSyncActions('A', second)

    offFirst()
    syncActions('A').nextEpisode()
    offSecond()
    syncActions('A').nextEpisode()

    expect(first).not.toHaveBeenCalled()
    expect(second).toHaveBeenCalledExactlyOnceWith({ a: 'nextEpisode' })
  })
})
