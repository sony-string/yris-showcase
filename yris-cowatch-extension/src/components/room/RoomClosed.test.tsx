import { act, render, renderHook, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { i18n } from '@/lib/i18n'
import { onRoomClosed, useRoomFrameProps } from '@/lib/room/room-state'
import { useRoomStateStore } from '@/stores/room-state-store'
import { PanelStandIn } from '@/test/PanelStandIn'
import {
  R,
  S,
  enter,
  openRooms,
  roomEnded,
  startTestbed,
} from '@/test/room-testbed'

const KICKED_TITLE = '방장이 이 방에서 내보냈어요'
const ENDED_TITLE = '방이 끝났어요'
const DETACH = { type: 'player/detach' }

/** P30 — 제목이 이름인 status 영역(Astryx 버튼도 status 알림 자리를 둔다). */
const band = (name = ENDED_TITLE) => screen.getByRole('status', { name })

/** 판을 열고 준호 확인 창까지 띄운다(나 = 방장 U1). */
async function openListAndDialog(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: '참여자 목록 열기' }))
  await user.click(screen.getByRole('button', { name: '준호#000077 내보내기' }))
  expect(useRoomStateStore.getState().kickDialog).not.toBeNull()
}

function expectListAndDialogClosed() {
  expect(useRoomStateStore.getState()).toMatchObject({
    listOpen: false,
    kickDialog: null,
  })
  expect(screen.queryByRole('region', { name: /^참여자/ })).toBeNull()
  expect(screen.queryByRole('dialog')).toBeNull()
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('<KickedScreen />', () => {
  it('보이는 R에 onRoomGone kicked·event면 본문이 P29가 되고 판·창이 닫힌다 — #49', async () => {
    const user = userEvent.setup()
    const { realtime } = await startTestbed('U1')
    enter(R)
    render(<PanelStandIn />)
    await openListAndDialog(user)

    act(() => realtime.emitGone(R, { reason: 'kicked', source: 'event' }))

    expect(
      screen.getByRole('region', { name: KICKED_TITLE }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '같이보기 목록으로' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('채팅 자리')).toBeNull()
    expectListAndDialogClosed()
  })

  it('「같이보기 목록으로」를 누르면 웹 /cowatch를 새 탭으로 1회 열고 P29는 그대로다 — #53', async () => {
    const user = userEvent.setup()
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    const { realtime } = await startTestbed('U3')
    enter(R)
    render(<PanelStandIn />)
    act(() => realtime.emitGone(R, { reason: 'kicked', source: 'event' }))

    await user.click(screen.getByRole('button', { name: '같이보기 목록으로' }))

    expect(createTab).toHaveBeenCalledTimes(1)
    expect(createTab).toHaveBeenCalledWith({
      url: 'http://localhost:5173/cowatch',
    })
    expect(
      screen.getByRole('region', { name: KICKED_TITLE }),
    ).toBeInTheDocument()
  })

  it('P29는 53 뒤에도 그대로이고, show S면 S의 P01이 되며 R을 1회 뺀다 — #54', async () => {
    const user = userEvent.setup()
    const bed = await startTestbed('U3')
    enter(S)
    enter(R)
    render(<PanelStandIn />)
    act(() => bed.realtime.emitGone(R, { reason: 'kicked', source: 'event' }))
    await user.click(screen.getByRole('button', { name: '같이보기 목록으로' }))
    expect(
      screen.getByRole('region', { name: KICKED_TITLE }),
    ).toBeInTheDocument()

    act(() => openRooms().show(S))

    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(
      '프리렌 같이 봐요',
    )
    expect(screen.getByText('채팅 자리')).toBeInTheDocument()
    expect(bed.removes).toHaveBeenCalledTimes(1)
    expect(bed.removes).toHaveBeenCalledWith(R)
    expect(openRooms().rooms.map((room) => room.roomId)).toEqual([S])
  })

  it('P29 맨 끝에도 이용약관 · 개인정보처리방침 링크가 있고 누르면 새 탭으로 연다', async () => {
    const user = userEvent.setup()
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    const { realtime } = await startTestbed('U3')
    enter(R)
    render(<PanelStandIn />)
    act(() => realtime.emitGone(R, { reason: 'kicked', source: 'event' }))

    const shown = screen.getByRole('region', { name: KICKED_TITLE })
    const links = within(shown).getByRole('navigation', {
      name: '약관과 정책',
    })
    expect(shown.lastElementChild).toBe(links)
    await user.click(within(links).getByRole('link', { name: '이용약관' }))

    expect(createTab).toHaveBeenCalledWith({
      url: 'http://localhost:5173/policies/terms?lang=ko',
    })
    expect(
      within(links).getByRole('link', { name: '개인정보처리방침' }),
    ).toHaveAttribute(
      'href',
      'http://localhost:5173/policies/privacy-policy?lang=ko',
    )
  })

  it('패널 언어가 en이면 강퇴 안내는 「The host removed you from this room」이다 — #65', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    await i18n.changeLanguage('en')
    render(<PanelStandIn />)

    act(() => realtime.emitGone(R, { reason: 'kicked', source: 'event' }))

    expect(
      screen.getByRole('region', {
        name: 'The host removed you from this room',
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Back to watch parties' }),
    ).toBeInTheDocument()
  })
})

describe('<EndedBand />', () => {
  it('보이는 R에 onRoomGone ended·event면 머리줄 아래 P30을 두고 싱크 바·채팅 자리는 그대로이며 판·창이 닫힌다 — #56', async () => {
    const user = userEvent.setup()
    const { realtime } = await startTestbed('U1')
    enter(R)
    render(<PanelStandIn />)
    await openListAndDialog(user)

    act(() => realtime.emitGone(R, { reason: 'ended', source: 'event' }))

    const p30 = band()
    expect(p30).toHaveTextContent(ENDED_TITLE)
    expect(p30).toHaveTextContent('같이보기 목록으로')
    // P30 버튼만 작게(높이 32 · 글자 13) — P27·P29의 44px 버튼과 따로다.
    const toLobby = within(p30).getByRole('button', {
      name: '같이보기 목록으로',
    })
    expect(toLobby).toHaveClass('h-8', 'text-[13px]')
    expect(screen.getByRole('banner').nextElementSibling).toContainElement(p30)
    expect(screen.getByText('싱크 바 자리')).toBeInTheDocument()
    expect(screen.getByText('채팅 자리')).toBeInTheDocument()
    expectListAndDialogClosed()

    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    await user.click(toLobby)
    expect(createTab).toHaveBeenCalledTimes(1)
    expect(createTab).toHaveBeenCalledWith({
      url: 'http://localhost:5173/cowatch',
    })
  })

  it.each(['EMPTY_TIMEOUT', null])(
    'room.ended 사유 %s도 같은 P30 문구다 — #60',
    async (reason) => {
      const { realtime } = await startTestbed('U3')
      enter(R)
      render(<PanelStandIn />)

      act(() => {
        realtime.emit(R, roomEnded(reason))
        realtime.emitGone(R, { reason: 'ended', source: 'event' })
      })

      expect(band()).toHaveTextContent(ENDED_TITLE)
    },
  )

  it('종료 뒤 useRoomFrameProps에는 onViewerCountClick이 없고 「내보내기」도 없다 — #61', async () => {
    const { realtime } = await startTestbed('U1')
    enter(R)
    render(<PanelStandIn />)

    act(() => realtime.emitGone(R, { reason: 'ended', source: 'event' }))
    const { result } = renderHook(() => useRoomFrameProps(R))

    expect(result.current.onViewerCountClick).toBeUndefined()
    expect(result.current.banner).toBeDefined()
    expect(
      screen.queryByRole('button', { name: '참여자 목록 열기' }),
    ).toBeNull()
    expect(screen.queryAllByRole('button', { name: / 내보내기$/ })).toEqual([])
  })

  it('56 뒤 show S면 S의 P01이 되고 R을 1회 뺀다 — #64', async () => {
    const bed = await startTestbed('U3')
    enter(S)
    enter(R)
    render(<PanelStandIn />)
    act(() => bed.realtime.emitGone(R, { reason: 'ended', source: 'event' }))
    expect(band()).toHaveTextContent(ENDED_TITLE)

    act(() => openRooms().show(S))

    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(
      '프리렌 같이 봐요',
    )
    expect(screen.queryByRole('status', { name: ENDED_TITLE })).toBeNull()
    expect(bed.removes).toHaveBeenCalledTimes(1)
    expect(bed.removes).toHaveBeenCalledWith(R)
  })

  it('패널 언어가 en이면 종료 띠는 「This room has ended」이다 — #65', async () => {
    const { realtime } = await startTestbed('U3')
    enter(R)
    await i18n.changeLanguage('en')
    render(<PanelStandIn />)

    act(() => realtime.emitGone(R, { reason: 'ended', source: 'event' }))

    expect(band('This room has ended')).toBeInTheDocument()
  })
})

describe('closeRoom — 보이지 않는 방', () => {
  it.each([
    { reason: 'kicked', no: '#63' },
    { reason: 'ended', no: '#70' },
  ] as const)(
    '목록 S·R에서 R이 $reason로 닫히면 S 화면은 그대로이고 R은 1~4단계 뒤 안내 없이 빠진다 — $no',
    async ({ reason }) => {
      const bed = await startTestbed('U3')
      enter(R)
      enter(S)
      render(<PanelStandIn />)
      const closedSubscriber = vi.fn()
      onRoomClosed(R, closedSubscriber)

      act(() => bed.realtime.emitGone(R, { reason, source: 'event' }))

      expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(
        '프리렌 같이 봐요',
      )
      expect(screen.queryByRole('status', { name: ENDED_TITLE })).toBeNull()
      expect(screen.queryByRole('region', { name: KICKED_TITLE })).toBeNull()
      expect(bed.playerSend).toHaveBeenCalledWith(R, DETACH)
      expect(bed.forgets).toHaveBeenCalledWith(R)
      expect(bed.removes).toHaveBeenCalledTimes(1)
      expect(bed.removes).toHaveBeenCalledWith(R)
      expect(bed.marks).not.toHaveBeenCalled()
      expect(closedSubscriber).toHaveBeenCalledWith(reason)
      const [closedOrder] = closedSubscriber.mock.invocationCallOrder
      const [detachOrder] = bed.playerSend.mock.invocationCallOrder
      const [forgetOrder] = bed.forgets.mock.invocationCallOrder
      const [removeOrder] = bed.removes.mock.invocationCallOrder
      expect(closedOrder).toBeLessThan(detachOrder ?? 0)
      expect(detachOrder).toBeLessThan(forgetOrder ?? 0)
      expect(forgetOrder).toBeLessThan(removeOrder ?? 0)
      expect(openRooms().rooms.map((room) => room.roomId)).toEqual([S])
    },
  )
})
