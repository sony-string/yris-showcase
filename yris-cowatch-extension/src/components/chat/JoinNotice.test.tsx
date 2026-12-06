import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  ME,
  callsTo,
  deferred,
  log,
  mid,
  mountChat,
  wire,
  type ChatRoutes,
} from '@/test/chat-panel'

/** SPEC-FDH-237-join-ui §4 케이스 1~4 · 8~12 · 17 — 입장 알림 줄과 「방 설정」. */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

const SETTINGS = '/v1/rooms/R/chat-settings'
const joinWire = (n: number, user: string, nick?: string) => ({
  i: mid(n),
  u: user,
  ...(nick ? { n: nick, k: '000173' } : {}),
  t: 'join',
})

describe('입장 알림 줄', () => {
  it('1·3·17 실시간 입장 원소 — 목록 끝에 한 줄, 누를 것·시각 없음', async () => {
    const fake = await mountChat(apiFetch)
    act(() =>
      fake.message('R', 'chat', [
        wire(1, 'U1', '미나', '안녕'),
        joinWire(2, 'U2', '준호'),
      ]),
    )
    const line = within(log()).getByText('준호').closest('p') as HTMLElement
    expect(line).toHaveTextContent('준호 님이 들어왔어요')
    expect(within(line).queryByRole('button')).not.toBeInTheDocument()
    expect(line.querySelector('time')).toBeNull()
    expect(log().lastElementChild).toBe(line)
  })

  it('17 닉네임이 없으면 「알 수 없음」', async () => {
    const fake = await mountChat(apiFetch)
    act(() => fake.message('R', 'chat', [joinWire(1, 'U2')]))
    expect(within(log()).getByText(/님이 들어왔어요/)).toHaveTextContent(
      '알 수 없음 님이 들어왔어요',
    )
  })

  it('2 REST 입장 항목 — 시간순 자리', async () => {
    await mountChat(apiFetch, {
      messages: () =>
        Response.json({
          messages: [
            {
              messageId: mid(1),
              sender: { userId: 'U1', nickname: '미나', nicknameCode: null },
              text: '먼저',
              requestId: null,
              moderation: null,
              kind: null,
            },
            {
              messageId: mid(2),
              sender: { userId: 'U2', nickname: '준호', nicknameCode: null },
              text: null,
              requestId: null,
              moderation: null,
              kind: 'join',
            },
          ],
        }),
    })
    await waitFor(() =>
      expect(within(log()).getByText('준호').closest('p')).toHaveTextContent(
        '준호 님이 들어왔어요',
      ),
    )
    expect(log().lastElementChild).toHaveTextContent('준호 님이 들어왔어요')
  })

  it('4 차단한 사람의 입장 줄은 그리지 않는다', async () => {
    const fake = await mountChat(apiFetch, {
      blocked: () => Response.json({ userIds: ['U2'] }),
    })
    await waitFor(() => expect(callsTo(apiFetch, '/v1/blocked-users')).toBe(1))
    act(() =>
      fake.message('R', 'chat', [
        joinWire(1, 'U2', '준호'),
        joinWire(2, 'U1', '미나'),
      ]),
    )
    await waitFor(() =>
      expect(within(log()).getByText('미나')).toBeInTheDocument(),
    )
    expect(within(log()).queryByText('준호')).not.toBeInTheDocument()
  })
})

describe('방 설정', () => {
  const openMenu = () =>
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
  const openRoomSettings = () => {
    openMenu()
    fireEvent.click(screen.getByRole('menuitem', { name: '방 설정' }))
    return screen.getByRole('switch', { name: '입장 알림' })
  }
  const asHost = (routes: ChatRoutes = {}) =>
    mountChat(apiFetch, routes, { host: ME })

  it('8 방장이 아니면 「방 설정」이 없다', async () => {
    await mountChat(apiFetch)
    openMenu()
    expect(
      screen.queryByRole('menuitem', { name: '방 설정' }),
    ).not.toBeInTheDocument()
  })

  it('8·9 방장 — 「설정」과 「시청자 목록」 사이, 열면 조회 · 응답 전 잠김', async () => {
    const load = deferred()
    await asHost({ roomSettings: () => load.promise })
    openMenu()
    expect(
      screen.getAllByRole('menuitem').map((item) => item.textContent),
    ).toEqual(['방 링크 복사', '설정', '방 설정', '시청자 목록'])
    fireEvent.click(screen.getByRole('menuitem', { name: '방 설정' }))
    const toggle = screen.getByRole('switch', { name: '입장 알림' })
    expect(toggle).toBeDisabled()
    expect(callsTo(apiFetch, SETTINGS)).toBe(1)
    expect(
      screen.getByText('방에 있는 모두에게 똑같이 적용돼요'),
    ).toBeInTheDocument()

    await act(async () => load.resolve(Response.json({ joinNotice: false })))
    expect(toggle).toBeEnabled()
    expect(toggle).toHaveAttribute('aria-checked', 'false')
  })

  it('10 끄기 — 바로 꺼지고 응답 전 잠김, PUT {joinNotice:false}', async () => {
    const save = deferred()
    await asHost({ saveRoomSettings: () => save.promise })
    const toggle = openRoomSettings()
    await waitFor(() => expect(toggle).toBeEnabled())

    fireEvent.click(toggle)
    expect(toggle).toHaveAttribute('aria-checked', 'false')
    expect(toggle).toBeDisabled()
    expect(callsTo(apiFetch, SETTINGS, 'PUT')).toBe(1)

    await act(async () => save.resolve(Response.json({ joinNotice: false })))
    expect(toggle).toBeEnabled()
    expect(toggle).toHaveAttribute('aria-checked', 'false')
  })

  it('11 저장 실패 — 켬으로 되돌리고 실패 문구', async () => {
    await asHost({
      saveRoomSettings: () => new Response(null, { status: 500 }),
    })
    const toggle = openRoomSettings()
    await waitFor(() => expect(toggle).toBeEnabled())
    fireEvent.click(toggle)
    expect(
      await screen.findByText('설정을 저장하지 못했어요. 다시 시도해 주세요'),
    ).toBeInTheDocument()
    expect(toggle).toHaveAttribute('aria-checked', 'true')
  })

  it('12 열린 채 방장이 넘어가면 닫히고 메뉴 항목도 사라진다', async () => {
    const fake = await asHost()
    openRoomSettings()
    act(() =>
      fake.message('R', 'room', {
        eventId: 'e1',
        type: 'room.host-changed',
        payload: {
          host: { userId: 'U2', nickname: '준호', nicknameCode: null },
          hostVersion: 2,
        },
      }),
    )
    expect(
      screen.queryByRole('switch', { name: '입장 알림' }),
    ).not.toBeInTheDocument()
    openMenu()
    expect(
      screen.queryByRole('menuitem', { name: '방 설정' }),
    ).not.toBeInTheDocument()
  })
})
