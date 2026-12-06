import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MOCK_GUEST, setMockGuestCookie } from '@/mocks/guest'
import {
  chatSnapshot,
  connectChat,
  envelope,
  HOST,
  openChat,
  OTHER,
  push,
  ROOM,
} from '@/test/cowatch/chat-screen'
import { setMatchingMediaQueries } from '@/test/match-media'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { preloadCowatchRoutes } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 웹 채팅 화면의 「방 링크 복사」 — ⋯ 방 메뉴 맨 위 항목이 그 방의 공유 링크를 클립보드에 넣고 결과를 3초 보인다
 * (확장 채팅 머리줄과 같은 문구). 클립보드는 `userEvent.setup()`이 까는 대역이다.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  vi.restoreAllMocks()
})

const ROOM_LINK = `http://localhost:5173/cowatch/rooms/${ROOM}`

/** ⋯ 방 메뉴를 연다 — 입력 줄 왼쪽의 버튼이다(PC·휴대폰·띄운 창 모두 같다). */
async function openRoomMenu(user: ReturnType<typeof userEvent.setup>) {
  await user.click(
    await screen.findByRole('button', { name: ko['panel.room.menu'] }),
  )
  return screen.getByRole('dialog', { name: ko['panel.room.menu'] })
}

describe('채팅 화면 — 방 링크 복사', () => {
  it('⋯ 방 메뉴 맨 위의 방 링크 복사를 누르면 메뉴가 닫히고 클립보드에 그 방 링크가 들어가며, 방 링크를 복사했어요를 3초 동안 보인다', async () => {
    const user = userEvent.setup()
    await openChat()
    const menu = await openRoomMenu(user)
    const first = within(menu).getAllByRole('button')[0]

    expect(first).toHaveTextContent(ko['panel.chat.shareLink.copy'])
    await user.click(first as HTMLElement)

    expect(
      screen.queryByRole('dialog', { name: ko['panel.room.menu'] }),
    ).not.toBeInTheDocument()
    expect(await navigator.clipboard.readText()).toBe(ROOM_LINK)
    const notice = await screen.findByRole('status', {
      name: (_, element) =>
        element.textContent === ko['panel.chat.shareLink.copied'],
    })
    expect(
      screen.getByRole('button', { name: ko['panel.room.menu'] }),
    ).toHaveFocus()

    await new Promise((resolve) => setTimeout(resolve, 2_500))
    expect(notice).toBeInTheDocument()
    await waitFor(() => expect(notice).not.toBeInTheDocument(), {
      timeout: 1_500,
    })
  })

  it('비번방이면 방 링크를 복사했어요 아래에 비밀번호는 따로 알려 주세요를 더한다', async () => {
    const user = userEvent.setup()
    await openChat({ snapshot: chatSnapshot({ visibility: 'PRIVATE' }) })
    const menu = await openRoomMenu(user)

    await user.click(
      within(menu).getByRole('button', {
        name: ko['panel.chat.shareLink.copy'],
      }),
    )

    expect(
      await screen.findByText(ko['panel.chat.shareLink.copied']),
    ).toBeInTheDocument()
    expect(
      screen.getByText(ko['panel.chat.shareLink.password']),
    ).toBeInTheDocument()
  })

  it('공개방의 안내에는 비밀번호 줄이 없다', async () => {
    const user = userEvent.setup()
    await openChat()
    const menu = await openRoomMenu(user)

    await user.click(
      within(menu).getByRole('button', {
        name: ko['panel.chat.shareLink.copy'],
      }),
    )

    expect(
      await screen.findByText(ko['panel.chat.shareLink.copied']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['panel.chat.shareLink.password']),
    ).not.toBeInTheDocument()
  })

  it('클립보드에 쓰지 못하면 복사하지 못했어요를 보인다', async () => {
    const user = userEvent.setup()
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(
      new DOMException('거절', 'NotAllowedError'),
    )
    await openChat()
    const menu = await openRoomMenu(user)

    await user.click(
      within(menu).getByRole('button', {
        name: ko['panel.chat.shareLink.copy'],
      }),
    )

    expect(
      await screen.findByText(ko['panel.chat.shareLink.failed']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['panel.chat.shareLink.copied']),
    ).not.toBeInTheDocument()
  })

  it('끝난 방의 ⋯ 방 메뉴에는 방 링크 복사가 없다', async () => {
    const user = userEvent.setup()
    await openChat()
    const socket = await connectChat()
    push(socket, 'room', envelope('room.ended', 'e1', { reason: 'HOST_ENDED' }))
    await screen.findByText(ko['panel.ended.title'])

    const menu = await openRoomMenu(user)

    expect(
      within(menu).queryByRole('button', {
        name: ko['panel.chat.shareLink.copy'],
      }),
    ).not.toBeInTheDocument()
  })

  it('휴대폰 배치의 ⋯ 방 메뉴에서도 방 링크를 복사하고 안내를 보인다', async () => {
    const user = userEvent.setup()
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    await openChat()
    const menu = await openRoomMenu(user)

    await user.click(
      within(menu).getByRole('button', {
        name: ko['panel.chat.shareLink.copy'],
      }),
    )

    expect(await navigator.clipboard.readText()).toBe(ROOM_LINK)
    expect(
      await screen.findByText(ko['panel.chat.shareLink.copied']),
    ).toBeInTheDocument()
  })

  it('비회원도 방 링크를 복사할 수 있다', async () => {
    const user = userEvent.setup()
    setMockGuestCookie(true)
    await openChat({
      signedIn: false,
      snapshot: chatSnapshot({
        me: { userId: MOCK_GUEST.userId, isHost: false },
        members: [
          HOST,
          OTHER,
          {
            userId: MOCK_GUEST.userId,
            nickname: MOCK_GUEST.nickname,
            nicknameCode: MOCK_GUEST.nicknameCode,
          },
        ],
      }),
    })
    const menu = await openRoomMenu(user)

    await user.click(
      within(menu).getByRole('button', {
        name: ko['panel.chat.shareLink.copy'],
      }),
    )

    expect(await navigator.clipboard.readText()).toBe(ROOM_LINK)
  })
})
