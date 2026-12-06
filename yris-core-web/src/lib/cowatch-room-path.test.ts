import { describe, expect, it } from 'vitest'
import { cowatchRoomLoginTarget } from './cowatch-room-path'

const ROOM = 'r_00000000000070008000000000000101'

describe('cowatchRoomLoginTarget', () => {
  it('방 모달과 채팅 화면 주소면 그 방과 같은 주소로 돌아온다', () => {
    expect(
      cowatchRoomLoginTarget(`/cowatch/rooms/${ROOM}`, undefined),
    ).toStrictEqual({ roomId: ROOM, returnTo: `/cowatch/rooms/${ROOM}` })
    expect(
      cowatchRoomLoginTarget(`/cowatch/rooms/${ROOM}/chat`, undefined),
    ).toStrictEqual({ roomId: ROOM, returnTo: `/cowatch/rooms/${ROOM}/chat` })
  })

  it('채팅으로만 참여하는 표시는 돌아올 주소에 잇는다', () => {
    expect(
      cowatchRoomLoginTarget(`/cowatch/rooms/${ROOM}/chat`, 1)?.returnTo,
    ).toBe(`/cowatch/rooms/${ROOM}/chat?chatOnly=1`)
  })

  it.each(['/', '/cowatch', '/cowatch/install', `/cowatch/rooms/${ROOM}/x`])(
    '%s는 방 주소가 아니다',
    (pathname) => {
      expect(cowatchRoomLoginTarget(pathname, undefined)).toBeNull()
    },
  )
})
