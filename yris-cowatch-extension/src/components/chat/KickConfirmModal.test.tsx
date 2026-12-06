import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  ME,
  callsTo,
  deferred,
  log,
  mountChat,
  wire,
  type ChatRoutes,
} from '@/test/chat-panel'

/** PRD-FDH-253 US-3 수용기준 2 — 방장이 채팅 메시지의 닉네임을 골라 내보낸다(확인 창은 FDH-234 P28). */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

const KICK = '/v1/rooms/R/kick'

async function hostWithJunho(routes: ChatRoutes = {}) {
  const fake = await mountChat(apiFetch, routes, { host: ME })
  act(() =>
    fake.message('R', 'chat', [
      wire(1, 'U2', '준호', '결말 알려줄까'),
      wire(2, ME, '하늘', '하지 마'),
    ]),
  )
  return fake
}

const openProfile = (nickname: string) =>
  fireEvent.click(within(log()).getByRole('button', { name: nickname }))

const kickItem = () => screen.queryByRole('menuitem', { name: '내보내기' })

describe('채팅 닉네임에서 내보내기', () => {
  it('38 방장이면 남의 프로필 메뉴 끝에 「방장」 묶음의 「내보내기」가 있다', async () => {
    await hostWithJunho()
    openProfile('준호')
    const menu = screen.getByRole('menu')
    expect(within(menu).getByText('방장')).toBeInTheDocument()
    expect(within(menu).getAllByRole('menuitem').at(-1)).toHaveTextContent(
      '내보내기',
    )
  })

  it('38 방장이 아니면 없다', async () => {
    const fake = await mountChat(apiFetch)
    act(() => fake.message('R', 'chat', [wire(1, 'U2', '준호', 'a')]))
    openProfile('준호')
    expect(screen.getByRole('menu')).toBeInTheDocument()
    expect(kickItem()).not.toBeInTheDocument()
  })

  it('38 방장이 바뀌면 사라지고, 다시 방장이 되면 생긴다', async () => {
    const fake = await hostWithJunho()
    const hostChanged = (
      userId: string,
      eventId: string,
      hostVersion: number,
    ) =>
      act(() =>
        fake.message('R', 'room', {
          eventId,
          type: 'room.host-changed',
          payload: {
            host: { userId, nickname: 'x', nicknameCode: null },
            hostVersion,
          },
        }),
      )
    hostChanged('U2', 'e1', 2)
    openProfile('준호')
    expect(kickItem()).not.toBeInTheDocument()
    fireEvent.keyDown(document, { key: 'Escape' })

    hostChanged(ME, 'e2', 3)
    openProfile('준호')
    expect(kickItem()).toBeInTheDocument()
  })

  it('38 방이 끝나면 없다', async () => {
    const fake = await hostWithJunho()
    act(() => fake.message('R', 'room', { eventId: 'e9', type: 'room.ended' }))
    openProfile('준호')
    expect(kickItem()).not.toBeInTheDocument()
  })

  it('40 「내보내기」 → 확인 창 「준호#000173님을 내보낼까요?」 → 확인하면 강퇴 API를 부르고 닫힌다', async () => {
    const kicked: unknown[] = []
    await hostWithJunho({
      kick: (body) => {
        kicked.push(body)
        return new Response(null, { status: 200 })
      },
    })
    openProfile('준호')
    fireEvent.click(screen.getByRole('menuitem', { name: '내보내기' }))
    const dialog = screen.getByRole('dialog', { name: '내보내기 확인' })
    expect(
      within(dialog).getByText('준호#000173님을 내보낼까요?'),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText('이 방이 끝날 때까지 다시 들어올 수 없어요.'),
    ).toBeInTheDocument()
    expect(within(dialog).getByRole('button', { name: '취소' })).toHaveFocus()

    fireEvent.click(within(dialog).getByRole('button', { name: '내보내기' }))
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(kicked).toEqual([{ userId: 'U2' }])
  })

  it('41 「취소」는 요청 없이 닫는다', async () => {
    await hostWithJunho()
    openProfile('준호')
    fireEvent.click(screen.getByRole('menuitem', { name: '내보내기' }))
    fireEvent.click(screen.getByRole('button', { name: '취소' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(callsTo(apiFetch, KICK, 'POST')).toBe(0)
  })

  it('42 보내는 중엔 버튼을 잠그고 Esc·딤 누름으로 닫히지 않는다', async () => {
    const pending = deferred()
    await hostWithJunho({ kick: () => pending.promise })
    openProfile('준호')
    fireEvent.click(screen.getByRole('menuitem', { name: '내보내기' }))
    const dialog = screen.getByRole('dialog')
    fireEvent.click(within(dialog).getByRole('button', { name: '내보내기' }))
    expect(
      within(dialog).getByRole('button', { name: '내보내기' }),
    ).toBeDisabled()
    expect(within(dialog).getByRole('button', { name: '취소' })).toBeDisabled()
    fireEvent(dialog, new Event('cancel', { cancelable: true }))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    // 딤(::backdrop)을 누르면 대상이 dialog 자신이다
    fireEvent.click(dialog)
    expect(screen.getByRole('dialog')).toBeInTheDocument()

    await act(async () => pending.resolve(new Response(null, { status: 200 })))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('43 실패(5xx)면 창을 연 채 「내보내지 못했어요. 다시 시도해 주세요」, 다시 누르면 다시 보낸다', async () => {
    let status = 503
    await hostWithJunho({ kick: () => new Response(null, { status }) })
    openProfile('준호')
    fireEvent.click(screen.getByRole('menuitem', { name: '내보내기' }))
    fireEvent.click(screen.getByRole('button', { name: '내보내기' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      '내보내지 못했어요. 다시 시도해 주세요',
    )

    status = 200
    fireEvent.click(screen.getByRole('button', { name: '내보내기' }))
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(callsTo(apiFetch, KICK, 'POST')).toBe(2)
  })

  it.each(['not-host', 'not-a-member', 'room-ended', 'room-not-found'])(
    '44 방장·참여·방 상태가 어긋나면(%s) 문구 없이 닫는다',
    async (slug) => {
      await hostWithJunho({
        kick: () => Response.json({ type: slug }, { status: 403 }),
      })
      openProfile('준호')
      fireEvent.click(screen.getByRole('menuitem', { name: '내보내기' }))
      fireEvent.click(screen.getByRole('button', { name: '내보내기' }))
      await waitFor(() =>
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
      )
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    },
  )
})
