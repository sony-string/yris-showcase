import { describe, expect, it } from 'vitest'
import {
  parseHandoffTarget,
  unsupportedRouteFor,
} from '@/lib/cowatch-handoff-target'

const ROOM_ID = 'r_00000000000070008000000000000101'

describe('parseHandoffTarget', () => {
  it('방 ID 형식이 맞으면 방 대상이다', () => {
    expect(parseHandoffTarget({ room: ROOM_ID })).toStrictEqual({
      kind: 'room',
      roomId: ROOM_ID,
    })
  })

  // #2
  it('방 ID 형식이 틀리면 대상 없음이다', () => {
    expect(parseHandoffTarget({ room: 'abc' })).toStrictEqual({ kind: 'none' })
  })

  // #3
  it('인자가 없으면 대상 없음이다', () => {
    expect(parseHandoffTarget({})).toStrictEqual({ kind: 'none' })
  })

  // #4
  it('방과 만들기가 함께 있으면 방 대상이다', () => {
    expect(parseHandoffTarget({ room: ROOM_ID, create: 1 })).toStrictEqual({
      kind: 'room',
      roomId: ROOM_ID,
    })
  })

  it('방 ID 형식이 틀리고 create=1이면 만들던 방 대상이다', () => {
    expect(parseHandoffTarget({ room: 'abc', create: 1 })).toStrictEqual({
      kind: 'creating',
    })
  })
})

describe('unsupportedRouteFor', () => {
  it('대상마다 같은 대상을 실은 PC 크롬 계열 아님 주소를 만든다', () => {
    expect(
      unsupportedRouteFor({ kind: 'room', roomId: ROOM_ID }),
    ).toStrictEqual({ to: '/cowatch/unsupported', search: { room: ROOM_ID } })
    expect(unsupportedRouteFor({ kind: 'creating' })).toStrictEqual({
      to: '/cowatch/unsupported',
      search: { create: 1 },
    })
    expect(unsupportedRouteFor({ kind: 'none' })).toStrictEqual({
      to: '/cowatch/unsupported',
      search: {},
    })
  })
})
