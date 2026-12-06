import {
  act,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { server } from '@/mocks/server'
import { KICK_TIMEOUT_MS } from '@/lib/room/kick'
import { flushMicrotasks } from '@/test/fake-chrome'
import { PanelStandIn } from '@/test/PanelStandIn'
import { SIGNED_OUT, writeAccount } from '@/test/render-panel'
import {
  JUNHO,
  R,
  enter,
  hostChanged,
  startTestbed,
  viewerCount,
} from '@/test/room-testbed'

const KICK_URL = 'http://localhost:8082/v1/rooms/r_R/kick'
const JUNHO_TITLE = '준호#000077님을 내보낼까요?'
const FAILED = '내보내지 못했어요. 다시 시도해 주세요'

type Responder = () => Response | Promise<Response>

/** 내보내기 요청을 차례대로 답하고 받은 요청을 모은다. 모자라면 마지막 답을 되풀이한다. */
function mockKick(...responders: Responder[]) {
  const requests: Request[] = []
  server.use(
    http.post(KICK_URL, ({ request }) => {
      requests.push(request.clone())
      const responder =
        responders[Math.min(requests.length - 1, responders.length - 1)] ??
        (() => new HttpResponse(null, { status: 200 }))
      return responder()
    }),
  )
  return requests
}

const ok: Responder = () => new HttpResponse(null, { status: 200 })
const problem =
  (status: number, type: string): Responder =>
  () =>
    HttpResponse.json({ type, title: 'Error', status }, { status })

/** 채팅 닉네임 메뉴와 같은 확인 창(`KickConfirmModal`) — 이름은 「내보내기 확인」, 제목이 대상 이름을 보인다. */
const dialog = () => screen.queryByRole('dialog', { name: '내보내기 확인' })
const listPanel = () => screen.queryByRole('region', { name: /^참여자/ })
const junhoRow = () =>
  screen
    .queryAllByRole('listitem')
    .find((item) => item.textContent.startsWith('준호#000077')) ?? null
const junhoKick = () =>
  screen.getByRole('button', { name: '준호#000077 내보내기' })

/** Esc — 크롬은 키 입력 뒤 열린 `<dialog>`에 `cancel`을 보낸다(jsdom은 보내지 않아 직접 보낸다). */
async function pressEscape(user: ReturnType<typeof userEvent.setup>) {
  await user.keyboard('{Escape}')
  const open = dialog()
  if (open) fireEvent(open, new Event('cancel', { cancelable: true }))
}

/** 나를 U1(방장)로 두고 판을 열어 준호 줄의 「내보내기」를 누른다. */
async function openJunhoDialog() {
  const user = userEvent.setup()
  const bed = await startTestbed('U1')
  enter(R)
  render(<PanelStandIn />)
  await user.click(screen.getByRole('button', { name: '참여자 목록 열기' }))
  await user.click(junhoKick())
  expect(dialog()).toBeInTheDocument()
  return { user, bed }
}

const confirmButton = () =>
  within(dialog() as HTMLElement).getByRole('button', { name: '내보내기' })

afterEach(() => {
  vi.restoreAllMocks()
})

describe('<KickConfirmDialog />', () => {
  it('나 U1이면 다른 세 줄에만 「내보내기」가 있고 내 줄엔 없다 — #35', async () => {
    const user = userEvent.setup()
    await startTestbed('U1')
    enter(R)
    const { unmount } = render(<PanelStandIn />)
    await user.click(screen.getByRole('button', { name: '참여자 목록 열기' }))

    const kicks = screen.getAllByRole('button', { name: / 내보내기$/ })
    expect(kicks.map((button) => button.getAttribute('aria-label'))).toEqual([
      '영표#000412 내보내기',
      '의현#007781 내보내기',
      '준호#000077 내보내기',
    ])
    // 줄 「내보내기」는 작게(높이 32 · 글자 13) — 이슈 #32, P28 확인 창의 44px 버튼과 따로다.
    for (const kick of kicks) expect(kick).toHaveClass('h-8', 'text-[13px]')
    unmount()
  })

  it('나 U3이면 「내보내기」가 없다 — #35', async () => {
    const user = userEvent.setup()
    await startTestbed('U3')
    enter(R)
    render(<PanelStandIn />)
    await user.click(screen.getByRole('button', { name: '참여자 목록 열기' }))

    expect(screen.queryAllByRole('button', { name: / 내보내기$/ })).toEqual([])
  })

  it('U1이 준호 「내보내기」를 누르면 「준호#000077님을 내보낼까요?」 창이 열리고 「취소」에 포커스가 간다 — #36', async () => {
    await openJunhoDialog()

    const open = within(dialog() as HTMLElement)
    expect(open.getByRole('heading')).toHaveTextContent(JUNHO_TITLE)
    expect(
      open.getByText('이 방이 끝날 때까지 다시 들어올 수 없어요.'),
    ).toBeInTheDocument()
    expect(open.getByRole('button', { name: '취소' })).toHaveFocus()
  })

  it.each(['취소', 'Esc'] as const)(
    '확인 창에서 %s면 요청 없이 창만 닫고 준호가 남으며 포커스는 준호 「내보내기」로 돌아간다 — #37',
    async (how) => {
      const requests = mockKick(ok)
      const { user } = await openJunhoDialog()

      if (how === '취소') {
        await user.click(
          within(dialog() as HTMLElement).getByRole('button', { name: '취소' }),
        )
      } else {
        await pressEscape(user)
      }

      expect(dialog()).toBeNull()
      expect(listPanel()).toBeInTheDocument()
      expect(requests).toHaveLength(0)
      expect(junhoRow()).toBeInTheDocument()
      expect(junhoKick()).toHaveFocus()
    },
  )

  it('「내보내기」에 서버가 200이면 요청 1건을 보내고 창을 닫고 준호 줄을 뺀다 — #38', async () => {
    const requests = mockKick(ok)
    const { user } = await openJunhoDialog()

    await user.click(confirmButton())

    await waitFor(() => expect(dialog()).toBeNull())
    expect(requests).toHaveLength(1)
    const [request] = requests
    expect(request?.method).toBe('POST')
    expect(request?.headers.get('content-type')).toBe('application/json')
    expect(await request?.json()).toEqual({ userId: 'U2' })
    expect(junhoRow()).toBeNull()
  })

  it('응답 전에는 두 버튼이 잠겨 다시 눌러도·Esc를 눌러도 요청 1건에 창이 그대로다 — #39', async () => {
    let release: () => void = () => {}
    const requests = mockKick(
      () =>
        new Promise<Response>((resolve) => {
          release = () => resolve(new HttpResponse(null, { status: 200 }))
        }),
    )
    const { user } = await openJunhoDialog()

    await user.click(confirmButton())
    await waitFor(() => expect(requests).toHaveLength(1))
    expect(confirmButton()).toBeDisabled()
    expect(
      within(dialog() as HTMLElement).getByRole('button', { name: '취소' }),
    ).toBeDisabled()
    await user.click(confirmButton())
    await pressEscape(user)
    // 딤(::backdrop)을 누르면 대상이 dialog 자신이다.
    fireEvent.click(dialog() as HTMLElement)

    expect(requests).toHaveLength(1)
    expect(dialog()).toBeInTheDocument()
    await act(async () => release())
    await waitFor(() => expect(dialog()).toBeNull())
  })

  it('첫 응답이 503 server-busy면 창을 닫고 목록 판에 실패 알림을 보이며, 준호 「내보내기」를 다시 눌러 200이면 준호 줄이 빠진다 — #40', async () => {
    const requests = mockKick(problem(503, 'server-busy'), ok)
    const { user } = await openJunhoDialog()

    await user.click(confirmButton())
    const alert = await within(listPanel() as HTMLElement).findByRole('alert')
    expect(alert).toHaveTextContent(FAILED)
    expect(dialog()).toBeNull()
    expect(junhoRow()).toBeInTheDocument()
    expect(junhoKick()).toHaveFocus()

    await user.click(junhoKick())
    expect(screen.queryByRole('alert')).toBeNull()
    await user.click(confirmButton())

    await waitFor(() => expect(dialog()).toBeNull())
    expect(requests).toHaveLength(2)
    expect(junhoRow()).toBeNull()
    expect(screen.queryByRole('alert')).toBeNull()
    expect(listPanel()).toHaveFocus()
  })

  it('실패 알림이 보이는 판은 Esc로 닫히고, 다시 열면 알림이 없다 — #40', async () => {
    mockKick(problem(503, 'server-busy'))
    const { user } = await openJunhoDialog()
    await user.click(confirmButton())
    expect(await screen.findByRole('alert')).toHaveTextContent(FAILED)

    await pressEscape(user)
    expect(listPanel()).toBeNull()
    await user.click(screen.getByRole('button', { name: '참여자 목록 열기' }))

    expect(listPanel()).toBeInTheDocument()
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('fetch가 실패하면 창을 닫고 실패 알림을 보이며 준호가 남는다 — #41', async () => {
    mockKick(() => HttpResponse.error())
    const { user } = await openJunhoDialog()

    await user.click(confirmButton())

    expect(await screen.findByRole('alert')).toHaveTextContent(FAILED)
    expect(dialog()).toBeNull()
    expect(junhoRow()).toBeInTheDocument()
  })

  it('응답 없이 10초가 지나면 창을 닫고 실패 알림을 보이며 준호가 남는다 — #41', async () => {
    const timeout = new AbortController()
    const timeoutSpy = vi
      .spyOn(AbortSignal, 'timeout')
      .mockReturnValue(timeout.signal)
    mockKick(() => new Promise<Response>(() => {}))
    const { user } = await openJunhoDialog()

    await user.click(confirmButton())
    await flushMicrotasks()
    expect(screen.queryByText(FAILED)).toBeNull()
    act(() => timeout.abort(new DOMException('시간 초과', 'TimeoutError')))

    expect(await screen.findByRole('alert')).toHaveTextContent(FAILED)
    expect(dialog()).toBeNull()
    expect(timeoutSpy).toHaveBeenCalledWith(KICK_TIMEOUT_MS)
    expect(KICK_TIMEOUT_MS).toBe(10_000)
    expect(junhoRow()).toBeInTheDocument()
  })

  it.each([
    { status: 403, slug: 'not-host', no: '#42' },
    { status: 403, slug: 'not-a-member', no: '#43' },
    { status: 409, slug: 'room-ended', no: '#44' },
    { status: 404, slug: 'room-not-found', no: '#44' },
  ])(
    '$status $slug면 문구 없이 창을 닫고 requestSnapshot을 1회 부른다 — $no',
    async ({ status, slug }) => {
      mockKick(problem(status, slug))
      const { user, bed } = await openJunhoDialog()

      await user.click(confirmButton())

      await waitFor(() => expect(dialog()).toBeNull())
      expect(screen.queryByText(FAILED)).toBeNull()
      expect(bed.realtime.requestSnapshotCalls).toEqual([R])
    },
  )

  it('422 cannot-kick-self면 창을 닫고 실패 알림을 보이며 console.warn을 1회 남긴다 — #45', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    mockKick(problem(422, 'cannot-kick-self'))
    const { user } = await openJunhoDialog()

    await user.click(confirmButton())

    expect(await screen.findByRole('alert')).toHaveTextContent(FAILED)
    expect(dialog()).toBeNull()
    expect(warn).toHaveBeenCalledTimes(1)
  })

  it('요청이 AccountUnavailableError로 끝나면 요청 0건에 창을 닫고 실패 문구가 없다 — #46', async () => {
    const requests = mockKick(ok)
    const { user, bed } = await openJunhoDialog()
    bed.setTokenResponse({ state: 'signed-out' })

    await user.click(confirmButton())

    await waitFor(() => expect(dialog()).toBeNull())
    expect(requests).toHaveLength(0)
    expect(screen.queryByText(FAILED)).toBeNull()
  })

  it('창이 열린 채 계정이 signed-out이 되면 요청 없이 닫힌다 — #46', async () => {
    const requests = mockKick(ok)
    await openJunhoDialog()

    await act(() => writeAccount(SIGNED_OUT))
    await flushMicrotasks()

    expect(dialog()).toBeNull()
    expect(requests).toHaveLength(0)
    expect(screen.queryByText(FAILED)).toBeNull()
  })

  it('창이 열린 채 방장이 준호로 바뀌면 요청 없이 닫히고 「내보내기」가 사라진다 — #47', async () => {
    const requests = mockKick(ok)
    const { bed } = await openJunhoDialog()

    act(() => bed.realtime.emit(R, hostChanged(JUNHO, 4)))

    expect(dialog()).toBeNull()
    expect(requests).toHaveLength(0)
    expect(screen.queryAllByRole('button', { name: / 내보내기$/ })).toEqual([])
  })

  it('창이 열린 채 v53 left U2가 오면 요청 없이 닫힌다 — #48', async () => {
    const requests = mockKick(ok)
    const { bed } = await openJunhoDialog()

    act(() => bed.realtime.emit(R, viewerCount(53, { left: [JUNHO.userId] })))

    expect(dialog()).toBeNull()
    expect(requests).toHaveLength(0)
  })
})
