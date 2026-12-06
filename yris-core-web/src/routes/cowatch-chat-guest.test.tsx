import { afterEach, beforeAll, describe, expect, it } from 'vitest'
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MOCK_GUEST, setMockGuestCookie } from '@/mocks/guest'
import { server } from '@/mocks/server'
import {
  chatSnapshot,
  connectChat,
  envelope,
  HOST,
  openChat,
  OTHER,
  push,
  restMessage,
  ROOM,
} from '@/test/cowatch/chat-screen'
import { setMatchingMediaQueries } from '@/test/match-media'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { preloadCowatchRoutes } from '@/test/test-utils'
import { AUTO_JOIN_STORAGE_KEY } from '@/lib/cowatch-auto-join'
import { LOGIN_RETURN_STORAGE_KEY } from '@/lib/login-return'
import ko from '@/locales/ko.json'

/**
 * 웹 채팅 화면 — 비회원으로 들어온 화면의 안내 띠·차단 숨김, 작품 포스터. 비회원은 목 비회원 쿠키로 받은
 * 비회원 토큰으로 들어온다(회원 재발급 흔적 없음).
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

const log = () => screen.getByRole('log', { name: ko['panel.chat.list'] })

/** 비회원으로 방 R1 채팅 화면을 연다 — 스냅샷의 나는 목 비회원이다. `extra`는 스냅샷에 더할 칸. */
async function openGuestChat(
  messages: unknown[] = [],
  extra: Record<string, unknown> = {},
) {
  setMockGuestCookie(true)
  const guest = {
    userId: MOCK_GUEST.userId,
    nickname: MOCK_GUEST.nickname,
    nicknameCode: MOCK_GUEST.nicknameCode,
  }
  return openChat({
    signedIn: false,
    snapshot: chatSnapshot({
      me: { userId: guest.userId, isHost: false },
      members: [HOST, OTHER, guest],
      ...extra,
    }),
    messages: { messages },
  })
}

describe('채팅 화면 — 비회원', () => {
  /** 같은 탭 저장소의 로그인 복귀 기록과 자동 참여 표시. */
  function loginTrail() {
    const read = (key: string) =>
      JSON.parse(window.sessionStorage.getItem(key) ?? 'null') as {
        to?: string
        roomId?: string
      } | null
    return {
      to: read(LOGIN_RETURN_STORAGE_KEY)?.to,
      autoJoinRoom: read(AUTO_JOIN_STORAGE_KEY)?.roomId,
    }
  }

  it('비회원으로 들어온 채팅 화면은 채팅 목록 위에 안내 카드와 로그인을 보이고, 로그인을 누르면 로그인 창이 뜨고 복귀 기록은 이 채팅 화면이며 그 방의 자동 참여 표시를 남긴다', async () => {
    const user = userEvent.setup()
    const { router } = await openGuestChat()

    expect(
      await screen.findByText(ko['cowatch.guest.band.message']),
    ).toBeInTheDocument()

    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.guest.band.login'],
        description: ko['cowatch.guest.band.message'],
      }),
    )

    expect(
      await screen.findByText(ko['auth.login.cowatch.title']),
    ).toBeInTheDocument()
    expect(loginTrail()).toStrictEqual({
      to: router.state.location.href,
      autoJoinRoom: ROOM,
    })
    expect(router.state.location.pathname).toBe(`/cowatch/rooms/${ROOM}/chat`)
  })

  it('카드의 로그인으로 연 로그인 창을 로그인 없이 닫으면 복귀 기록과 자동 참여 표시를 지운다', async () => {
    const user = userEvent.setup()
    await openGuestChat()
    await user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.guest.band.login'],
        description: ko['cowatch.guest.band.message'],
      }),
    )
    const login = await screen.findByRole('dialog', {
      name: ko['auth.login.cowatch.title'],
    })

    await user.click(
      within(login).getByRole('button', { name: ko['common.close'] }),
    )

    expect(loginTrail()).toStrictEqual({
      to: undefined,
      autoJoinRoom: undefined,
    })
  })

  /** 비회원 채팅 화면에서 남의 메시지 하나를 띄우고 연결한다. */
  async function openGuestWithMessage() {
    await openGuestChat([restMessage(1, OTHER, '오프닝 좋다')])
    await connectChat(undefined, '0,0', MOCK_GUEST.userId)
    await within(log()).findByText('오프닝 좋다')
  }

  /** 차단 요청(PUT·DELETE /v1/blocked-users)을 센다. */
  function countBlockRequests() {
    const seen: string[] = []
    server.events.on('request:start', ({ request }) => {
      if (new URL(request.url).pathname.startsWith('/v1/blocked-users')) {
        seen.push(request.method)
      }
    })
    return seen
  }

  it('비회원에게도 남의 메시지 메뉴의 닉네임과 더 보기 모두에 신고와 같은 자리의 잠긴 「차단」이 있고, 로그인하면 차단할 수 있다는 안내가 붙어 있다', async () => {
    const user = userEvent.setup()
    await openGuestWithMessage()

    for (const opener of [
      within(log()).getByRole('button', { name: OTHER.nickname }),
      within(log()).getByRole('button', { name: ko['panel.chat.more'] }),
    ]) {
      await user.click(opener)
      const menu = screen.getByRole('menu')
      expect(
        within(menu)
          .getAllByRole('menuitem')
          .map((item) => item.textContent),
      ).toStrictEqual([
        ko['panel.chat.report.menu'],
        ko['panel.chat.block.menu'],
      ])
      expect(
        within(menu).getByRole('menuitem', {
          name: ko['panel.chat.block.menu'],
        }),
      ).toHaveAccessibleDescription(ko['panel.chat.block.locked'])
      await user.keyboard('{Escape}')
    }
  })

  it('잠긴 「차단」을 누르면 메뉴가 닫히지 않고 그 자리에 안내를 이름으로 단 묶음과 로그인이 펼쳐져 로그인에 포커스가 가며, 로그인을 누르면 카드 로그인과 같은 복귀 기록·자동 참여 표시로 로그인 창이 뜨고 차단 확인 창·차단 요청은 없다', async () => {
    const user = userEvent.setup()
    const blockRequests = countBlockRequests()
    const { router } = await openGuestChat([
      restMessage(1, OTHER, '오프닝 좋다'),
    ])
    await connectChat(undefined, '0,0', MOCK_GUEST.userId)
    await within(log()).findByText('오프닝 좋다')
    // 브라우저에서는 주소창이 라우터와 같다 — 이 시험의 라우터는 메모리 기록이라 맞춰 둔다.
    window.history.replaceState(null, '', router.state.location.href)
    await user.click(
      within(log()).getByRole('button', { name: OTHER.nickname }),
    )
    const menu = screen.getByRole('menu')
    const locked = within(menu).getByRole('menuitem', {
      name: ko['panel.chat.block.menu'],
    })

    await user.click(locked)

    expect(locked).toHaveAttribute('aria-expanded', 'true')
    const group = within(menu).getByRole('group', {
      name: ko['panel.chat.block.locked'],
    })
    expect(locked).toHaveAttribute('aria-controls', group.id)
    const login = within(group).getByRole('menuitem', {
      name: ko['panel.guest.login'],
    })
    expect(login).toHaveFocus()
    await user.click(login)

    expect(
      await screen.findByText(ko['auth.login.cowatch.title']),
    ).toBeInTheDocument()
    expect(loginTrail()).toStrictEqual({
      to: router.state.location.href,
      autoJoinRoom: ROOM,
    })
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('dialog', { name: ko['panel.chat.block.title'] }),
    ).not.toBeInTheDocument()
    expect(blockRequests).toStrictEqual([])
  })

  it('키보드로 잠긴 「차단」에 가서 Enter를 누르면 안내와 로그인이 펼쳐지고 로그인에 포커스가 간다', async () => {
    const user = userEvent.setup()
    await openGuestWithMessage()
    await user.click(
      within(log()).getByRole('button', { name: OTHER.nickname }),
    )
    const menu = screen.getByRole('menu')
    const locked = within(menu).getByRole('menuitem', {
      name: ko['panel.chat.block.menu'],
    })

    locked.focus()
    await user.keyboard('{Enter}')

    expect(locked).toHaveAttribute('aria-expanded', 'true')
    expect(
      within(menu).getByRole('menuitem', { name: ko['panel.guest.login'] }),
    ).toHaveFocus()
  })

  it('시청자 목록의 남의 줄 메뉴에도 잠긴 「차단」이 있다', async () => {
    const user = userEvent.setup()
    await openGuestWithMessage()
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

    expect(
      screen.getByRole('menuitem', { name: ko['panel.chat.block.menu'] }),
    ).toHaveAccessibleDescription(ko['panel.chat.block.locked'])
  })

  it('휴대폰에서 남의 메시지를 길게 누른 시트의 잠긴 「차단」은 누르면 시트 안에 안내와 로그인을 펼친다', async () => {
    const user = userEvent.setup()
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const blockRequests = countBlockRequests()
    await openGuestWithMessage()
    const text = within(log()).getByText('오프닝 좋다')

    await user.pointer({ keys: '[TouchA>]', target: text })
    const sheet = await screen.findByRole(
      'dialog',
      { name: ko['cowatch.chat.messageMenu'] },
      { timeout: 2000 },
    )
    await user.pointer({ keys: '[/TouchA]', target: text })
    const locked = within(sheet).getByRole('button', {
      name: ko['panel.chat.block.menu'],
    })
    expect(locked).toHaveAccessibleDescription(ko['panel.chat.block.locked'])

    await user.click(locked)

    expect(locked).toHaveAttribute('aria-expanded', 'true')
    await user.click(
      within(sheet).getByRole('button', { name: ko['panel.guest.login'] }),
    )
    expect(
      await screen.findByText(ko['auth.login.cowatch.title']),
    ).toBeInTheDocument()
    expect(blockRequests).toStrictEqual([])
  })

  it('회원의 「차단」은 잠기지 않고 누르면 차단 확인 창이 뜬다', async () => {
    const user = userEvent.setup()
    await openChat({
      messages: { messages: [restMessage(1, OTHER, '오프닝 좋다')] },
    })
    await connectChat()
    await within(log()).findByText('오프닝 좋다')
    await user.click(
      within(log()).getByRole('button', { name: OTHER.nickname }),
    )
    const block = within(screen.getByRole('menu')).getByRole('menuitem', {
      name: ko['panel.chat.block.menu'],
    })
    expect(block).not.toHaveAccessibleDescription()

    await user.click(block)

    expect(
      await screen.findByRole('dialog', { name: ko['panel.chat.block.title'] }),
    ).toBeInTheDocument()
  })

  it('회원이 웹 채팅 화면에서 차단하면 차단 요청 본문에 지금 방 번호를 싣는다', async () => {
    const user = userEvent.setup()
    const bodies: unknown[] = []
    server.events.on('request:start', ({ request }) => {
      if (
        request.method === 'PUT' &&
        new URL(request.url).pathname === `/v1/blocked-users/${OTHER.userId}`
      ) {
        void request
          .clone()
          .json()
          .then((body: unknown) => bodies.push(body))
      }
    })
    await openChat({
      messages: { messages: [restMessage(1, OTHER, '오프닝 좋다')] },
    })
    await connectChat()
    await within(log()).findByText('오프닝 좋다')
    await user.click(
      within(log()).getByRole('button', { name: OTHER.nickname }),
    )
    await user.click(
      within(screen.getByRole('menu')).getByRole('menuitem', {
        name: ko['panel.chat.block.menu'],
      }),
    )
    const dialog = await screen.findByRole('dialog', {
      name: ko['panel.chat.block.title'],
    })

    await user.click(
      within(dialog).getByRole('button', {
        name: ko['panel.chat.block.confirm'],
      }),
    )

    await waitFor(() => expect(bodies).toStrictEqual([{ roomId: ROOM }]))
  })

  it('비회원은 차단 목록을 부르지 않는다', async () => {
    const paths: string[] = []
    server.events.on('request:start', ({ request }) => {
      paths.push(new URL(request.url).pathname)
    })
    await openGuestChat()
    await connectChat(undefined, '0,0', MOCK_GUEST.userId)

    expect(paths).toContain(`/v1/rooms/${ROOM}`)
    expect(paths.some((path) => path.startsWith('/v1/blocked-users'))).toBe(
      false,
    )
  })

  it('안내 카드의 닫기는 안내 닫기라는 이름이고, 누르면 지금 화면에서 카드가 사라지며 다시 들어오면 다시 보인다', async () => {
    const user = userEvent.setup()
    await openGuestChat()
    await screen.findByText(ko['cowatch.guest.band.message'])

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.band.dismiss'] }),
    )

    expect(
      screen.queryByText(ko['cowatch.guest.band.message']),
    ).not.toBeInTheDocument()

    // 방을 나갔다 다시 들어온다(새로고침과 같다) — 화면을 걷고 같은 채팅 화면을 다시 연다.
    cleanup()
    await openGuestChat()

    expect(
      await screen.findByText(ko['cowatch.guest.band.message']),
    ).toBeInTheDocument()
  })

  it('안내 카드의 닫기를 누르면 포커스가 채팅 입력창으로 간다', async () => {
    const user = userEvent.setup()
    await openGuestChat()
    await screen.findByText(ko['cowatch.guest.band.message'])

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.band.dismiss'] }),
    )

    expect(
      screen.getByRole('textbox', { name: ko['panel.chat.placeholder'] }),
    ).toHaveFocus()
  })

  it('휴대폰 배치에서 안내 카드의 닫기를 누르면 키보드를 올리지 않게 입력창 대신 입력 줄의 방 메뉴로 포커스가 간다', async () => {
    const user = userEvent.setup()
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    await openGuestChat()
    await screen.findByText(ko['cowatch.guest.band.message'])

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.band.dismiss'] }),
    )

    expect(
      screen.getByRole('button', { name: ko['panel.room.menu'] }),
    ).toHaveFocus()
  })

  it('회원으로 로그인해 들어온 채팅 화면에는 안내 카드가 없다', async () => {
    await openChat()
    await screen.findByRole('log', { name: ko['panel.chat.list'] })

    expect(
      screen.queryByText(ko['cowatch.guest.band.message']),
    ).not.toBeInTheDocument()
  })
})

describe('채팅 화면 — 작품 포스터', () => {
  it('PC 배치 왼쪽 열의 방 정보에 작품 포스터를 보인다', async () => {
    await openChat()

    const info = await screen.findByRole('region', {
      name: chatSnapshot().title,
    })
    expect(
      within(info).getByRole('img', { name: '진격의 거인' }),
    ).toHaveAttribute('src', chatSnapshot().anime.coverAssetUrl)
  })

  it('목록용 포스터가 없으면 배너로 대신한다', async () => {
    const snapshot = chatSnapshot()
    await openChat({
      snapshot: chatSnapshot({
        anime: {
          ...snapshot.anime,
          coverAssetUrl: null,
          bannerAssetUrl: '/banners/101.svg',
        },
      }),
    })

    const info = await screen.findByRole('region', { name: snapshot.title })
    expect(
      within(info).getByRole('img', { name: '진격의 거인' }),
    ).toHaveAttribute('src', '/banners/101.svg')
  })

  it('휴대폰 배치 머리줄에 작품 포스터를 보인다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    await openChat()

    expect(
      await screen.findByRole('img', { name: '진격의 거인' }),
    ).toHaveAttribute('src', chatSnapshot().anime.coverAssetUrl)
  })
})

describe('채팅 화면 — 회원 없는 방', () => {
  const CLOSING_AT = '2026-10-29T12:01:00Z'
  const closingNotice = () =>
    screen.queryByText(ko['cowatch.guest.closingSoon'])

  /** 참여자 변화분 — 스냅샷의 목록 버전은 1이라 v2가 다음 차례다. */
  function viewerCount(memberVersion: number, closingAt: string | null) {
    return envelope('room.viewer-count', `v${memberVersion}`, {
      viewerCount: 3,
      memberVersion,
      hostUserId: HOST.userId,
      hostVersion: 1,
      joined: [],
      left: [],
      closingAt,
    })
  }

  async function connectGuest() {
    return connectChat(undefined, '0,0', MOCK_GUEST.userId)
  }

  it('비회원 채팅 화면의 스냅샷에 마감 시각이 있으면 로그인한 참여자가 없어서 곧 방이 끝나요 한 줄을 보이고 로그인 버튼과 안내 카드는 숨긴다', async () => {
    await openGuestChat([], { closingAt: CLOSING_AT })

    const notice = await screen.findByRole('status', {
      name: (_, element) =>
        element.textContent === ko['cowatch.guest.closingSoon'],
    })
    expect(within(notice).queryByRole('button')).not.toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.guest.band.message']),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', {
        description: ko['cowatch.guest.band.message'],
      }),
    ).not.toBeInTheDocument()
  })

  it('참여자 변화분에 마감 시각이 실리면 안내가 뜨고, null이 되면 안내를 내리고 안내 카드가 돌아온다', async () => {
    await openGuestChat()
    const socket = await connectGuest()
    await screen.findByText(ko['cowatch.guest.band.message'])
    expect(closingNotice()).not.toBeInTheDocument()

    push(socket, 'room', viewerCount(2, CLOSING_AT))

    expect(
      await screen.findByText(ko['cowatch.guest.closingSoon']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.guest.band.message']),
    ).not.toBeInTheDocument()

    push(socket, 'room', viewerCount(3, null))

    expect(
      await screen.findByText(ko['cowatch.guest.band.message']),
    ).toBeInTheDocument()
    expect(closingNotice()).not.toBeInTheDocument()
  })

  it('X로 닫은 안내 카드는 곧 끝남 안내가 떴다 걷힌 뒤에도 닫혀 있다', async () => {
    const user = userEvent.setup()
    await openGuestChat()
    const socket = await connectGuest()
    await user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.guest.band.dismiss'],
      }),
    )

    push(socket, 'room', viewerCount(2, CLOSING_AT))
    expect(
      await screen.findByText(ko['cowatch.guest.closingSoon']),
    ).toBeInTheDocument()
    push(socket, 'room', viewerCount(3, null))

    await waitFor(() => expect(closingNotice()).not.toBeInTheDocument())
    expect(
      screen.queryByText(ko['cowatch.guest.band.message']),
    ).not.toBeInTheDocument()
  })

  it('버전이 어긋난 참여자 변화분의 마감 시각으로는 안내가 뜨지 않는다', async () => {
    await openGuestChat()
    const socket = await connectGuest()
    await screen.findByText(ko['cowatch.guest.band.message'])

    push(socket, 'room', viewerCount(5, CLOSING_AT))

    expect(closingNotice()).not.toBeInTheDocument()
  })

  it('회원 채팅 화면은 마감 시각이 있어도 곧 끝남 안내가 없다', async () => {
    await openChat({ snapshot: chatSnapshot({ closingAt: CLOSING_AT }) })
    await screen.findByRole('log', { name: ko['panel.chat.list'] })

    expect(closingNotice()).not.toBeInTheDocument()
  })

  it('비회원이 사유 EMPTY_TIMEOUT으로 끝난 방을 보면 끝남 표시가 로그인한 참여자가 없어서 방이 끝났어요다', async () => {
    await openGuestChat([], { closingAt: CLOSING_AT })
    const socket = await connectGuest()

    push(
      socket,
      'room',
      envelope('room.ended', 'e1', { reason: 'EMPTY_TIMEOUT' }),
    )

    expect(
      await screen.findByText(ko['cowatch.guest.endedNoMembers']),
    ).toBeInTheDocument()
    expect(screen.queryByText(ko['panel.ended.title'])).not.toBeInTheDocument()
    expect(closingNotice()).not.toBeInTheDocument()
  })

  it('비회원이라도 다른 사유로 끝난 방의 끝남 표시는 지금처럼 방이 끝났어요다', async () => {
    await openGuestChat()
    const socket = await connectGuest()

    push(socket, 'room', envelope('room.ended', 'e1', { reason: 'HOST_ENDED' }))

    expect(await screen.findByText(ko['panel.ended.title'])).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.guest.endedNoMembers']),
    ).not.toBeInTheDocument()
  })

  it('회원이 사유 EMPTY_TIMEOUT으로 끝난 방의 끝남 표시는 지금처럼 방이 끝났어요다', async () => {
    await openChat()
    const socket = await connectChat()

    push(
      socket,
      'room',
      envelope('room.ended', 'e1', { reason: 'EMPTY_TIMEOUT' }),
    )

    expect(await screen.findByText(ko['panel.ended.title'])).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.guest.endedNoMembers']),
    ).not.toBeInTheDocument()
  })
})
