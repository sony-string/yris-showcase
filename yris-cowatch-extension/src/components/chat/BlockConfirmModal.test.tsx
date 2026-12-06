import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  ME,
  arrangeRoom,
  becomeReady,
  bodiesTo,
  callsTo,
  deferred,
  input,
  log,
  mid,
  mountChat,
  routeApi,
  wire,
  type ChatRoutes,
} from '@/test/chat-panel'
import { roomSnapshot, signedIn, writeAccount } from '@/test/render-panel'

/** SPEC-FDH-243-block-ui §4 C 케이스 12~14 · 16~19 · 21 · 23 · 24 — 차단 목록·메뉴·확인 모달. */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

const settle = () => act(async () => {})

/** REST 최근 메시지 항목(계약 1-3). */
const rest = (n: number, userId: string, nickname: string, text: string) => ({
  messageId: mid(n),
  sender: { userId, nickname, nicknameCode: '000173' },
  text,
  requestId: null,
  moderation: 'clean',
})

async function mountWith(routes: ChatRoutes = {}) {
  const fake = await mountChat(apiFetch, routes)
  act(() =>
    fake.message('R', 'chat', [
      wire(1, 'U1', '미나', '미나 하나'),
      wire(2, 'U2', '준호', '준호 하나'),
      wire(3, 'U2', '준호', '준호 둘'),
    ]),
  )
  return fake
}

/** 준호 첫 행의 「•••」 → 「차단」. */
function openBlock() {
  const row = within(log()).getByText('준호 하나').parentElement as HTMLElement
  fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
  fireEvent.click(screen.getByRole('menuitem', { name: '차단' }))
  return screen.getByRole('dialog', { name: '사용자 차단' })
}

/** P01 본문의 「불러오는 중」·재시도 문구 자리. */
const loadingLine = async () =>
  within(await screen.findByRole('region', { name: 'P01' })).findByRole(
    'status',
  )

const menuItems = () =>
  within(screen.getByRole('menu'))
    .getAllByRole('menuitem')
    .map((item) => item.textContent)

describe('차단 목록 불러오기', () => {
  it('12 받기 전엔 「불러오는 중」·행 없음·입력창 잠김 — 받은 뒤에도 차단한 사람 행은 없다', async () => {
    const blocked = deferred()
    const fake = await mountChat(
      apiFetch,
      {
        blocked: () => blocked.promise,
        messages: () =>
          Response.json({
            messages: [
              rest(1, 'U1', '미나', '보여요'),
              rest(2, 'U2', '준호', '안 보여요'),
            ],
          }),
      },
      { ready: false },
    )
    expect(await loadingLine()).toHaveTextContent('불러오는 중')
    await becomeReady(apiFetch, fake)
    act(() =>
      fake.message('R', 'chat', [wire(3, 'U2', '준호', '실시간도 안 보여요')]),
    )

    expect(screen.queryByRole('log')).not.toBeInTheDocument()
    expect(input()).toBeDisabled()

    blocked.resolve(Response.json({ userIds: ['U2'] }))
    await screen.findByRole('log')
    expect(within(log()).getByText('보여요')).toBeInTheDocument()
    expect(within(log()).queryByText('준호')).not.toBeInTheDocument()
    expect(input()).toBeEnabled()
  })

  it('13 첫 시도가 실패하면 다시 시도한다는 문구', async () => {
    await mountChat(
      apiFetch,
      { blocked: () => new Response(null, { status: 503 }) },
      { ready: false },
    )
    expect(
      await screen.findByText('채팅을 불러오지 못했어요. 다시 시도하고 있어요'),
    ).toBeInTheDocument()
    expect(input()).toBeDisabled()
  })

  it('23 계정이 바뀌면 처음부터 다시 받는다', async () => {
    await mountWith()
    const second = deferred()
    routeApi(apiFetch, { blocked: () => second.promise })

    // 골격은 계정이 바뀌면 연 방을 비운다 — 새 계정으로 방을 다시 연다.
    await act(() => writeAccount(signedIn('user-other')))
    await waitFor(() => expect(callsTo(apiFetch, '/v1/blocked-users')).toBe(2))
    act(() => arrangeRoom())
    expect(await loadingLine()).toHaveTextContent('불러오는 중')
    second.resolve(Response.json({ userIds: [] }))
    await screen.findByRole('log')
    expect(callsTo(apiFetch, '/v1/blocked-users')).toBe(2)
  })
})

describe('차단 메뉴', () => {
  it('14 남의 행은 두 메뉴에 「차단」, 내 행·알림 줄엔 없음 — 방이 끝나도 「차단」은 남는다', async () => {
    const fake = await mountWith()
    act(() => fake.message('R', 'chat', [wire(4, ME, '하늘', '내 글')]))

    const row = within(log()).getByText('미나 하나')
      .parentElement as HTMLElement
    fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
    expect(menuItems()).toEqual(['신고', '차단'])
    fireEvent.keyDown(document, { key: 'Escape' })
    fireEvent.click(within(log()).getByRole('button', { name: '미나' }))
    expect(menuItems()).toEqual(['신고', '차단'])
    fireEvent.keyDown(document, { key: 'Escape' })

    const mine = within(log()).getByText('내 글').parentElement as HTMLElement
    expect(within(mine).queryByRole('button')).not.toBeInTheDocument()

    act(() =>
      fake.message('R', 'room', {
        eventId: 'e9',
        type: 'room.ended',
        payload: { reason: null },
      }),
    )
    const notice = within(log()).getByText('방이 종료됐어요')
    expect(within(notice).queryByRole('button')).not.toBeInTheDocument()
    fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
    expect(menuItems()).toEqual(['차단'])
  })
})

describe('확인 모달', () => {
  it('16 차단하면 모달이 닫히고 그 사람 행이 모두 사라진다 — 뒤에 온 것도 · 요청 본문에 지금 방', async () => {
    const fake = await mountWith()
    const dialog = openBlock()
    expect(within(dialog).getByText('#000173')).toBeInTheDocument()
    expect(within(dialog).getByText(/님을 차단할까요\?/)).toBeInTheDocument()
    expect(within(dialog).getByRole('button', { name: '취소' })).toHaveFocus()

    fireEvent.click(within(dialog).getByRole('button', { name: '차단' }))
    await settle()
    expect(bodiesTo(apiFetch, '/v1/blocked-users/U2', 'PUT')).toEqual([
      { roomId: 'R' },
    ])
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(within(log()).queryByText('준호 하나')).not.toBeInTheDocument()
    expect(within(log()).queryByText('준호 둘')).not.toBeInTheDocument()
    expect(within(log()).getByText('미나 하나')).toBeInTheDocument()

    act(() => fake.message('R', 'chat', [wire(9, 'U2', '준호', '준호 셋')]))
    expect(within(log()).queryByText('준호 셋')).not.toBeInTheDocument()
  })

  it('17 실패면 모달에 안내, 행 그대로, 「차단」을 다시 누르면 다시 보낸다', async () => {
    await mountWith({ block: () => new Response(null, { status: 503 }) })
    const dialog = openBlock()
    fireEvent.click(within(dialog).getByRole('button', { name: '차단' }))
    await settle()
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      '차단하지 못했어요. 연결을 확인하고 다시 눌러 주세요.',
    )
    expect(within(log()).getByText('준호 하나')).toBeInTheDocument()
    fireEvent.click(within(dialog).getByRole('button', { name: '차단' }))
    await settle()
    expect(callsTo(apiFetch, '/v1/blocked-users/U2', 'PUT')).toBe(2)
  })

  it('18 가득 참이면 안내와 「닫기」만, 행 그대로', async () => {
    await mountWith({ block: () => new Response(null, { status: 409 }) })
    const dialog = openBlock()
    fireEvent.click(within(dialog).getByRole('button', { name: '차단' }))
    await settle()
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      '차단 목록이 가득 찼어요. 지금은 더 차단할 수 없어요.',
    )
    expect(
      within(dialog)
        .getAllByRole('button')
        .map((b) => b.getAttribute('aria-label') ?? b.textContent),
    ).toEqual(['닫기', '닫기'])
    expect(within(log()).getByText('준호 하나')).toBeInTheDocument()
  })

  it('19 요청 중엔 「차단」 비활성', async () => {
    const pending = deferred()
    await mountWith({ block: () => pending.promise })
    const dialog = openBlock()
    fireEvent.click(within(dialog).getByRole('button', { name: '차단' }))
    expect(within(dialog).getByRole('button', { name: '차단' })).toBeDisabled()
  })
})

describe('패널 안 다른 방 · 신고 뒤', () => {
  it('21 다른 방으로 옮겨도 차단이 남고 목록을 다시 받지 않는다', async () => {
    const fake = await mountWith({
      messages: (roomId) =>
        Response.json({
          messages:
            roomId === 'Y'
              ? [
                  rest(10, 'U1', '미나', '방 Y 미나'),
                  rest(11, 'U2', '준호', '방 Y 준호'),
                ]
              : [],
        }),
    })
    const dialog = openBlock()
    fireEvent.click(within(dialog).getByRole('button', { name: '차단' }))
    await settle()

    act(() => {
      const rooms = useOpenRoomsStore.getState()
      rooms.show('Y')
      rooms.setSnapshot('Y', roomSnapshot('Y', '다른 방', 2))
    })
    await becomeReady(apiFetch, fake, 'Y')
    act(() =>
      fake.message('Y', 'chat', [wire(12, 'U2', '준호', '방 Y 실시간')]),
    )
    await waitFor(() =>
      expect(within(log()).getByText('방 Y 미나')).toBeInTheDocument(),
    )
    expect(within(log()).queryByText('방 Y 준호')).not.toBeInTheDocument()
    expect(within(log()).queryByText('방 Y 실시간')).not.toBeInTheDocument()
    expect(callsTo(apiFetch, '/v1/blocked-users')).toBe(1)
  })

  it('24 신고 완료에서 「차단」 — 확인 모달 없이 지금 방을 실어 한 번 보내고 성공이면 행이 사라진다', async () => {
    await mountWith()
    const row = within(log()).getByText('준호 하나')
      .parentElement as HTMLElement
    fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
    fireEvent.click(screen.getByRole('menuitem', { name: '신고' }))
    const report = screen.getByRole('dialog', { name: '메시지 신고' })
    fireEvent.click(within(report).getByRole('radio', { name: '도배' }))
    fireEvent.click(within(report).getByRole('button', { name: '신고' }))
    await settle()

    fireEvent.click(within(report).getByRole('button', { name: '차단' }))
    expect(
      screen.queryByRole('dialog', { name: '사용자 차단' }),
    ).not.toBeInTheDocument()
    await settle()
    expect(bodiesTo(apiFetch, '/v1/blocked-users/U2', 'PUT')).toEqual([
      { roomId: 'R' },
    ])
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(within(log()).queryByText('준호 하나')).not.toBeInTheDocument()
  })
})
