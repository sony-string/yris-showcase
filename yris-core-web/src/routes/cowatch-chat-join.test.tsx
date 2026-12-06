import { beforeAll, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import {
  getMockCowatchRooms,
  MOCK_ROOM_R1_ID,
  MOCK_ROOM_R2_ID,
} from '@/mocks/cowatch-rooms'
import { toMockSnapshot } from '@/mocks/cowatch-catalog'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { givenReadyExtension, setUserAgentData } from '@/test/fake-extension'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 확장을 쓸 수 없는 환경의 방 들어가기(SPEC-FDH-344-chat-web §4 케이스 1·2) — 방 모달의 「채팅으로 참여」와 안내
 * 상자, 로비의 PC 안내 띠. 띠의 「md 이상에서만」은 CSS라 여기서는 그리는지만 본다.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

/** 아직 참여하지 않은 사람의 방 모달을 연다. */
async function openRoomModal(roomId: string) {
  const room = getMockCowatchRooms().find(
    (candidate) => candidate.roomId === roomId,
  )
  if (room === undefined) throw new Error(`목에 방 ${roomId}가 없다`)
  server.use(
    http.get(`*/v1/rooms/${roomId}`, () =>
      HttpResponse.json(toMockSnapshot(room, { isMember: false })),
    ),
  )
  setMockSignedIn(true)
  await renderApp({ initialPath: `/cowatch/rooms/${roomId}` })
  return screen.findByRole('dialog')
}

describe('방 모달', () => {
  // 케이스 1
  it.each([
    ['공개방', MOCK_ROOM_R1_ID],
    ['비번방', MOCK_ROOM_R2_ID],
  ])(
    '휴대폰에서 %s 모달은 주 버튼이 「채팅으로 참여」이고 「모바일에서는 채팅으로 참여해요」 상자를 보인다',
    async (_label, roomId) => {
      setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
      const dialog = await openRoomModal(roomId)

      expect(
        await within(dialog).findByRole('button', {
          name: ko['cowatch.room.chatJoin'],
        }),
      ).toBeVisible()
      expect(
        within(dialog).getByText(
          ko['cowatch.roomModal.chatNotice.mobileTitle'],
        ),
      ).toBeVisible()
      expect(
        within(dialog).getByText(
          ko['cowatch.roomModal.chatNotice.mobileBody_NETFLIX'],
        ),
      ).toBeVisible()
      expect(
        within(dialog).queryByText(ko['cowatch.roomModal.joinHint_NETFLIX']),
      ).not.toBeInTheDocument()
    },
  )

  // 케이스 1
  it.each([
    ['공개방', MOCK_ROOM_R1_ID],
    ['비번방', MOCK_ROOM_R2_ID],
  ])(
    '마우스를 쓰는 다른 브라우저에서 %s 모달은 주 버튼이 「채팅으로 참여」이고 「이 브라우저에서는 채팅으로 참여해요」 상자를 보인다',
    async (_label, roomId) => {
      const dialog = await openRoomModal(roomId)

      expect(
        await within(dialog).findByRole('button', {
          name: ko['cowatch.room.chatJoin'],
        }),
      ).toBeVisible()
      expect(
        within(dialog).getByText(ko['cowatch.roomModal.chatNotice.otherTitle']),
      ).toBeVisible()
      expect(
        within(dialog).getByText(
          ko['cowatch.roomModal.chatNotice.otherBody_NETFLIX'],
        ),
      ).toBeVisible()
    },
  )

  // 케이스 1
  it('PC 크롬에서 공개방 모달은 「참여하기」와 안내 줄을 그대로 보인다', async () => {
    setUserAgentData()
    givenReadyExtension()
    const dialog = await openRoomModal(MOCK_ROOM_R1_ID)

    expect(
      await within(dialog).findByRole('button', {
        name: ko['cowatch.room.join'],
      }),
    ).toBeVisible()
    expect(
      within(dialog).getByText(ko['cowatch.roomModal.joinHint_NETFLIX']),
    ).toBeVisible()
    expect(
      within(dialog).queryByText(ko['cowatch.roomModal.chatNotice.otherTitle']),
    ).not.toBeInTheDocument()
  })

  // 케이스 1
  it('PC 크롬에서 비번방 모달은 「참여하기」이고 채팅 참여 상자가 없다', async () => {
    setUserAgentData()
    givenReadyExtension()
    const dialog = await openRoomModal(MOCK_ROOM_R2_ID)

    expect(
      await within(dialog).findByRole('button', {
        name: ko['cowatch.room.join'],
      }),
    ).toBeVisible()
    expect(
      within(dialog).queryByText(ko['cowatch.roomModal.chatNotice.otherTitle']),
    ).not.toBeInTheDocument()
  })
})

describe('로비 PC 안내 띠', () => {
  // 케이스 2
  it('확장을 쓸 수 없는 브라우저면 「이 브라우저에서는 채팅으로 참여할 수 있어요…」 띠를 두고 설명 줄은 그리지 않는다', async () => {
    await renderApp({ initialPath: '/cowatch' })

    expect(
      await screen.findByText(ko['cowatch.lobby.otherBrowserNotice']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.lobby.description']),
    ).not.toBeInTheDocument()
  })

  // 케이스 2
  it('PC 크롬이면 띠가 없고 설명 줄이 있다', async () => {
    setUserAgentData()
    await renderApp({ initialPath: '/cowatch' })

    expect(
      await screen.findByText(ko['cowatch.lobby.description']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.lobby.otherBrowserNotice']),
    ).not.toBeInTheDocument()
  })
})
