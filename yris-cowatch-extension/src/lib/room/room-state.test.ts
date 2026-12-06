import { act } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import * as roomState from '@/lib/room/room-state'
import {
  closeRoom,
  getRoomState,
  onRoomClosed,
  subscribeRoomState,
} from '@/lib/room/room-state'
import { runtime } from '@/lib/room/runtime'
import { useRoomStateStore } from '@/stores/room-state-store'
import { flushMicrotasks } from '@/test/fake-chrome'
import {
  SIGNED_OUT,
  UNREACHABLE,
  signedIn,
  writeAccount,
} from '@/test/render-panel'
import {
  JUNHO,
  MINWOO,
  NEWCOMER,
  R,
  S,
  UIHYEON,
  YEONGPYO,
  enter,
  hostChanged,
  memberKicked,
  openRooms,
  roomEnded,
  snapshotOf,
  startTestbed,
  viewerCount,
  youWereKicked,
  type RoomTestbed,
} from '@/test/room-testbed'

const DETACH = { type: 'player/detach' }

/** 방 R의 참여자 ID(저장소 순서)와 버전. */
function membersOf(roomId: string) {
  const record = useRoomStateStore.getState().rooms[roomId]
  return {
    ids: record?.members?.map((member) => member.userId) ?? null,
    version: record?.memberVersion ?? null,
  }
}

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe('방 상태 — 곧 끝남 마감 시각 · 종료 사유', () => {
  const CLOSING = '2026-10-29T12:01:00Z'

  it('스냅샷의 closingAt을 방 상태에 싣고, 없으면 null이다', async () => {
    await startTestbed('U3')

    enter(R, snapshotOf(R, { closingAt: CLOSING }))
    expect(getRoomState(R)?.closingAt).toBe(CLOSING)

    enter(S)
    expect(getRoomState(S)?.closingAt).toBeNull()
  })

  it('참여자 변화분의 closingAt이 오면 걸고, null이 오면 걷고, 칸이 없으면 그대로 둔다', async () => {
    const bed = await startTestbed('U3')
    enter(R)

    bed.realtime.emit(R, viewerCount(53, { left: ['U2'], closingAt: CLOSING }))
    expect(getRoomState(R)?.closingAt).toBe(CLOSING)

    bed.realtime.emit(R, viewerCount(54, { left: ['U4'] }))
    expect(getRoomState(R)?.closingAt).toBe(CLOSING)

    bed.realtime.emit(
      R,
      viewerCount(55, { joined: [NEWCOMER], closingAt: null }),
    )
    expect(getRoomState(R)?.closingAt).toBeNull()
  })

  it('closingAt 모양이 틀려도 스냅샷을 버리지 않고 마감 시각만 모르는 것으로 둔다', async () => {
    await startTestbed('U3')

    enter(R, snapshotOf(R, { closingAt: 12345 }))

    expect(getRoomState(R)).toMatchObject({ roomId: R, closingAt: null })
  })

  it('room.ended의 사유를 남기고 마감 시각은 걷는다', async () => {
    const bed = await startTestbed('U3')
    enter(R, snapshotOf(R, { closingAt: CLOSING }))

    bed.realtime.emit(R, roomEnded('EMPTY_TIMEOUT'))

    expect(getRoomState(R)).toMatchObject({
      endReason: 'EMPTY_TIMEOUT',
      closingAt: null,
    })
  })
})

describe('방 상태 — 스냅샷과 방장', () => {
  it('show 뒤 setSnapshot이면 스냅샷으로 방 상태와 목록 4줄·버전 52를 만든다 — #1', async () => {
    await startTestbed('U3')

    enter(R)

    expect(getRoomState(R)).toEqual({
      roomId: R,
      hostUserId: 'U1',
      hostVersion: 3,
      hostDisplay: { nickname: '민우', nicknameCode: '001233' },
      amHost: false,
      ended: false,
      kicked: false,
      startEpisodeId: 4127,
      connection: null,
      hostOnline: true,
      hostAwaySince: null,
      closingAt: null,
      endReason: null,
    })
    expect(membersOf(R)).toEqual({
      ids: ['U1', 'U3', 'U2', 'U4'],
      version: 52,
    })
  })

  it('같은 스냅샷이 onRoomSnapshot watch로 다시 오면 바뀌지 않고 구독자를 부르지 않는다 — #2', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    const before = getRoomState(R)
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)

    realtime.emitSnapshot(R, snapshotOf(R), 'watch')

    expect(subscriber).not.toHaveBeenCalled()
    expect(getRoomState(R)).toBe(before)
  })

  it('subscribeAccount의 uid가 방장 U1이면 amHost가 참이다 — #3', async () => {
    await startTestbed('U1')

    enter(R)

    expect(getRoomState(R)?.amHost).toBe(true)
  })

  it('같은 사람의 비회원 → 회원(웹 로그인)이면 R을 떼기만 하고 짝은 지우지 않는다', async () => {
    const bed = await startTestbed({ state: 'guest', uid: 'G1' })
    enter(R)

    await act(() => writeAccount({ state: 'signed-in', uid: 'U9' }))
    await flushMicrotasks()

    expect(bed.playerSend).toHaveBeenCalledExactlyOnceWith(R, DETACH)
    expect(bed.forgets).not.toHaveBeenCalled()
    expect(runtime.keepPairs.size).toBe(0)
  })

  it('회원 → 비회원(웹 로그아웃)도 짝을 지우지 않고, 회원 A → 회원 B는 지금처럼 짝을 지운다', async () => {
    const bed = await startTestbed('U3')
    enter(R)
    await act(() => writeAccount({ state: 'guest', uid: 'G1' }))
    await flushMicrotasks()
    expect(bed.forgets).not.toHaveBeenCalled()

    enter(R)
    await act(() => writeAccount({ state: 'signed-in', uid: 'U9' }))
    await flushMicrotasks()

    // 회원 번호가 U3 → U9로 바뀌었다 — 비회원을 거쳤어도 다른 사람이다.
    expect(bed.forgets).toHaveBeenCalledExactlyOnceWith(R)
  })

  it('로그인이 아니면 uid가 null이라 amHost가 거짓이다 — #4', async () => {
    await startTestbed('U1')
    enter(R)
    expect(getRoomState(R)?.amHost).toBe(true)

    await act(() => writeAccount(SIGNED_OUT))
    await flushMicrotasks()

    expect(getRoomState(R)?.amHost).toBe(false)
  })

  it('재발급 일시 실패(unreachable)면 amHost 참을 그대로 두고, 같은 계정으로 돌아와도 구독자를 부르지 않는다 — #74', async () => {
    await startTestbed('U1')
    enter(R)
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)

    await act(() => writeAccount(UNREACHABLE))
    await flushMicrotasks()
    expect(getRoomState(R)?.amHost).toBe(true)
    expect(subscriber).not.toHaveBeenCalled()

    await act(() => writeAccount(signedIn('U1')))
    await flushMicrotasks()
    expect(getRoomState(R)?.amHost).toBe(true)
    expect(subscriber).not.toHaveBeenCalled()
  })

  it('unreachable 중 room.host-changed U2·hostVersion 4가 오면 직전 uid U1로 다시 계산해 amHost가 거짓이다 — #75', async () => {
    const { realtime } = await startTestbed('U1')
    enter(R)
    await act(() => writeAccount(UNREACHABLE))
    await flushMicrotasks()
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)

    realtime.emit(R, hostChanged(JUNHO, 4))

    expect(getRoomState(R)).toMatchObject({ hostUserId: 'U2', amHost: false })
    expect(subscriber).toHaveBeenCalledTimes(1)

    // 방장이 다시 U1이 되면 직전 uid U1과 같아 참이다(실패 중에도 uid를 잊지 않는다).
    realtime.emit(R, hostChanged(MINWOO, 5))
    expect(getRoomState(R)).toMatchObject({ hostUserId: 'U1', amHost: true })
  })

  it('room.host-changed U2·hostVersion 4면 방장 세 칸이 준호로 바뀌고 구독자를 1회 부른다 — #5', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)

    realtime.emit(R, hostChanged(JUNHO, 4))

    expect(getRoomState(R)).toMatchObject({
      hostUserId: 'U2',
      hostVersion: 4,
      hostDisplay: { nickname: '준호', nicknameCode: '000077' },
    })
    expect(subscriber).toHaveBeenCalledTimes(1)
  })

  it('가진 hostVersion 4에 4·3이 오면 버리고 구독자를 부르지 않는다 — #6', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    realtime.emit(R, hostChanged(JUNHO, 4))
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)

    realtime.emit(R, hostChanged(UIHYEON, 4))
    realtime.emit(R, hostChanged(MINWOO, 3))

    expect(getRoomState(R)?.hostUserId).toBe('U2')
    expect(subscriber).not.toHaveBeenCalled()
  })

  it('변화분 v53의 hostUserId U4·hostVersion 4를 적용하면 방장이 의현이고 이름은 목록 줄에서 온다 — #7', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)

    realtime.emit(R, viewerCount(53, { hostUserId: 'U4', hostVersion: 4 }))

    expect(getRoomState(R)).toMatchObject({
      hostUserId: 'U4',
      hostVersion: 4,
      hostDisplay: { nickname: '의현', nicknameCode: '007781' },
    })
  })

  it('변화분 속 방장이 목록에 없으면 hostDisplay가 null이다 — #8', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R, snapshotOf(R, { members: [MINWOO, YEONGPYO, JUNHO] }))

    realtime.emit(R, viewerCount(53, { hostUserId: 'U4', hostVersion: 4 }))

    expect(getRoomState(R)).toMatchObject({
      hostUserId: 'U4',
      hostVersion: 4,
      hostDisplay: null,
    })
  })

  it('보이지 않는 R에 resubscribed 스냅샷 hostVersion 5·방장 U2가 오면 방장을 준호로 고친다 — #9', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    enter(S)
    expect(openRooms().rooms[0]?.roomId).toBe(S)

    realtime.emitSnapshot(
      R,
      snapshotOf(R, { host: JUNHO, hostVersion: 5 }),
      'resubscribed',
    )

    expect(getRoomState(R)).toMatchObject({
      hostUserId: 'U2',
      hostVersion: 5,
      hostDisplay: { nickname: '준호', nicknameCode: '000077' },
    })
  })

  it('가진 hostVersion 5보다 낮은 4의 스냅샷이면 방장을 그대로 둔다 — #10', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R, snapshotOf(R, { host: JUNHO, hostVersion: 5 }))

    realtime.emitSnapshot(
      R,
      snapshotOf(R, { host: UIHYEON, hostVersion: 4 }),
      'requested',
    )

    expect(getRoomState(R)).toMatchObject({ hostUserId: 'U2', hostVersion: 5 })
  })

  it('setRoomConnection reconnecting이면 connection이 바뀌고 구독자를 1회 부른다 — #11', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)

    realtime.setRoomConnection(R, 'reconnecting')

    expect(getRoomState(R)?.connection).toBe('reconnecting')
    expect(subscriber).toHaveBeenCalledTimes(1)
  })

  it('모듈은 §3.3 함수만 내보내고 상태를 바꾸는 것은 closeRoom 하나다 — #12', async () => {
    expect(Object.keys(roomState).sort()).toEqual(
      [
        'closeRoom',
        'getRoomState',
        'onRoomClosed',
        'startRoomModule',
        'subscribeRoomState',
        'useRoomFrameProps',
        'useRoomState',
      ].sort(),
    )
    // 읽기 함수는 저장소를 건드리지 않는다.
    const { realtime } = await startTestbed('U3')
    enter(R)
    const before = useRoomStateStore.getState()
    getRoomState(R)
    subscribeRoomState(R, () => {})()
    onRoomClosed(R, () => {})()
    expect(useRoomStateStore.getState()).toBe(before)
    expect(realtime.requestSnapshotCalls).toEqual([])
  })
})

describe('방 상태 — 방장 접속 칸(FDH-233 SD-31, 번호는 SPEC-281)', () => {
  /** 적용 함수가 받는 시각 — 부르는 쪽(room-state)이 `performance.now()`로 넘긴다. */
  const at = (ms: number) => vi.spyOn(performance, 'now').mockReturnValue(ms)

  it('변화분 v53 left [U1]이 now 5,000에 오면 hostOnline 거짓·hostAwaySince 5,000이고 구독자를 1회 부른다 — #76', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)
    at(5_000)

    realtime.emit(R, viewerCount(53, { left: ['U1'] }))

    expect(getRoomState(R)).toMatchObject({
      hostOnline: false,
      hostAwaySince: 5_000,
    })
    expect(subscriber).toHaveBeenCalledTimes(1)
  })

  it('76 뒤 v54 joined [U1]이면 hostOnline 참·hostAwaySince null이고 구독자를 1회 부른다 — #77', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    at(5_000)
    realtime.emit(R, viewerCount(53, { left: ['U1'] }))
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)
    at(9_000)

    realtime.emit(R, viewerCount(54, { joined: [MINWOO] }))

    expect(getRoomState(R)).toMatchObject({
      hostOnline: true,
      hostAwaySince: null,
    })
    expect(subscriber).toHaveBeenCalledTimes(1)
  })

  it('76 뒤 room.host-changed U2·hostVersion 4면 방장이 준호이고 hostOnline 참·hostAwaySince null이다 — #78', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    at(5_000)
    realtime.emit(R, viewerCount(53, { left: ['U1'] }))

    realtime.emit(R, hostChanged(JUNHO, 4))

    expect(getRoomState(R)).toMatchObject({
      hostUserId: 'U2',
      hostDisplay: { nickname: '준호', nicknameCode: '000077' },
      hostOnline: true,
      hostAwaySince: null,
    })
  })

  it('show 뒤 setSnapshot의 members에 방장 U1이 없으면 hostOnline 거짓·hostAwaySince null이다 — #79', async () => {
    await startTestbed('U3')
    at(3_000)

    enter(R, snapshotOf(R, { members: [YEONGPYO, JUNHO, UIHYEON] }))

    expect(getRoomState(R)).toMatchObject({
      hostUserId: 'U1',
      hostOnline: false,
      hostAwaySince: null,
    })
  })

  it('76 뒤 resubscribed v55(방장 U1, 목록에 U1 없음)면 hostAwaySince 5,000 그대로·구독자 0회, 같은 이벤트가 방장 U2·hostVersion 4·목록에 U2 없음이면 준호로 바뀌고 참·null이다 — #80', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    at(5_000)
    realtime.emit(R, viewerCount(53, { left: ['U1'] }))
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)
    at(20_000)

    realtime.emitSnapshot(
      R,
      snapshotOf(R, {
        members: [YEONGPYO, JUNHO, UIHYEON],
        memberVersion: 55,
      }),
      'resubscribed',
    )

    expect(getRoomState(R)).toMatchObject({
      hostOnline: false,
      hostAwaySince: 5_000,
    })
    expect(subscriber).not.toHaveBeenCalled()

    realtime.emitSnapshot(
      R,
      snapshotOf(R, {
        host: JUNHO,
        hostVersion: 4,
        members: [YEONGPYO, UIHYEON],
        memberVersion: 56,
      }),
      'resubscribed',
    )

    expect(getRoomState(R)).toMatchObject({
      hostUserId: 'U2',
      hostDisplay: { nickname: '준호', nicknameCode: '000077' },
      hostOnline: true,
      hostAwaySince: null,
    })
  })

  it('1 뒤 v53 left [U2]면 두 칸이 참·null 그대로이고 구독자 0회 — #81', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    const subscriber = vi.fn()
    subscribeRoomState(R, subscriber)
    at(5_000)

    realtime.emit(R, viewerCount(53, { left: ['U2'] }))

    expect(getRoomState(R)).toMatchObject({
      hostOnline: true,
      hostAwaySince: null,
    })
    expect(membersOf(R).ids).not.toContain('U2')
    expect(subscriber).not.toHaveBeenCalled()
  })

  it('처음 스냅샷의 members가 null이면 hostOnline 참·hostAwaySince null이다 — #81', async () => {
    await startTestbed('U3')

    enter(R, snapshotOf(R, { members: null, memberVersion: null }))

    expect(getRoomState(R)).toMatchObject({
      hostOnline: true,
      hostAwaySince: null,
    })
  })
})

describe('방 상태 — 목록에서 빠짐과 계정', () => {
  it('열린 R을 remove하면 떼기·짝 지우기를 1회씩 보내고 상태와 구독 넷을 지우며 안내하지 않는다 — #13', async () => {
    const bed = await startTestbed('U3')
    enter(R)
    expect(bed.realtime.subscriptionCount(R)).toBe(4)

    openRooms().remove(R)

    expect(bed.playerSend).toHaveBeenCalledTimes(1)
    expect(bed.playerSend).toHaveBeenCalledWith(R, DETACH)
    expect(bed.forgets).toHaveBeenCalledTimes(1)
    expect(bed.forgets).toHaveBeenCalledWith(R)
    expect(getRoomState(R)).toBeNull()
    expect(membersOf(R).ids).toBeNull()
    expect(bed.realtime.subscriptionCount(R)).toBe(0)
    expect(bed.marks).not.toHaveBeenCalled()
  })

  it('onAccountChange가 불리면 방 상태와 참여자 목록을 지운다 — #14', async () => {
    await startTestbed('U3')
    enter(R)

    await act(() => writeAccount(SIGNED_OUT))
    await act(() => writeAccount(signedIn('U9')))
    await flushMicrotasks()

    expect(getRoomState(R)).toBeNull()
    expect(useRoomStateStore.getState().rooms).toEqual({})
  })
})

describe('방 상태 — 참여자 변화분', () => {
  it('가진 52에 v53 joined U5·left U2면 U5를 더하고 준호를 빼고 버전을 53으로 올린다 — #18', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)

    realtime.emit(R, viewerCount(53, { joined: [NEWCOMER], left: ['U2'] }))

    expect(membersOf(R)).toEqual({
      ids: ['U1', 'U3', 'U4', 'U5'],
      version: 53,
    })
  })

  it('같은 v53을 두 번 받으면 둘째를 버려 결과가 같다 — #19', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    const delta = viewerCount(53, { joined: [NEWCOMER], left: ['U2'] })

    realtime.emit(R, delta)
    const once = useRoomStateStore.getState().rooms[R]
    realtime.emit(R, delta)

    expect(useRoomStateStore.getState().rooms[R]).toBe(once)
    expect(membersOf(R)).toEqual({
      ids: ['U1', 'U3', 'U4', 'U5'],
      version: 53,
    })
  })

  it('가진 52에 v55가 오면 적용하지 않고 requestSnapshot을 1회 부른다 — #20', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)

    realtime.emit(R, viewerCount(55, { joined: [NEWCOMER] }))

    expect(membersOf(R).version).toBe(52)
    expect(realtime.requestSnapshotCalls).toEqual([R])
  })

  it('room.host-changed를 적용하고 2초 동안 변화분이 없으면 requestSnapshot을 1회 부른다 — #21', async () => {
    vi.useFakeTimers()
    const { realtime } = await startTestbed('U3')
    enter(R)

    realtime.emit(R, hostChanged(JUNHO, 4))
    vi.advanceTimersByTime(1_999)
    expect(realtime.requestSnapshotCalls).toEqual([])
    vi.advanceTimersByTime(1)

    expect(realtime.requestSnapshotCalls).toEqual([R])
    vi.advanceTimersByTime(10_000)
    expect(realtime.requestSnapshotCalls).toEqual([R])
  })

  it('다시 받은 requested 스냅샷 v57로 목록을 바꾸고 이어 온 v58을 적용한다 — #22', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    realtime.emit(R, viewerCount(55, { joined: [NEWCOMER] }))

    realtime.emitSnapshot(
      R,
      snapshotOf(R, {
        members: [MINWOO, YEONGPYO, UIHYEON, NEWCOMER],
        memberVersion: 57,
      }),
      'requested',
    )
    expect(membersOf(R)).toEqual({ ids: ['U1', 'U3', 'U4', 'U5'], version: 57 })
    realtime.emit(R, viewerCount(58, { joined: [JUNHO] }))

    expect(membersOf(R)).toEqual({
      ids: ['U1', 'U3', 'U4', 'U5', 'U2'],
      version: 58,
    })
  })

  it('다시 받기가 실패해 snapshot null이 오면 그대로 두고 이어 온 v60에 requestSnapshot을 다시 1회 부른다 — #23', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    realtime.emit(R, viewerCount(55))
    const before = useRoomStateStore.getState().rooms[R]

    realtime.emitSnapshot(R, null, 'requested')
    expect(useRoomStateStore.getState().rooms[R]).toBe(before)
    realtime.emit(R, viewerCount(60))

    expect(useRoomStateStore.getState().rooms[R]).toBe(before)
    expect(realtime.requestSnapshotCalls).toEqual([R, R])
  })

  it('가진 53에 v50 스냅샷이 오면 목록을 그대로 둔다 — #24', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    realtime.emit(R, viewerCount(53, { left: ['U2'] }))

    realtime.emitSnapshot(R, snapshotOf(R, { memberVersion: 50 }), 'requested')

    expect(membersOf(R)).toEqual({ ids: ['U1', 'U3', 'U4'], version: 53 })
  })

  it('다른 사람 room.member-kicked면 그 줄을 빼고 버전은 두며 이어 온 v53 left도 결과가 같다 — #25', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)

    realtime.emit(R, memberKicked('U2'))
    expect(membersOf(R)).toEqual({ ids: ['U1', 'U3', 'U4'], version: 52 })
    realtime.emit(R, memberKicked('U2'))
    realtime.emit(R, viewerCount(53, { left: ['U2'] }))

    expect(membersOf(R)).toEqual({ ids: ['U1', 'U3', 'U4'], version: 53 })
  })

  it('스냅샷 members가 null이고 LIVE면 목록과 버전을 그대로 둔다 — #26', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)

    realtime.emitSnapshot(
      R,
      snapshotOf(R, { members: null, memberVersion: null }),
      'resubscribed',
    )

    expect(membersOf(R)).toEqual({
      ids: ['U1', 'U3', 'U2', 'U4'],
      version: 52,
    })
    expect(getRoomState(R)?.ended).toBe(false)
  })

  it('memberVersion이 없는 변화분은 버리고 console.warn을 1회 남긴다 — #27', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const { realtime } = await startTestbed('U3')
    enter(R)
    const before = useRoomStateStore.getState().rooms[R]
    const malformed = viewerCount(53, { joined: [NEWCOMER] })
    delete (malformed.payload as { memberVersion?: number }).memberVersion

    realtime.emit(R, malformed)

    expect(warn).toHaveBeenCalledTimes(1)
    expect(useRoomStateStore.getState().rooms[R]).toBe(before)
    expect(realtime.requestSnapshotCalls).toEqual([])
  })

  it('room.host-changed 뒤 1초에 hostVersion 4인 변화분 v53이 오면 requestSnapshot을 부르지 않는다 — #58', async () => {
    vi.useFakeTimers()
    const { realtime } = await startTestbed('U3')
    enter(R)

    realtime.emit(R, hostChanged(JUNHO, 4))
    vi.advanceTimersByTime(1_000)
    realtime.emit(R, viewerCount(53, { hostUserId: 'U2', hostVersion: 4 }))
    vi.advanceTimersByTime(5_000)

    expect(realtime.requestSnapshotCalls).toEqual([])
  })
})

describe('방 상태 — 이름 없는 줄 다시 받기(SD-30)', () => {
  const unnamed = <T extends { nickname: string; nicknameCode: string }>(
    person: T,
  ) => ({ ...person, nickname: null, nicknameCode: null })

  /** 82의 둘째 — 입장 스냅샷에 나(U3)가 없고, 이어 온 v53 `joined`의 내 줄에 이름이 없다(이슈 #38). */
  async function joinWithoutMyName() {
    vi.useFakeTimers()
    const bed = await startTestbed('U3')
    enter(R, snapshotOf(R, { members: [MINWOO, JUNHO, UIHYEON] }))
    bed.realtime.emit(R, viewerCount(53, { joined: [unnamed(YEONGPYO)] }))
    return bed
  }

  it('스냅샷에서 U2·U4 이름이 없으면 4,999ms까지 0회, 5,000ms에 requestSnapshot을 1회 부르고 더 부르지 않는다 — #82', async () => {
    vi.useFakeTimers()
    const { realtime } = await startTestbed('U3')
    enter(
      R,
      snapshotOf(R, {
        members: [MINWOO, YEONGPYO, unnamed(JUNHO), unnamed(UIHYEON)],
      }),
    )

    vi.advanceTimersByTime(4_999)
    expect(realtime.requestSnapshotCalls).toEqual([])
    vi.advanceTimersByTime(1)
    expect(realtime.requestSnapshotCalls).toEqual([R])
    vi.advanceTimersByTime(10_000)
    expect(realtime.requestSnapshotCalls).toEqual([R])
  })

  it('입장 뒤 변화분으로 온 내 줄에 이름이 없으면 5,000ms에 requestSnapshot을 1회 부른다 — #82', async () => {
    const { realtime } = await joinWithoutMyName()

    vi.advanceTimersByTime(4_999)
    expect(realtime.requestSnapshotCalls).toEqual([])
    vi.advanceTimersByTime(1)

    expect(realtime.requestSnapshotCalls).toEqual([R])
  })

  it('다시 받은 스냅샷에도 내 이름이 없으면 다시 걸지 않고, 이어 이름 없는 U5가 오면 5,000ms 뒤 1회 더 부른다 — #83', async () => {
    const { realtime } = await joinWithoutMyName()
    vi.advanceTimersByTime(5_000)

    realtime.emitSnapshot(
      R,
      snapshotOf(R, {
        members: [MINWOO, unnamed(YEONGPYO), JUNHO, UIHYEON],
        memberVersion: 53,
      }),
      'requested',
    )
    vi.advanceTimersByTime(10_000)
    expect(realtime.requestSnapshotCalls).toEqual([R])

    realtime.emit(R, viewerCount(54, { joined: [unnamed(NEWCOMER)] }))
    vi.advanceTimersByTime(5_000)
    expect(realtime.requestSnapshotCalls).toEqual([R, R])
  })

  it('5,000ms 전에 다시 받은 스냅샷이 내 이름을 채우면 부르지 않고 내 줄은 영표다 — #84', async () => {
    const { realtime } = await joinWithoutMyName()
    vi.advanceTimersByTime(1_000)

    realtime.emitSnapshot(
      R,
      snapshotOf(R, {
        members: [MINWOO, YEONGPYO, JUNHO, UIHYEON],
        memberVersion: 53,
      }),
      'requested',
    )
    vi.advanceTimersByTime(4_000)

    expect(realtime.requestSnapshotCalls).toEqual([])
    const me = useRoomStateStore
      .getState()
      .rooms[R]?.members?.find((member) => member.userId === 'U3')
    expect(me).toMatchObject({ nickname: '영표', nicknameCode: '000412' })
  })

  it.each([
    [
      'onRoomGone ended',
      (bed: RoomTestbed) =>
        bed.realtime.emitGone(R, { reason: 'ended', source: 'event' }),
    ],
    ['remove(R)', () => openRooms().remove(R)],
    [
      'onAccountChange',
      async () => {
        await act(() => writeAccount(SIGNED_OUT))
        await act(() => writeAccount(signedIn('U9')))
        await flushMicrotasks()
      },
    ],
    ['stop()', () => runtime.stop?.()],
  ])(
    '5,000ms 전에 %s면 기다리던 다시 받기를 걷어 requestSnapshot을 부르지 않는다 — #85',
    async (_, interrupt) => {
      const bed = await joinWithoutMyName()
      vi.advanceTimersByTime(1_000)
      expect(vi.getTimerCount()).toBe(1)

      await interrupt(bed)
      expect(vi.getTimerCount()).toBe(0)
      vi.advanceTimersByTime(10_000)

      expect(bed.realtime.requestSnapshotCalls).toEqual([])
    },
  )
})

describe('closeRoom — 닫기 순서', () => {
  /** 50의 다섯 단계가 한 번씩, 이 순서로 일어났는가. */
  async function expectCloseOrder(
    reason: 'kicked' | 'ended',
    trigger: (bed: Awaited<ReturnType<typeof startTestbed>>) => void,
  ) {
    const bed = await startTestbed('U3')
    enter(R)
    const stateSubscriber = vi.fn()
    const closedSubscriber = vi.fn()
    subscribeRoomState(R, stateSubscriber)
    onRoomClosed(R, closedSubscriber)

    trigger(bed)

    expect(getRoomState(R)?.[reason]).toBe(true)
    expect(stateSubscriber).toHaveBeenCalledTimes(1)
    expect(closedSubscriber).toHaveBeenCalledTimes(1)
    expect(closedSubscriber).toHaveBeenCalledWith(reason)
    expect(bed.playerSend).toHaveBeenCalledTimes(1)
    expect(bed.playerSend).toHaveBeenCalledWith(R, DETACH)
    expect(bed.forgets).toHaveBeenCalledTimes(1)
    expect(bed.forgets).toHaveBeenCalledWith(R)
    expect(bed.marks).toHaveBeenCalledTimes(1)
    expect(bed.marks).toHaveBeenCalledWith(R, reason)
    const order = [
      stateSubscriber,
      closedSubscriber,
      bed.playerSend,
      bed.forgets,
      bed.marks,
    ].map((mock) => mock.mock.invocationCallOrder[0] ?? 0)
    expect(order).toEqual([...order].sort((a, b) => a - b))
    return bed
  }

  it('보이는 R에 onRoomGone kicked·event면 상태 → 닫힘 구독자 → 떼기 → 짝 지우기 → markClosed 순서다 — #50', async () => {
    await expectCloseOrder('kicked', ({ realtime }) =>
      realtime.emitGone(R, { reason: 'kicked', source: 'event' }),
    )
  })

  it.each(['subscribe', 'rejoin'] as const)(
    '강퇴 출처 %s도 50과 같다 — #51',
    async (source) => {
      await expectCloseOrder('kicked', ({ realtime }) =>
        realtime.emitGone(R, { reason: 'kicked', source }),
      )
    },
  )

  it('보이는 R이 onRoomGone ended·event로 닫혀도 50과 같은 순서이고 사유는 ended다 — #57', async () => {
    await expectCloseOrder('ended', ({ realtime }) =>
      realtime.emitGone(R, { reason: 'ended', source: 'event' }),
    )
  })

  it('onMessage로 you-were-kicked·나에 대한 member-kicked·room.ended만 오면 닫지 않는다(room.ended는 사유만 남긴다) — #52', async () => {
    const bed = await startTestbed('U3')
    enter(R)
    const before = getRoomState(R)

    bed.realtime.emit(R, youWereKicked())
    bed.realtime.emit(R, memberKicked('U3'))
    bed.realtime.emit(R, roomEnded())

    expect(getRoomState(R)).toEqual({
      ...before,
      endReason: 'EPISODE_COMPLETED',
    })
    expect(bed.playerSend).not.toHaveBeenCalled()
    expect(bed.forgets).not.toHaveBeenCalled()
    expect(membersOf(R).ids).toContain('U3')
  })

  it('onRoomGone이 두 번 와도 50의 효과는 한 번씩이다 — #52', async () => {
    const bed = await startTestbed('U3')
    enter(R)
    const closedSubscriber = vi.fn()
    onRoomClosed(R, closedSubscriber)

    bed.realtime.emitGone(R, { reason: 'kicked', source: 'event' })
    bed.realtime.emitGone(R, { reason: 'kicked', source: 'subscribe' })

    expect(closedSubscriber).toHaveBeenCalledTimes(1)
    expect(bed.playerSend).toHaveBeenCalledTimes(1)
    expect(bed.forgets).toHaveBeenCalledTimes(1)
    expect(bed.marks).toHaveBeenCalledTimes(1)
  })

  it.each([
    ['setSnapshot의 status ENDED', 'snapshot'],
    ['onRoomGone ended·refetch', 'refetch'],
    ['onRoomGone ended·subscribe', 'subscribe'],
  ] as const)('%s면 종료로 닫는다 — #59', async (_label, how) => {
    const bed = await startTestbed('U3')
    enter(R)

    if (how === 'snapshot') {
      openRooms().setSnapshot(
        R,
        snapshotOf(R, {
          status: 'ENDED',
          members: null,
          memberVersion: null,
          endedAt: '2026-10-01T13:00:00Z',
        }),
      )
    } else {
      bed.realtime.emitGone(R, { reason: 'ended', source: how })
    }

    expect(getRoomState(R)).toMatchObject({ ended: true, kicked: false })
    expect(bed.marks).toHaveBeenCalledWith(R, 'ended')
    expect(bed.playerSend).toHaveBeenCalledWith(R, DETACH)
    expect(bed.forgets).toHaveBeenCalledWith(R)
  })

  it('강퇴로 닫힌 R의 변화분·방장 알림은 버리고 requestSnapshot을 부르지 않는다 — #62', async () => {
    vi.useFakeTimers()
    const bed = await startTestbed('U3')
    enter(R)
    bed.realtime.emitGone(R, { reason: 'kicked', source: 'event' })
    const before = useRoomStateStore.getState().rooms[R]

    bed.realtime.emit(R, viewerCount(53, { left: ['U2'] }))
    bed.realtime.emit(R, viewerCount(60))
    bed.realtime.emit(R, hostChanged(JUNHO, 4))
    vi.advanceTimersByTime(5_000)

    expect(useRoomStateStore.getState().rooms[R]).toBe(before)
    expect(bed.realtime.requestSnapshotCalls).toEqual([])
  })

  it('강퇴·종료로 닫아도 넷플릭스 탭을 닫지 않는다 — #55', async () => {
    const removeTab = vi.spyOn(fakeBrowser.tabs, 'remove')
    const bed = await startTestbed('U3')
    enter(S)
    enter(R)

    bed.realtime.emitGone(R, { reason: 'kicked', source: 'event' })
    bed.realtime.emitGone(S, { reason: 'ended', source: 'event' })

    expect(removeTab).not.toHaveBeenCalled()
  })

  it('스냅샷 전 show만 한 R을 closeRoom kicked로 닫으면 kicked·connection만 채운 상태로 50의 순서를 탄다 — #66', async () => {
    const bed = await startTestbed('U3')
    bed.realtime.setRoomConnection(R, 'subscribing')
    openRooms().show(R)
    const closedSubscriber = vi.fn()
    onRoomClosed(R, closedSubscriber)

    closeRoom(R, 'kicked')

    expect(getRoomState(R)).toEqual({
      roomId: R,
      hostUserId: null,
      hostVersion: 0,
      hostDisplay: null,
      amHost: false,
      ended: false,
      kicked: true,
      startEpisodeId: null,
      connection: 'subscribing',
      hostOnline: true,
      hostAwaySince: null,
      closingAt: null,
      endReason: null,
    })
    const order = [
      closedSubscriber,
      bed.playerSend,
      bed.forgets,
      bed.marks,
    ].map((mock) => mock.mock.invocationCallOrder[0] ?? 0)
    expect(order.every((value) => value > 0)).toBe(true)
    expect(order).toEqual([...order].sort((a, b) => a - b))
    expect(bed.marks).toHaveBeenCalledWith(R, 'kicked')
    expect(openRooms().rooms[0]).toMatchObject({ roomId: R, closed: 'kicked' })
  })

  it('스냅샷 전 show만 한 R을 closeRoom ended로 닫으면 1~4단계 뒤 remove하고 markClosed는 없다 — #67', async () => {
    const bed = await startTestbed('U3')
    openRooms().show(R)
    const stateSubscriber = vi.fn()
    subscribeRoomState(R, stateSubscriber)

    closeRoom(R, 'ended')

    expect(stateSubscriber).toHaveBeenCalledWith(
      expect.objectContaining({ roomId: R, ended: true }),
    )
    expect(bed.playerSend).toHaveBeenCalledTimes(1)
    expect(bed.forgets).toHaveBeenCalledTimes(1)
    expect(bed.removes).toHaveBeenCalledTimes(1)
    expect(bed.removes).toHaveBeenCalledWith(R)
    expect(bed.marks).not.toHaveBeenCalled()
  })

  it('closeRoom kicked 뒤 onRoomGone ended가 와도 효과는 한 번씩이고 kicked 그대로다 — #68', async () => {
    const bed = await startTestbed('U3')
    enter(R)
    const closedSubscriber = vi.fn()
    onRoomClosed(R, closedSubscriber)

    closeRoom(R, 'kicked')
    bed.realtime.emitGone(R, { reason: 'ended', source: 'event' })

    expect(getRoomState(R)).toMatchObject({ kicked: true, ended: false })
    expect(closedSubscriber).toHaveBeenCalledTimes(1)
    expect(closedSubscriber).toHaveBeenCalledWith('kicked')
    expect(bed.playerSend).toHaveBeenCalledTimes(1)
    expect(bed.forgets).toHaveBeenCalledTimes(1)
    expect(bed.marks).toHaveBeenCalledTimes(1)
  })

  it('목록 A~E에 show F로 E가 밀려나면 E만 떼고 짝을 지우며 닫힘·안내는 없다 — #69', async () => {
    const bed = await startTestbed('U3')
    for (const roomId of ['E', 'D', 'C', 'B', 'A']) {
      enter(roomId, snapshotOf(roomId))
    }
    const closedOfE = vi.fn()
    onRoomClosed('E', closedOfE)
    expect(openRooms().rooms.map((room) => room.roomId)).toEqual([
      'A',
      'B',
      'C',
      'D',
      'E',
    ])

    openRooms().show('F')

    expect(bed.playerSend).toHaveBeenCalledTimes(1)
    expect(bed.playerSend).toHaveBeenCalledWith('E', DETACH)
    expect(bed.forgets).toHaveBeenCalledTimes(1)
    expect(bed.forgets).toHaveBeenCalledWith('E')
    expect(getRoomState('E')).toBeNull()
    expect(closedOfE).not.toHaveBeenCalled()
    expect(bed.marks).not.toHaveBeenCalled()
  })
})
