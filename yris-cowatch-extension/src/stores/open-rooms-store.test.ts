import { describe, expect, it } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import type { RoomSnapshot } from '@/schemas/room-snapshot'

const store = () => useOpenRoomsStore.getState()
const roomIds = () => store().rooms.map((room) => room.roomId)
const snapshot = (roomId: string, viewerCount: number): RoomSnapshot => ({
  roomId,
  title: `${roomId} 방`,
  viewerCount,
  scheduledStartsAt: null,
})

describe('useOpenRoomsStore', () => {
  it('방 1~6을 차례로 보이면 5개만 남고 맨 앞은 6, 방 1이 빠진다 — #73', () => {
    for (const id of ['1', '2', '3', '4', '5', '6']) store().show(id)

    expect(roomIds()).toEqual(['6', '5', '4', '3', '2'])
  })

  it('[3,2,1]에서 1을 다시 보이면 [1,3,2]이고 길이는 그대로다 — #74', () => {
    for (const id of ['1', '2', '3']) store().show(id)

    store().show('1')

    expect(roomIds()).toEqual(['1', '3', '2'])
  })

  it('스냅샷을 두면 인원 수가 스냅샷 viewerCount가 되고, 목록에 없는 방은 무시한다', () => {
    store().show('A')

    store().setSnapshot('A', snapshot('A', 4))
    store().setSnapshot('Z', snapshot('Z', 9))
    store().setViewerCount('A', 37)

    expect(store().rooms).toEqual([
      {
        roomId: 'A',
        snapshot: snapshot('A', 4),
        viewerCount: 37,
        closed: null,
      },
    ])
  })

  it('강퇴·종료 표시는 순서를 바꾸지 않는다 — #75·#76', () => {
    for (const id of ['B', 'A']) store().show(id)

    store().markClosed('A', 'kicked')
    store().markClosed('B', 'ended')

    expect(store().rooms.map((r) => [r.roomId, r.closed])).toEqual([
      ['A', 'kicked'],
      ['B', 'ended'],
    ])
  })

  it('보이는 방을 빼면 다음 줄이 보이는 방이 되고, 목록에 없는 방은 변화가 없다 — #91', () => {
    for (const id of ['B', 'A']) store().show(id)

    store().remove('A')
    expect(roomIds()).toEqual(['B'])

    const before = store().rooms
    store().remove('C')
    expect(store().rooms).toBe(before)
  })

  it('고르기 결과는 clear()가 목록과 함께 비운다 — #82', () => {
    store().show('A')
    store().setEntryResult('entry-error')

    store().clear()

    expect(store().rooms).toEqual([])
    expect(store().entryResult).toBeNull()
  })
})
