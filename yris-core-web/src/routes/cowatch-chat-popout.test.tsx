import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { act, cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MOCK_GUEST, setMockGuestCookie } from '@/mocks/guest'
import { server } from '@/mocks/server'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import {
  chatSnapshot,
  connectChat,
  envelope,
  freezeClock,
  HOST,
  openChat,
  OTHER,
  push,
  restMessage,
  ROOM,
} from '@/test/cowatch/chat-screen'
import {
  createFakePopup,
  removeFakePopups,
  type FakePopup,
} from '@/test/cowatch/fake-popup'
import { fakeSockets } from '@/test/cowatch/fake-sockets'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadCowatchRoutes } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * PC 채팅 화면의 채팅 띄우기(SPEC-FDH-344-popout §4 케이스 1~9). jsdom에 없는 `documentPictureInPicture`·
 * `window.open`은 가짜로 두고, 띄운 창은 테스트 문서에 붙인 iframe의 창이다(`fake-popup.ts`).
 */

const ROOM_TITLE = '진격의 거인 2기 같이 봐요'

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  cleanup()
  removeFakePopups()
  delete window.documentPictureInPicture
  server.events.removeAllListeners('request:start')
  vi.restoreAllMocks()
})

const log = () => screen.getByRole('log', { name: ko['panel.chat.list'] })
const popoutButton = (name: string) => screen.getByRole('button', { name })

/** PiP를 쓸 수 있는 브라우저 — `requestWindow`가 가짜 창을 준다. */
function givenPip(popup: FakePopup) {
  const requestWindow = vi.fn(async () => popup.window)
  window.documentPictureInPicture = { requestWindow }
  return requestWindow
}

async function openConnected(options: Parameters<typeof openChat>[0] = {}) {
  const app = await openChat(options)
  const socket = await connectChat()
  await screen.findByRole('timer')
  return { ...app, socket }
}

/** PiP로 띄우고 그 창에 채팅 목록이 설 때까지 기다린다. */
async function popOutToPip(user: ReturnType<typeof userEvent.setup>) {
  await user.click(popoutButton(ko['cowatch.chat.popout.pip']))
}

function inPopup(popup: FakePopup) {
  return within(popup.window.document.body)
}

describe('띄우기 카드', () => {
  // 케이스 1
  it.each([
    [
      'PiP가 있으면 「PiP로 띄우기」·「새 창으로 띄우기」를',
      true,
      [ko['cowatch.chat.popout.pip'], ko['cowatch.chat.popout.window']],
    ],
    [
      'PiP가 없으면 「새 창으로 띄우기」만',
      false,
      [ko['cowatch.chat.popout.window']],
    ],
  ])('PC 배치에 %s 둔다', async (_label, hasPip, buttons) => {
    if (hasPip) givenPip(createFakePopup())
    await openConnected()

    const card = screen.getByRole('region', {
      name: ko['cowatch.chat.popout.title'],
    })
    expect(
      within(card).getByText(ko['cowatch.chat.popout.body_NETFLIX']),
    ).toBeVisible()
    expect(
      within(card)
        .getAllByRole('button')
        .map((button) => button.textContent),
    ).toStrictEqual(buttons)
  })

  // 케이스 1
  it('휴대폰 배치에는 띄우기 카드가 없다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    await openConnected()

    expect(
      screen.queryByRole('region', { name: ko['cowatch.chat.popout.title'] }),
    ).not.toBeInTheDocument()
  })
})

describe('띄우기', () => {
  // 케이스 2
  it('「PiP로 띄우기」를 누르면 PiP 창을 360×568로 한 번 열고, 스타일시트·lang·data-theme을 옮겨 채팅 목록과 접힌 카드를 그리며, 원래 탭은 안내를 보이고 새 연결·요청이 없다', async () => {
    const user = userEvent.setup()
    freezeClock()
    const probe = document.createElement('style')
    probe.textContent = '.popout-probe { color: rgb(1, 2, 3); }'
    document.head.append(probe)
    const popup = createFakePopup()
    const requestWindow = givenPip(popup)
    await openConnected()
    const sockets = fakeSockets().length
    const requests: string[] = []
    server.events.on('request:start', ({ request }) => {
      requests.push(`${request.method} ${request.url}`)
    })

    await popOutToPip(user)

    expect(requestWindow).toHaveBeenCalledTimes(1)
    expect(requestWindow).toHaveBeenCalledWith({ width: 360, height: 568 })
    const doc = popup.window.document
    expect(doc.head.innerHTML).toContain('.popout-probe')
    expect(doc.documentElement.lang).toBe(document.documentElement.lang)
    expect(doc.documentElement.dataset.theme).toBe('light')
    expect(
      await inPopup(popup).findByRole('log', { name: ko['panel.chat.list'] }),
    ).toBeInTheDocument()
    const card = inPopup(popup).getByRole('region', {
      name: ko['cowatch.chat.card.label'],
    })
    expect(within(card).queryByRole('timer')).not.toBeInTheDocument()
    expect(within(card).getByText('12:14')).toBeInTheDocument()
    expect(screen.getByText(ko['cowatch.chat.popout.inPipTitle'])).toBeVisible()
    expect(screen.getByText(ko['cowatch.chat.popout.inPipBody'])).toBeVisible()
    expect(popoutButton(ko['cowatch.chat.popout.restore'])).toBeVisible()
    expect(screen.queryByRole('log')).not.toBeInTheDocument()
    expect(fakeSockets()).toHaveLength(sockets)
    expect(requests).toStrictEqual([])
    probe.remove()
  })

  // 케이스 3
  it('「새 창으로 띄우기」를 누르면 새 창을 368×820으로 한 번 열고 큰 카드를 그리며, 창 제목은 방 제목이고 원래 탭은 「채팅을 새 창에서 보고 있어요」다', async () => {
    const user = userEvent.setup()
    const popup = createFakePopup()
    const open = vi.spyOn(window, 'open').mockReturnValue(popup.window)
    await openConnected()

    await user.click(popoutButton(ko['cowatch.chat.popout.window']))

    expect(open).toHaveBeenCalledTimes(1)
    expect(open).toHaveBeenCalledWith(
      '',
      '_blank',
      'popup,width=368,height=820',
    )
    const card = await inPopup(popup).findByRole('region', {
      name: ko['cowatch.chat.card.label'],
    })
    expect(within(card).getByRole('timer')).toBeInTheDocument()
    expect(popup.window.document.title).toBe(ROOM_TITLE)
    expect(
      screen.getByText(ko['cowatch.chat.popout.inWindowTitle']),
    ).toBeVisible()
    expect(
      screen.getByText(ko['cowatch.chat.popout.inWindowBody']),
    ).toBeVisible()
  })

  // 케이스 14
  it('「새 창으로 띄우기」를 누르면 쿼크 모드인 빈 새 창 문서를 표준 모드로 다시 쓰고 그 문서에 채팅 화면을 그린다', async () => {
    const user = userEvent.setup()
    const popup = createFakePopup()
    // `window.open('')`이 준 빈 문서처럼 doctype이 없다.
    expect(popup.window.document.compatMode).toBe('BackCompat')
    vi.spyOn(window, 'open').mockReturnValue(popup.window)
    await openConnected()

    await user.click(popoutButton(ko['cowatch.chat.popout.window']))

    expect(
      await inPopup(popup).findByRole('textbox', {
        name: ko['panel.chat.placeholder'],
      }),
    ).toBeInTheDocument()
    expect(popup.window.document.compatMode).toBe('CSS1Compat')
  })

  // 케이스 4
  it('PiP로 띄운 동안 띄우기 카드의 두 버튼이 꺼진다', async () => {
    const user = userEvent.setup()
    givenPip(createFakePopup())
    await openConnected()

    await popOutToPip(user)

    expect(popoutButton(ko['cowatch.chat.popout.pip'])).toBeDisabled()
    expect(popoutButton(ko['cowatch.chat.popout.window'])).toBeDisabled()
  })

  // 케이스 9
  it.each([
    [
      'PiP 창 열기가 거절되면',
      ko['cowatch.chat.popout.pip'],
      () => {
        window.documentPictureInPicture = {
          requestWindow: vi.fn(async () => {
            throw new DOMException('막힘', 'NotAllowedError')
          }),
        }
      },
    ],
    [
      '새 창이 팝업 차단으로 열리지 않으면',
      ko['cowatch.chat.popout.window'],
      () => {
        vi.spyOn(window, 'open').mockReturnValue(null)
      },
    ],
  ])(
    '%s 원래 탭에 채팅이 그대로이고 안내가 없다',
    async (_label, button, arrange) => {
      const user = userEvent.setup()
      arrange()
      await openConnected()

      await user.click(popoutButton(button))

      expect(log()).toBeVisible()
      expect(
        screen.queryByRole('button', {
          name: ko['cowatch.chat.popout.restore'],
        }),
      ).not.toBeInTheDocument()
      expect(popoutButton(button)).toBeEnabled()
    },
  )
})

describe('돌려놓기 · 닫힘', () => {
  // 케이스 5
  it('「이 탭으로 돌려놓기」를 누르면 띄운 창을 닫고, 닫힌 뒤 원래 탭에 메시지·보내는 중인 줄이 그대로인 채팅을 다시 그린다', async () => {
    const user = userEvent.setup()
    const popup = createFakePopup()
    givenPip(popup)
    const { socket } = await openConnected({
      messages: { messages: [restMessage(1, OTHER, '먼저 온 메시지')] },
    })
    await within(log()).findByText('먼저 온 메시지')
    await user.type(
      screen.getByRole('textbox', { name: ko['panel.chat.placeholder'] }),
      '띄우기 전에 보낸 말{Enter}',
    )
    expect(socket.commands('SEND')).toHaveLength(1)
    await popOutToPip(user)
    await inPopup(popup).findByRole('log')

    await user.click(popoutButton(ko['cowatch.chat.popout.restore']))
    expect(popup.close).toHaveBeenCalledTimes(1)
    popup.hide()

    expect(within(log()).getByText('먼저 온 메시지')).toBeVisible()
    expect(within(log()).getByText('띄우기 전에 보낸 말')).toBeVisible()
    expect(
      screen.queryByText(ko['cowatch.chat.popout.inPipTitle']),
    ).not.toBeInTheDocument()
    expect(popup.close).toHaveBeenCalledTimes(1)
  })

  // 케이스 5
  it('띄운 창이 열린 채 pagehide가 오면(새로고침) 원래 탭에 채팅을 다시 그리고 그 창을 닫는다', async () => {
    const user = userEvent.setup()
    const popup = createFakePopup()
    givenPip(popup)
    await openConnected()
    await popOutToPip(user)
    await inPopup(popup).findByRole('log')

    popup.hide()

    expect(log()).toBeVisible()
    expect(popup.close).toHaveBeenCalledTimes(1)
  })
  // 띄운 창 한 곳에만 그린다(SPEC-FDH-344-popout §2).
  it('띄운 동안 입력 방식이 터치로 바뀌어도 원래 탭은 안내만 두고, 돌려놓으면 휴대폰 배치로 그린다', async () => {
    const user = userEvent.setup()
    const popup = createFakePopup()
    vi.spyOn(window, 'open').mockReturnValue(popup.window)
    await openConnected()
    await user.click(popoutButton(ko['cowatch.chat.popout.window']))
    await inPopup(popup).findByRole('log', { name: ko['panel.chat.list'] })

    act(() => setMatchingMediaQueries([PHONE_LAYOUT_QUERY]))

    expect(
      screen.getByText(ko['cowatch.chat.popout.inWindowTitle']),
    ).toBeVisible()
    expect(screen.queryByRole('log')).not.toBeInTheDocument()

    await user.click(popoutButton(ko['cowatch.chat.popout.restore']))
    popup.hide()
    expect(log()).toBeVisible()
    expect(
      screen.queryByRole('button', { name: ko['cowatch.chat.popout.window'] }),
    ).not.toBeInTheDocument()
  })
})

describe('원래 탭을 떠남', () => {
  // 케이스 6
  it('로비 링크로 채팅 화면을 떠나면 띄운 창을 닫는다', async () => {
    const user = userEvent.setup()
    const popup = createFakePopup()
    givenPip(popup)
    const { router } = await openConnected()
    await popOutToPip(user)

    await user.click(screen.getByRole('link', { name: ko['panel.toLobby'] }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(popup.close).toHaveBeenCalled()
  })

  // 케이스 6
  it('원래 탭이 닫히거나 새로 고쳐지면(pagehide) 띄운 창을 닫는다', async () => {
    const user = userEvent.setup()
    const popup = createFakePopup()
    givenPip(popup)
    await openConnected()
    await popOutToPip(user)

    act(() => {
      window.dispatchEvent(new Event('pagehide'))
    })

    expect(popup.close).toHaveBeenCalledTimes(1)
  })

  // 케이스 6
  it('띄운 창의 강퇴 안내에서 「같이보기 목록으로」를 누르면 원래 탭이 로비로 가고 띄운 창이 닫힌다', async () => {
    const popup = createFakePopup()
    givenPip(popup)
    const { router, socket } = await openConnected()
    await popOutToPip(userEvent.setup())
    push(socket, '/user/queue/room', envelope('you-were-kicked', 'e1'))

    const inside = userEvent.setup({ document: popup.window.document })
    await inside.click(
      await inPopup(popup).findByRole('link', { name: ko['panel.toLobby'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(popup.close).toHaveBeenCalled()
  })
})

describe('띄운 창의 화면', () => {
  // 케이스 7
  it('띄운 창 안에서 「•••」 메뉴가 바깥 누름·Esc로 닫히고, 「신고」 모달·다크 모드·시청자 목록이 그 창에서 동작한다', async () => {
    const popup = createFakePopup()
    givenPip(popup)
    await openConnected({
      messages: { messages: [restMessage(1, OTHER, '오프닝 좋다')] },
    })
    await popOutToPip(userEvent.setup())
    const doc = popup.window.document
    const user = userEvent.setup({ document: doc })
    const inside = inPopup(popup)
    const chat = await inside.findByRole('log')
    await within(chat).findByText('오프닝 좋다')

    await user.click(
      within(chat).getByRole('button', { name: ko['panel.chat.more'] }),
    )
    expect(inside.getByRole('menu')).toBeInTheDocument()
    await user.click(chat)
    expect(inside.queryByRole('menu')).not.toBeInTheDocument()

    await user.click(
      within(chat).getByRole('button', { name: ko['panel.chat.more'] }),
    )
    await user.keyboard('{Escape}')
    expect(inside.queryByRole('menu')).not.toBeInTheDocument()

    await user.click(
      within(chat).getByRole('button', { name: ko['panel.chat.more'] }),
    )
    await user.click(
      inside.getByRole('menuitem', { name: ko['panel.chat.report.menu'] }),
    )
    expect(doc.querySelector('dialog[open]')).not.toBeNull()
    expect(document.querySelector('dialog[open]')).toBeNull()
    await user.keyboard('{Escape}')

    const menuButton = inside.getByRole('button', {
      name: ko['panel.room.menu'],
    })
    await user.click(menuButton)
    await user.click(
      inside.getByRole('switch', { name: ko['panel.chat.darkMode.name'] }),
    )
    expect(document.documentElement).toHaveAttribute('data-theme', 'dark')
    expect(doc.documentElement).toHaveAttribute('data-theme', 'dark')

    await user.click(inside.getByRole('button', { name: /시청자 목록/ }))
    const viewers = await inside.findByRole('dialog', {
      name: ko['panel.chat.viewers.title'],
    })
    await user.click(
      within(viewers).getByRole('button', {
        name: ko['panel.chat.viewers.close'],
      }),
    )
    expect(doc.activeElement).toBe(menuButton)
  })

  /** 비회원으로 연결한 채팅을 PiP로 띄운다 — 남의 메시지 하나가 있다. `extra`는 스냅샷에 더할 칸. */
  async function popOutAsGuest(extra: Record<string, unknown> = {}) {
    const popup = createFakePopup()
    givenPip(popup)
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
        ...extra,
      }),
      messages: { messages: [restMessage(1, OTHER, '오프닝 좋다')] },
    })
    await connectChat(undefined, '0,0', MOCK_GUEST.userId)
    await screen.findByRole('timer')
    await popOutToPip(userEvent.setup())
    const user = userEvent.setup({ document: popup.window.document })
    const inside = inPopup(popup)
    const chat = await inside.findByRole('log')
    await within(chat).findByText('오프닝 좋다')
    return { user, inside, chat }
  }

  it('비회원의 띄운 창에도 안내 카드가 있고, 로그인을 누르면 원래 탭을 앞으로 가져와 그 탭에 같이보기 로그인 창을 띄우며 띄운 창 카드는 원래 탭에서 로그인해 주세요로 바뀌고, 로그인 창을 닫으면 원래 문구로 돌아온다', async () => {
    const focus = vi.spyOn(window, 'focus')
    const { user, inside } = await popOutAsGuest()
    expect(
      inside.getByText(ko['cowatch.guest.band.message']),
    ).toBeInTheDocument()

    await user.click(
      inside.getByRole('button', { name: ko['cowatch.guest.band.login'] }),
    )

    expect(focus).toHaveBeenCalled()
    const login = await screen.findByRole('dialog', {
      name: ko['auth.login.cowatch.title'],
    })
    expect(
      inside.getByText(ko['cowatch.guest.band.loginInOriginalTab']),
    ).toBeInTheDocument()
    expect(
      inside.queryByRole('button', { name: ko['cowatch.guest.band.login'] }),
    ).not.toBeInTheDocument()
    expect(inside.queryByRole('dialog')).not.toBeInTheDocument()

    await userEvent
      .setup()
      .click(within(login).getByRole('button', { name: ko['common.close'] }))

    expect(
      await inside.findByText(ko['cowatch.guest.band.message']),
    ).toBeInTheDocument()
    expect(
      inside.getByRole('button', { name: ko['cowatch.guest.band.login'] }),
    ).toBeInTheDocument()
  })

  it('비회원의 띄운 창에도 로그인한 참여자가 없어서 곧 방이 끝나요 안내가 안내 카드 대신 보인다', async () => {
    const { inside } = await popOutAsGuest({
      closingAt: '2026-10-29T12:01:00Z',
    })

    expect(
      inside.getByText(ko['cowatch.guest.closingSoon']),
    ).toBeInTheDocument()
    expect(
      inside.queryByText(ko['cowatch.guest.band.message']),
    ).not.toBeInTheDocument()
  })

  it('비회원이 띄운 창에서 잠긴 「차단」의 로그인을 누르면 메뉴가 닫히고 원래 탭에 같이보기 로그인 창이 뜬다', async () => {
    const focus = vi.spyOn(window, 'focus')
    const { user, inside, chat } = await popOutAsGuest()
    await user.click(within(chat).getByRole('button', { name: OTHER.nickname }))
    const menu = inside.getByRole('menu')
    await user.click(
      within(menu).getByRole('menuitem', {
        name: ko['panel.chat.block.menu'],
      }),
    )

    await user.click(
      within(menu).getByRole('menuitem', { name: ko['panel.guest.login'] }),
    )

    expect(inside.queryByRole('menu')).not.toBeInTheDocument()
    expect(focus).toHaveBeenCalled()
    expect(
      await screen.findByRole('dialog', {
        name: ko['auth.login.cowatch.title'],
      }),
    ).toBeInTheDocument()
  })

  it('띄운 창의 ⋯ 방 메뉴에서 방 링크 복사를 누르면 그 창의 클립보드에 링크를 넣고 그 창에 안내를 보인다', async () => {
    const popup = createFakePopup()
    givenPip(popup)
    await openConnected()
    await popOutToPip(userEvent.setup())
    const user = userEvent.setup({ document: popup.window.document })
    const inside = inPopup(popup)
    await inside.findByRole('log')

    await user.click(
      inside.getByRole('button', { name: ko['panel.room.menu'] }),
    )
    await user.click(
      inside.getByRole('button', { name: ko['panel.chat.shareLink.copy'] }),
    )

    expect(await popup.window.navigator.clipboard.readText()).toBe(
      `http://localhost:5173/cowatch/rooms/${ROOM}`,
    )
    expect(
      await inside.findByText(ko['panel.chat.shareLink.copied']),
    ).toBeInTheDocument()
  })

  it('띄운 창에서 클립보드가 막히면 그 창에 복사하지 못했어요를 보인다', async () => {
    const popup = createFakePopup()
    givenPip(popup)
    await openConnected()
    await popOutToPip(userEvent.setup())
    const user = userEvent.setup({ document: popup.window.document })
    const inside = inPopup(popup)
    await inside.findByRole('log')
    vi.spyOn(popup.window.navigator.clipboard, 'writeText').mockRejectedValue(
      new DOMException('초점 없음', 'NotAllowedError'),
    )

    await user.click(
      inside.getByRole('button', { name: ko['panel.room.menu'] }),
    )
    await user.click(
      inside.getByRole('button', { name: ko['panel.chat.shareLink.copy'] }),
    )

    expect(
      await inside.findByText(ko['panel.chat.shareLink.failed']),
    ).toBeInTheDocument()
  })

  // 케이스 8
  it('띄운 동안 1초 타이머는 띄운 창에 걸리고, 위치는 원래 탭 시계로 재 1초 뒤 바뀐다', async () => {
    const clock = freezeClock()
    const popup = createFakePopup()
    givenPip(popup)
    const setInterval = vi.spyOn(popup.window, 'setInterval')
    await openConnected()

    await popOutToPip(userEvent.setup())

    const card = await inPopup(popup).findByRole('region', {
      name: ko['cowatch.chat.card.label'],
    })
    expect(setInterval).toHaveBeenCalledWith(expect.any(Function), 1000)
    expect(within(card).getByText('12:14')).toBeInTheDocument()
    clock.advance(1000)
    await waitFor(
      () => expect(within(card).getByText('12:15')).toBeInTheDocument(),
      {
        timeout: 2000,
      },
    )
  })
})
