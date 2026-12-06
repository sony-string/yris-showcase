import { act, fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, onTestFinished, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { GuestBand } from '@/components/GuestNotices'
import { closeRoom } from '@/lib/room/close-room'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  ME,
  callsTo,
  input,
  log,
  mountChat,
  wire,
  type ChatRoutes,
} from '@/test/chat-panel'
import { guest, signedIn, writeAccount } from '@/test/render-panel'

/**
 * 비회원 방 화면 — 「채팅」 탭 위 안내 카드(X는 들어와 있는 동안만), 회원 전용(차단) 숨김, 신고·채팅은 그대로.
 * 「챗봇」 탭의 비회원 안내는 `chatbot/ChatbotTab.test.tsx`.
 */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

const BAND = '로그인하면 원하는 닉네임으로 채팅할 수 있어요'

async function mountGuest(routes: ChatRoutes = {}) {
  const fake = await mountChat(apiFetch, routes, { account: guest(ME) })
  act(() =>
    fake.message('R', 'chat', [
      wire(1, 'U1', '미나', '미나 하나'),
      wire(2, ME, '하늘', '내 글'),
    ]),
  )
  return fake
}

/** 안내 카드. */
const band = () => screen.queryByRole('note')
const findBand = () => screen.findByRole('note')

const LOCKED = '로그인하면 차단할 수 있어요'

/** 열린 메뉴의 잠긴 「차단」(자물쇠 · 안내가 이어진 항목). */
const lockedBlock = () =>
  within(screen.getByRole('menu')).getByRole('menuitem', {
    name: /^(차단|Block)$/,
  })

const menuItems = () =>
  within(screen.getByRole('menu'))
    .getAllByRole('menuitem')
    .map((item) => item.textContent)

describe('비회원 안내 카드', () => {
  it('비회원이면 「채팅」 탭 본문 맨 위에 문구 · 「로그인」 · 「안내 닫기」가 든 카드가 있다', async () => {
    await mountGuest()

    const note = await findBand()
    expect(note).toHaveTextContent(BAND)
    const column = screen.getByRole('tabpanel').firstElementChild
    expect(column?.firstElementChild).toContainElement(note)
    expect(
      within(note).getByRole('button', { name: '로그인' }),
    ).toBeInTheDocument()
    expect(
      within(note).getByRole('button', { name: '안내 닫기' }),
    ).toBeInTheDocument()
  })

  it('「로그인」은 보던 방의 웹 페이지를 로그인 창과 함께 새 탭으로 1회 연다', async () => {
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    await mountGuest()

    fireEvent.click(
      within(await findBand()).getByRole('button', { name: '로그인' }),
    )

    expect(createTab).toHaveBeenCalledExactlyOnceWith({
      url: 'http://localhost:5173/cowatch/rooms/R?login=1',
    })
  })

  it('회원이면 카드가 없다', async () => {
    await mountChat(apiFetch)
    await act(async () => {})

    expect(band()).not.toBeInTheDocument()
  })

  it('웹에서 로그인해 회원이 되면 카드가 사라진다', async () => {
    await mountGuest()
    await findBand()

    await act(() => writeAccount(signedIn(ME)))

    expect(band()).not.toBeInTheDocument()
  })

  it('영어 패널이면 카드 문구와 버튼도 영어다', async () => {
    const { i18n } = await import('@/lib/i18n')
    await act(() => i18n.changeLanguage('en'))
    await mountGuest()

    const note = await findBand()
    expect(note).toHaveTextContent('Log in to chat with the nickname you want')
    expect(
      within(note).getByRole('button', { name: 'Log in' }),
    ).toBeInTheDocument()
    expect(
      within(note).getByRole('button', { name: 'Dismiss' }),
    ).toBeInTheDocument()
    await act(() => i18n.changeLanguage('ko'))
  })
})

describe('비회원 안내 카드 — X는 들어와 있는 동안만', () => {
  it('X로 닫으면 사라지고 저장소는 그대로이며, 포커스는 채팅 입력창으로 간다', async () => {
    await mountGuest()
    const before = await fakeBrowser.storage.session.get(null)
    const localBefore = await fakeBrowser.storage.local.get(null)

    fireEvent.click(
      within(await findBand()).getByRole('button', { name: '안내 닫기' }),
    )

    expect(band()).not.toBeInTheDocument()
    expect(await fakeBrowser.storage.session.get(null)).toEqual(before)
    expect(await fakeBrowser.storage.local.get(null)).toEqual(localBefore)
    expect(input()).toHaveFocus()
  })

  it('다른 방에 갔다 오면 다시 보인다', async () => {
    await mountGuest()
    fireEvent.click(
      within(await findBand()).getByRole('button', { name: '안내 닫기' }),
    )
    expect(band()).not.toBeInTheDocument()

    // 방 화면은 방마다 새로 그려진다 — S를 보이다가 R로 돌아온다.
    act(() => useOpenRoomsStore.getState().show('S'))
    act(() => useOpenRoomsStore.getState().show('R'))

    expect(await findBand()).toHaveTextContent(BAND)
  })

  it('패널을 다시 열면(새로 그리면) 다시 보인다', async () => {
    const first = render(<GuestBand roomId="R" />)
    fireEvent.click(
      within(await findBand()).getByRole('button', { name: '안내 닫기' }),
    )
    expect(band()).not.toBeInTheDocument()
    first.unmount()

    render(<GuestBand roomId="R" />)

    expect(await findBand()).toHaveTextContent(BAND)
  })
})

describe('비회원 — 회원 전용 숨김', () => {
  it('차단 목록을 부르지 않고 채팅은 바로 보인다', async () => {
    await mountGuest()

    expect(callsTo(apiFetch, '/v1/blocked-users')).toBe(0)
    expect(within(log()).getByText('미나 하나')).toBeInTheDocument()
    expect(input()).toBeEnabled()
  })

  it('남의 행 「더 보기」와 닉네임 메뉴에 「신고」와 같은 자리 · 같은 문구의 자물쇠 「차단」이 있다', async () => {
    await mountGuest()
    const row = within(log()).getByText('미나 하나')
      .parentElement as HTMLElement

    fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
    expect(menuItems()).toEqual(['신고', '차단'])
    expect(lockedBlock()).toHaveAccessibleDescription(LOCKED)
    expect(lockedBlock().querySelector('svg')).not.toBeNull()
    fireEvent.keyDown(document, { key: 'Escape' })
    fireEvent.click(within(log()).getByRole('button', { name: '미나' }))
    expect(menuItems()).toEqual(['신고', '차단'])
    expect(lockedBlock()).toHaveAccessibleDescription(LOCKED)
  })

  it('신고는 회원처럼 보내고, 신고 완료 화면에 「차단」이 없다', async () => {
    const reports: unknown[] = []
    await mountGuest({
      report: (body) => {
        reports.push(body)
        return new Response(null, { status: 200 })
      },
    })
    const row = within(log()).getByText('미나 하나')
      .parentElement as HTMLElement
    fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
    fireEvent.click(screen.getByRole('menuitem', { name: '신고' }))
    const dialog = screen.getByRole('dialog', { name: '메시지 신고' })
    fireEvent.click(within(dialog).getByRole('radio', { name: '도배' }))
    fireEvent.click(within(dialog).getByRole('button', { name: '신고' }))
    await act(async () => {})

    expect(reports).toHaveLength(1)
    expect(
      within(dialog).queryByRole('button', { name: '차단' }),
    ).not.toBeInTheDocument()
  })

  it('시청자 목록에서 내 줄은 「나」(메뉴 없음), 남의 줄 메뉴에는 자물쇠 「차단」이 있다', async () => {
    await mountGuest({
      room: () =>
        Response.json({
          roomId: 'R',
          status: 'LIVE',
          host: {
            userId: 'user-host',
            nickname: '방장',
            nicknameCode: '000001',
          },
          members: [
            { userId: 'user-host', nickname: '방장', nicknameCode: '000001' },
            { userId: ME, nickname: '하늘', nicknameCode: '007781' },
            { userId: 'U1', nickname: '미나', nicknameCode: '000003' },
          ],
        }),
    })
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    fireEvent.click(screen.getByRole('menuitem', { name: '시청자 목록' }))
    const dialog = screen.getByRole('dialog', { name: '시청자 목록' })

    const rows = await within(dialog).findAllByRole('listitem')
    const rowOf = (name: string) =>
      rows.find((row) => row.querySelector('span')?.textContent === name)
    const me = rowOf('하늘#007781') as HTMLElement
    expect(within(me).getByText('나')).toBeInTheDocument()
    expect(within(me).queryByRole('button')).not.toBeInTheDocument()
    // 남의 줄 메뉴에는 자물쇠 「차단」이 있다.
    const other = rowOf('미나#000003') as HTMLElement
    fireEvent.click(within(other).getByRole('button', { name: /메뉴$/ }))
    expect(menuItems()).toEqual(['차단'])
    expect(lockedBlock()).toHaveAccessibleDescription(LOCKED)
  })
})

describe('비회원 — 잠긴 「차단」', () => {
  async function openMoreMenu() {
    await mountGuest()
    const row = within(log()).getByText('미나 하나')
      .parentElement as HTMLElement
    fireEvent.click(
      within(row).getByRole('button', { name: /^(더 보기|More)$/ }),
    )
    return lockedBlock()
  }

  it('마우스를 올리거나 포커스하면 「로그인하면 차단할 수 있어요」가 보인다', async () => {
    const item = await openMoreMenu()
    const tooltip = screen.getByRole('tooltip', { hidden: true })
    expect(tooltip).toHaveTextContent(LOCKED)
    expect(tooltip).toHaveClass('sr-only')

    fireEvent.mouseEnter(item)
    expect(tooltip).not.toHaveClass('sr-only')
    fireEvent.mouseLeave(item)
    expect(tooltip).toHaveClass('sr-only')

    fireEvent.focus(item)
    expect(tooltip).not.toHaveClass('sr-only')
  })

  it('누르면 메뉴를 닫지 않고 그 자리에 안내와 「로그인」을 펼치고, 차단 확인 창 · 차단 요청은 없다', async () => {
    const item = await openMoreMenu()

    fireEvent.click(item)

    expect(screen.getByRole('menu')).toBeInTheDocument()
    expect(item).toHaveAttribute('aria-expanded', 'true')
    // 펼친 자리는 안내를 이름으로 단 묶음이고, 「로그인」은 그 안의 메뉴 항목이며 포커스를 받는다.
    const group = screen.getByRole('group', { name: LOCKED })
    expect(item).toHaveAttribute('aria-controls', group.id)
    const login = within(group).getByRole('menuitem', { name: '로그인' })
    expect(login).toHaveFocus()
    expect(
      screen.queryByRole('dialog', { name: '사용자 차단' }),
    ).not.toBeInTheDocument()
    expect(
      apiFetch.mock.calls.filter(([, path]) =>
        String(path).startsWith('/v1/blocked-users'),
      ),
    ).toEqual([])
  })

  it('말풍선의 「로그인」은 메뉴를 닫고 보던 방의 웹 페이지를 로그인 창과 함께 연다', async () => {
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    const item = await openMoreMenu()
    fireEvent.click(item)

    fireEvent.click(
      within(screen.getByRole('menu')).getByRole('menuitem', {
        name: '로그인',
      }),
    )

    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
    expect(createTab).toHaveBeenCalledExactlyOnceWith({
      url: 'http://localhost:5173/cowatch/rooms/R?login=1',
    })
  })

  it('키보드 — 포커스한 채 Enter · Space로 말풍선을 연다', async () => {
    const user = userEvent.setup()
    const item = await openMoreMenu()
    item.focus()

    await user.keyboard('{Enter}')
    expect(item).toHaveAttribute('aria-expanded', 'true')
  })

  it('Space로도 말풍선을 연다', async () => {
    const user = userEvent.setup()
    const item = await openMoreMenu()
    item.focus()

    await user.keyboard(' ')
    expect(item).toHaveAttribute('aria-expanded', 'true')
  })

  it('영어 패널이면 안내도 영어다', async () => {
    const { i18n } = await import('@/lib/i18n')
    await act(() => i18n.changeLanguage('en'))
    const item = await openMoreMenu()

    expect(item).toHaveAccessibleName('Block')
    expect(item).toHaveAccessibleDescription('Log in to block people')
    await act(() => i18n.changeLanguage('ko'))
  })
})

describe('비회원 — 잠긴 「차단」을 펼치면 메뉴 위치를 다시 잰다', () => {
  /** 크기 변화 알림을 시험이 직접 보내는 ResizeObserver 대역. */
  function stubResizeObserver(): { notify(): void } {
    const callbacks: (() => void)[] = []
    vi.stubGlobal(
      'ResizeObserver',
      class {
        constructor(callback: () => void) {
          callbacks.push(callback)
        }
        observe() {}
        disconnect() {}
      },
    )
    onTestFinished(() => {
      vi.unstubAllGlobals()
    })
    return { notify: () => act(() => callbacks.forEach((cb) => cb())) }
  }

  it('메시지 「더 보기」 메뉴가 펼쳐져 목록 아래로 넘치면 위로 다시 연다', async () => {
    const observer = stubResizeObserver()
    await mountGuest()
    const row = within(log()).getByText('미나 하나')
      .parentElement as HTMLElement
    fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
    const menu = screen.getByRole('menu')
    expect(menu).toHaveClass('top-[34px]')

    fireEvent.click(lockedBlock())
    // 펼쳐 늘어난 메뉴의 아래 끝이 목록 아래 끝보다 아래다.
    const list = menu.closest('[data-chat-scroll]') as HTMLElement
    vi.spyOn(list, 'getBoundingClientRect').mockReturnValue(
      DOMRect.fromRect({ y: 0, height: 400 }),
    )
    vi.spyOn(menu, 'getBoundingClientRect').mockReturnValue(
      DOMRect.fromRect({ y: 330, height: 160 }),
    )
    observer.notify()

    expect(menu).toHaveClass('bottom-[34px]')
  })

  it('시청자 목록 줄 메뉴(화면 기준)가 펼쳐져 화면 아래로 넘치면 위로 다시 연다', async () => {
    const observer = stubResizeObserver()
    await mountGuest({
      room: () =>
        Response.json({
          roomId: 'R',
          status: 'LIVE',
          host: {
            userId: 'user-host',
            nickname: '방장',
            nicknameCode: '000001',
          },
          members: [
            { userId: 'user-host', nickname: '방장', nicknameCode: '000001' },
            { userId: 'U1', nickname: '미나', nicknameCode: '000003' },
          ],
        }),
    })
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    fireEvent.click(screen.getByRole('menuitem', { name: '시청자 목록' }))
    const dialog = screen.getByRole('dialog', { name: '시청자 목록' })
    await within(dialog).findAllByRole('listitem')
    fireEvent.click(within(dialog).getByRole('button', { name: /미나.*메뉴$/ }))
    const menu = screen.getByRole('menu')
    expect(menu.style.top).not.toBe('')

    fireEvent.click(lockedBlock())
    Object.defineProperty(menu, 'offsetHeight', {
      configurable: true,
      value: window.innerHeight + 1,
    })
    observer.notify()

    expect(menu.style.bottom).not.toBe('')
    expect(menu.style.top).toBe('')
  })
})

describe('곧 끝남 안내와 끝난 화면', () => {
  const CLOSING = '2026-10-29T12:01:00Z'
  const CLOSING_TITLE = '로그인한 참여자가 없어서 곧 방이 끝나요'
  const CLOSING_BODY = '로그인하면 이 방을 이어서 볼 수 있어요'

  /** 참여자 변화분(계약 4-4) — 방장이 나가 회원이 0명이 되면 마감 시각이 실린다. */
  function viewerCount(
    fake: { message(roomId: string, domain: 'room', body: unknown): void },
    memberVersion: number,
    closingAt: string | null,
  ) {
    act(() =>
      fake.message('R', 'room', {
        eventId: `e-vc-${memberVersion}`,
        type: 'room.viewer-count',
        payload: {
          viewerCount: 1,
          memberVersion,
          hostUserId: 'user-host',
          hostVersion: 1,
          joined: [],
          left: [],
          closingAt,
        },
      }),
    )
  }

  const closingNotice = () =>
    screen.queryByRole('status', { name: CLOSING_TITLE })

  it('비회원이고 마감 시각이 있으면 채팅 위에 곧 끝남 안내와 「로그인」이 있고, 안내 카드는 숨는다', async () => {
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    const fake = await mountGuest()
    await findBand()

    viewerCount(fake, 2, CLOSING)

    const notice = closingNotice()
    expect(notice).toHaveTextContent(CLOSING_TITLE + CLOSING_BODY)
    expect(band()).not.toBeInTheDocument()
    // X는 없다.
    expect(
      within(notice as HTMLElement).queryByRole('button', {
        name: '안내 닫기',
      }),
    ).not.toBeInTheDocument()

    fireEvent.click(
      within(notice as HTMLElement).getByRole('button', { name: '로그인' }),
    )
    expect(createTab).toHaveBeenCalledExactlyOnceWith({
      url: 'http://localhost:5173/cowatch/rooms/R?login=1',
    })
  })

  it('마감 시각이 null이 되면 안내가 사라지고 안내 카드가 다시 보인다', async () => {
    const fake = await mountGuest()
    viewerCount(fake, 2, CLOSING)
    expect(closingNotice()).toBeInTheDocument()

    viewerCount(fake, 3, null)

    expect(closingNotice()).not.toBeInTheDocument()
    expect(await findBand()).toHaveTextContent(BAND)
  })

  it('회원에게는 마감 시각이 있어도 안내가 없다', async () => {
    const fake = await mountChat(apiFetch)

    viewerCount(fake, 2, CLOSING)

    expect(closingNotice()).not.toBeInTheDocument()
  })

  it.each([
    {
      who: '비회원',
      account: guest(ME),
      expected: '로그인한 참여자가 없어서 방이 끝났어요',
    },
    { who: '회원', account: signedIn(ME), expected: '방이 끝났어요' },
  ])(
    '$who이 사유 EMPTY_TIMEOUT으로 끝난 방을 보면 끝난 띠가 「$expected」다',
    async ({ account, expected }) => {
      const fake = await mountChat(apiFetch, {}, { account })
      viewerCount(fake, 2, CLOSING)

      act(() =>
        fake.message('R', 'room', {
          eventId: 'e-end',
          type: 'room.ended',
          payload: { reason: 'EMPTY_TIMEOUT' },
        }),
      )
      // 연결은 종료 알림을 나눠 준 뒤 방을 닫는다.
      act(() => closeRoom('R', 'ended'))

      const status = screen
        .getAllByRole('status')
        .find((element) => element.textContent?.includes('끝났어요'))
      expect(status).toHaveTextContent(expected)
      expect(closingNotice()).not.toBeInTheDocument()
    },
  )
})
