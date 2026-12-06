import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse } from 'msw'
import { rememberVisitorId } from '@/lib/visitor-id'
import { fakeSockets } from '@/test/cowatch/fake-sockets'
import {
  chatSnapshot,
  connectChat,
  envelope,
  fullState,
  goOnline,
  HOST,
  ME,
  openChat,
  OTHER,
  position,
  push,
  restMessage,
  ROOM,
  showPage,
  waitForSocket,
  wireMessage,
} from '@/test/cowatch/chat-screen'
import { setTimeZone } from '@/test/cowatch/time-zone'
import { makeAccessToken } from '@/test/cowatch/tokens'
import { setUserAgentData } from '@/test/fake-extension'
import { preloadCowatchRoutes } from '@/test/test-utils'
import { MOCK_ROOM_R2_ID } from '@/mocks/cowatch-rooms'
import ko from '@/locales/ko.json'

/**
 * 웹 채팅 화면 — 들어오기 가드·영상 동기화 안내, 복사한 채팅, 실시간 연결(SPEC-FDH-344-chat-web §4 케이스 3~9·22). 확장을 쓸 수 없는
 * 환경은 판별 정보가 없는 jsdom 기본(사파리·파이어폭스와 같다)이고, 배치는 `matchMedia` 스텁 기본인 PC 배치다.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

const log = () => screen.getByRole('log', { name: ko['panel.chat.list'] })
const syncNotice = () =>
  screen.findByRole('dialog', { name: ko['cowatch.chat.syncNotice.title'] })
const card = () =>
  screen.getByRole('region', { name: ko['cowatch.chat.card.label'] })

/** 연결해 카드가 방 재생 위치를 그릴 때까지 — 동기화 상태를 받은 뒤다. */
async function openConnected(options: Parameters<typeof openChat>[0] = {}) {
  const app = await openChat(options)
  const socket = await connectChat()
  await within(card()).findByRole('timer')
  return { ...app, socket }
}

describe('채팅 화면에 들어오기', () => {
  // 케이스 3
  it.each([
    ['데스크톱 크롬 계열', () => (setUserAgentData(), {})],
    ['로그인이 아님', () => ({ signedIn: false })],
    [
      '스냅샷의 me가 없음(그 방 참여자가 아님)',
      () => ({ snapshot: chatSnapshot({ me: null, subscribe: null }) }),
    ],
    [
      '스냅샷을 받지 못함(500)',
      () => ({ snapshot: () => problem(500, 'internal-error') }),
    ],
  ])('%s이면 방 모달로 교체 이동한다', async (_label, arrange) => {
    const { router } = await openChat({
      ...arrange(),
      closeSyncNotice: false,
    })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/cowatch/rooms/${ROOM}`),
    )
    expect(router.history.length).toBe(1)
    expect(fakeSockets()).toHaveLength(0)
  })

  // 케이스 3
  it.each([
    ['방 스냅샷이 404', () => problem(404, 'room-not-found')],
    [
      '방 status가 ENDED',
      () =>
        HttpResponse.json(
          chatSnapshot({
            status: 'ENDED',
            endedAt: '2026-10-25T12:40:00Z',
            subscribe: null,
          }),
        ),
    ],
  ])('%s면 끝난 방 안내로 교체 이동한다', async (_label, snapshot) => {
    const { router } = await openChat({ snapshot, closeSyncNotice: false })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/ended'),
    )
    expect(router.state.location.search).toEqual({ room: ROOM })
    expect(router.history.length).toBe(1)
  })

  // 케이스 22
  it('들어오면 연결하기 전에 영상 동기화 안내를 띄우고, 「확인」을 누르면 닫고 연결한다', async () => {
    const user = userEvent.setup()
    await openChat({ closeSyncNotice: false })

    const notice = await syncNotice()
    expect(notice).toHaveTextContent(ko['cowatch.chat.syncNotice.body'])
    expect(fakeSockets()).toHaveLength(0)

    await user.click(
      within(notice).getByRole('button', {
        name: ko['cowatch.chat.syncNotice.ok'],
      }),
    )

    expect(notice).not.toBeInTheDocument()
    await connectChat()
  })

  // 케이스 22
  it.each([
    [
      '뒤로(「같이보기 목록으로」)를 누르면',
      async (user: ReturnType<typeof userEvent.setup>, notice: HTMLElement) => {
        await user.click(
          within(notice).getByRole('button', { name: ko['panel.toLobby'] }),
        )
      },
    ],
    [
      'Esc를 누르면',
      async (user: ReturnType<typeof userEvent.setup>) => {
        await user.keyboard('{Escape}')
      },
    ],
    [
      '모달 밖을 누르면',
      async (user: ReturnType<typeof userEvent.setup>, notice: HTMLElement) => {
        // 모달 밖(::backdrop)을 누르면 `<dialog>` 자신이 클릭 대상이다.
        await user.click(notice)
      },
    ],
  ])('%s 연결하지 않고 같이보기 목록으로 간다', async (_label, press) => {
    const user = userEvent.setup()
    const { router } = await openChat({ closeSyncNotice: false })

    await press(user, await syncNotice())

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(fakeSockets()).toHaveLength(0)
  })

  // 케이스 22
  it('다른 방 채팅 화면으로 옮기면 안내를 다시 띄운다', async () => {
    const { router } = await openChat()
    await connectChat()

    await act(() =>
      router.navigate({
        to: '/cowatch/rooms/$roomId/chat',
        params: { roomId: MOCK_ROOM_R2_ID },
      }),
    )

    expect(await syncNotice()).toBeVisible()
  })
})

describe('복사한 채팅', () => {
  // 케이스 4
  it('처음 열면 구독 뒤 최근 50개를 받고, 헤더·시청자 목록은 3명이며, 보낸 메시지는 보내는 중 표시 없이 목록에 남는다', async () => {
    const user = userEvent.setup()
    const recent = Array.from({ length: 50 }, (_, index) =>
      restMessage(index + 11, OTHER, `메시지 ${index + 11}`),
    )
    const { requests } = await openChat({ messages: { messages: recent } })
    const socket = await waitForSocket()
    expect(requests.messages).toBe(0)

    await connectChat(socket)

    expect(await within(log()).findByText('메시지 60')).toBeVisible()
    expect(within(log()).getAllByText(/^메시지 \d+$/)).toHaveLength(50)
    expect(within(log()).getByText('메시지 11')).toBeVisible()
    expect(requests.messages).toBe(1)
    expect(
      screen.getByRole('heading', { level: 2, name: /^채팅\s?3명$/ }),
    ).toBeVisible()

    await user.click(
      screen.getByRole('button', { name: ko['panel.room.menu'] }),
    )
    await user.click(screen.getByRole('button', { name: /시청자 목록/ }))
    const viewers = await screen.findByRole('dialog', {
      name: ko['panel.chat.viewers.title'],
    })
    await waitFor(() =>
      expect(within(viewers).getAllByRole('listitem')).toHaveLength(3),
    )
    await user.click(
      within(viewers).getByRole('button', {
        name: ko['panel.chat.viewers.close'],
      }),
    )

    await user.type(
      screen.getByRole('textbox', { name: ko['panel.chat.placeholder'] }),
      'ㅋㅋ 이 장면 뭐야{Enter}',
    )
    const [sent] = socket
      .commands('SEND')
      .filter(
        (frame) => frame.headers.destination === `/app/rooms/${ROOM}/chat`,
      )
    expect(JSON.parse(sent?.body ?? 'null')).toStrictEqual({
      text: 'ㅋㅋ 이 장면 뭐야',
    })
    expect(within(log()).getByText('ㅋㅋ 이 장면 뭐야')).toBeVisible()

    push(socket, 'chat', [
      wireMessage(61, ME, 'ㅋㅋ 이 장면 뭐야', sent?.headers['x-request-id']),
    ])

    expect(within(log()).getAllByText('ㅋㅋ 이 장면 뭐야')).toHaveLength(1)
    expect(
      within(log()).queryByText(ko['panel.chat.failed']),
    ).not.toBeInTheDocument()
  })

  // 케이스 5
  it('내가 방장인 방에서도 남의 메시지 메뉴·시청자 목록 줄 메뉴에 「내보내기」가 없고 「신고」·「차단」은 있다', async () => {
    const user = userEvent.setup()
    await openConnected({
      snapshot: chatSnapshot({
        host: ME,
        me: { userId: ME.userId, isHost: true },
        members: [ME, OTHER, HOST],
      }),
      messages: { messages: [restMessage(1, OTHER, '오프닝 좋다')] },
    })
    await within(log()).findByText('오프닝 좋다')

    await user.click(
      within(log()).getByRole('button', { name: OTHER.nickname }),
    )
    let menu = screen.getByRole('menu')
    expect(
      within(menu).getByRole('menuitem', {
        name: ko['panel.chat.report.menu'],
      }),
    ).toBeVisible()
    expect(
      within(menu).getByRole('menuitem', { name: ko['panel.chat.block.menu'] }),
    ).toBeVisible()
    expect(
      within(menu).queryByRole('menuitem', {
        name: ko['panel.chat.kick.menu'],
      }),
    ).not.toBeInTheDocument()
    await user.keyboard('{Escape}')

    await user.click(
      within(log()).getByRole('button', { name: ko['panel.chat.more'] }),
    )
    menu = screen.getByRole('menu')
    expect(
      within(menu)
        .getAllByRole('menuitem')
        .map((item) => item.textContent),
    ).toStrictEqual([ko['panel.chat.report.menu'], ko['panel.chat.block.menu']])
    await user.keyboard('{Escape}')

    await user.click(
      screen.getByRole('button', { name: ko['panel.room.menu'] }),
    )
    await user.click(screen.getByRole('button', { name: /시청자 목록/ }))
    const viewers = await screen.findByRole('dialog', {
      name: ko['panel.chat.viewers.title'],
    })
    await user.click(
      await within(viewers).findByRole('button', {
        name: `${OTHER.nickname}#${OTHER.nicknameCode} 메뉴`,
      }),
    )
    menu = screen.getByRole('menu')
    expect(
      within(menu).getByRole('menuitem', { name: ko['panel.chat.block.menu'] }),
    ).toBeVisible()
    expect(
      within(menu).queryByRole('menuitem', {
        name: ko['panel.chat.kick.menu'],
      }),
    ).not.toBeInTheDocument()
  })

  // 케이스 6
  it('강퇴되면 강퇴 안내가 화면을 덮고 「같이보기 목록으로」를 보인다', async () => {
    const { socket } = await openConnected()

    push(socket, '/user/queue/room', envelope('you-were-kicked', 'e1'))

    const heading = await screen.findByRole('heading', {
      name: ko['panel.kicked.title'],
    })
    const notice = heading.closest('[role="alert"]') as HTMLElement
    expect(within(notice).getByText(ko['panel.kicked.body'])).toBeVisible()
    expect(
      within(notice).getByRole('link', { name: ko['panel.toLobby'] }),
    ).toHaveAttribute('href', '/cowatch')
    expect(screen.queryByRole('log')).not.toBeInTheDocument()
  })

  // 케이스 6
  it('방이 끝나면 알림 줄 「방이 종료됐어요」를 넣고, 카드를 「방 종료」·「방이 끝났어요」로(시각·버튼 없음) 바꾸고, 입력창을 「종료된 방이에요」로 막는다', async () => {
    const { socket } = await openConnected()

    push(socket, 'room', envelope('room.ended', 'e2', { reason: 'HOST_ENDED' }))

    expect(
      await within(log()).findByText(ko['panel.chat.roomEnded']),
    ).toBeVisible()
    expect(
      within(card()).getByText(ko['cowatch.sync.status.ended']),
    ).toBeVisible()
    expect(within(card()).getByText(ko['panel.ended.title'])).toBeVisible()
    expect(within(card()).queryByRole('timer')).not.toBeInTheDocument()
    expect(within(card()).queryByRole('link')).not.toBeInTheDocument()
    expect(within(card()).queryByRole('button')).not.toBeInTheDocument()
    const input = screen.getByRole('textbox', {
      name: ko['panel.chat.placeholder'],
    })
    expect(input).toBeDisabled()
    expect(input).toHaveAttribute('placeholder', ko['panel.chat.ended'])
  })
})

describe('실시간 연결', () => {
  // 케이스 7
  it.each([
    ['화면이 다시 보이면', showPage],
    ['네트워크가 돌아오면', goOnline],
  ])(
    '다시 연결 중에 %s 다음 시도를 기다리지 않고 바로 다시 연결한다',
    async (_label, happen) => {
      const { socket } = await openConnected()
      act(() => socket.serverClose(1006))
      await within(card()).findByText(
        ko['cowatch.sync.card.reconnecting.title'],
      )

      happen()

      // 다음 시도는 3~5초 뒤다 — 1초 안에 새 소켓이 생기면 이벤트가 연 것이다.
      await waitFor(() => expect(fakeSockets()).toHaveLength(2), {
        timeout: 1000,
      })
    },
  )

  // 케이스 7
  it('멈춤에서는 화면이 다시 보이거나 네트워크가 돌아와도 연결하지 않고, 「다시 연결」로만 연결한다', async () => {
    const user = userEvent.setup()
    const { socket } = await openConnected()
    act(() => socket.serverClose(1008, 'too-many-connections'))
    await within(card()).findByText(
      ko['cowatch.sync.card.connectionLost.title'],
    )

    showPage()
    goOnline()
    await act(() => new Promise((resolve) => setTimeout(resolve, 100)))
    expect(fakeSockets()).toHaveLength(1)

    await user.click(
      within(card()).getByRole('button', {
        name: ko['cowatch.sync.button.reconnect'],
      }),
    )
    await waitFor(() => expect(fakeSockets()).toHaveLength(2))
  })

  // 케이스 8
  it('끊겼다 다시 연결되면 최근 메시지를 다시 받고 GET …/sync를 1번 불러 카드가 새 위치로 간다', async () => {
    const { socket, requests } = await openConnected({
      sync: (call) =>
        call === 1
          ? fullState()
          : fullState({
              ...position({ positionMs: 1_200_000, syncVersion: 20 }),
            }),
      snapshot: (call) =>
        call === 1
          ? chatSnapshot()
          : chatSnapshot({
              sync: position({ positionMs: 1_200_000, syncVersion: 20 }),
            }),
    })
    expect(requests.sync).toBe(1)
    expect(requests.messages).toBe(1)

    act(() => socket.serverClose(1006))
    await within(card()).findByText(ko['cowatch.sync.card.reconnecting.title'])
    goOnline()
    await waitFor(() => expect(fakeSockets()).toHaveLength(2))
    await connectChat()

    await waitFor(() => expect(requests.messages).toBe(2))
    await waitFor(() => expect(requests.sync).toBe(2))
    expect(await within(card()).findByText('20:00')).toBeVisible()
  })

  // 케이스 9
  it('CONNECT에 토큰·x-client·방문자 번호·기록 거부 표시를 싣고, 만료가 20초 남은 토큰은 갱신한 뒤 새 토큰으로 연결한다', async () => {
    const visitorId = '0199b7e2-4c3a-7d10-9a2b-5f6e7d8c9b0a'
    rememberVisitorId(visitorId)
    setTimeZone('Europe/Vienna')
    const expiring = makeAccessToken({
      sub: ME.userId,
      exp: Math.floor(Date.now() / 1000) + 20,
    })
    const renewed = makeAccessToken({ sub: ME.userId, exp: 2_000_000_000 })
    await openChat({ tokens: [expiring, renewed] })

    const socket = await waitForSocket()
    act(() => socket.open())
    const [connect] = await waitFor(() => {
      const frames = socket.commands('CONNECT')
      expect(frames).toHaveLength(1)
      return frames
    })

    expect(connect?.headers).toMatchObject({
      Authorization: `Bearer ${renewed}`,
      'x-client': `web/${__YRIS_APP_VERSION__}`,
      'X-Yris-Visitor-Id': visitorId,
      'X-Yris-No-Track': '1',
      'heart-beat': '10000,10000',
    })
  })

  // 케이스 9
  it('하트비트 타이머를 Web Worker에서 돌린다', async () => {
    const workers: string[] = []
    vi.stubGlobal(
      'Worker',
      class {
        onmessage: unknown = null
        constructor(url: string) {
          workers.push(url)
        }
        postMessage() {}
        terminate() {}
      },
    )
    // jsdom에는 Blob 주소 만들기가 없다.
    const original = Object.getOwnPropertyDescriptor(URL, 'createObjectURL')
    Object.defineProperty(URL, 'createObjectURL', {
      configurable: true,
      value: () => 'blob:heartbeat',
    })
    try {
      await openChat()

      await connectChat(undefined, '10000,10000')

      expect(workers).toStrictEqual(['blob:heartbeat'])
    } finally {
      if (original) Object.defineProperty(URL, 'createObjectURL', original)
      else Reflect.deleteProperty(URL, 'createObjectURL')
    }
  })
})
