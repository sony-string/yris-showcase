import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/lib/i18n'
import { PanelStandIn } from '@/test/PanelStandIn'
import {
  JUNHO,
  MINWOO,
  NEWCOMER,
  R,
  S,
  enter,
  hostChanged,
  openRooms,
  snapshotOf,
  startTestbed,
  viewerCount,
} from '@/test/room-testbed'

const countButton = () =>
  screen.getByRole('button', { name: '참여자 목록 열기' })
const listPanel = (count = 4) =>
  screen.queryByRole('region', { name: `참여자 ${count}명` })
const rowLabels = (panel: HTMLElement) =>
  within(panel)
    .getAllByRole('listitem')
    .map((item) => item.textContent)

afterEach(() => {
  vi.restoreAllMocks()
})

describe('<MemberListPanel />', () => {
  it('인원 수 버튼을 두 번 누르면 판이 열렸다 닫히고 제목은 「참여자 4명」이다 — #28', async () => {
    const user = userEvent.setup()
    await startTestbed('U3')
    enter(R)
    render(<PanelStandIn />)

    await user.click(countButton())
    expect(listPanel()).toBeInTheDocument()
    expect(
      within(listPanel() as HTMLElement).getByRole('heading'),
    ).toHaveTextContent('참여자 4명')
    await user.click(countButton())

    expect(listPanel()).not.toBeInTheDocument()
  })

  it('줄은 「민우#001233」에 방장 표시, 영표 줄에 「나」를 단다 — #29', async () => {
    const user = userEvent.setup()
    await startTestbed('U3')
    enter(R)
    render(<PanelStandIn />)

    await user.click(countButton())

    expect(rowLabels(listPanel() as HTMLElement)).toEqual([
      '민우#001233방장',
      '영표#000412나',
      '의현#007781',
      '준호#000077',
    ])
  })

  it('비회원이어도 내 줄에 「나」를 단다', async () => {
    const user = userEvent.setup()
    await startTestbed({ state: 'guest', uid: 'U3' })
    enter(R)
    render(<PanelStandIn />)

    await user.click(countButton())

    expect(rowLabels(listPanel() as HTMLElement)).toContain('영표#000412나')
  })

  it('내가 방장이면 내 줄에 「방장」과 「나」가 함께 붙고, 닉네임이 없으면 「알 수 없음」만, 코드가 없으면 닉네임만이다 — #29', async () => {
    const user = userEvent.setup()
    await startTestbed('U1')
    enter(
      R,
      snapshotOf(R, {
        members: [
          MINWOO,
          { userId: 'U8', nickname: null, nicknameCode: '000008' },
          { userId: 'U9', nickname: '코드없음', nicknameCode: null },
        ],
      }),
    )
    render(<PanelStandIn />)

    await user.click(countButton())

    expect(rowLabels(listPanel(3) as HTMLElement)).toEqual([
      '민우#001233방장나',
      '코드없음내보내기',
      '알 수 없음내보내기',
    ])
  })

  it('판이 열린 채 변화분이 오면 닫지 않고 의현·U5를 보이고 준호를 지운다 — #30', async () => {
    const user = userEvent.setup()
    const { realtime } = await startTestbed('U3')
    enter(R)
    render(<PanelStandIn />)
    await user.click(countButton())

    act(() =>
      realtime.emit(R, viewerCount(53, { joined: [NEWCOMER], left: ['U2'] })),
    )

    const panel = listPanel() as HTMLElement
    expect(panel).toBeInTheDocument()
    expect(rowLabels(panel)).toEqual([
      '민우#001233방장',
      '영표#000412나',
      '의현#007781',
      '하늘#005555',
    ])
  })

  it('판이 열린 채 방장이 준호로 바뀌면 준호가 맨 위에 방장 표시로 온다 — #31', async () => {
    const user = userEvent.setup()
    const { realtime } = await startTestbed('U3')
    enter(R)
    render(<PanelStandIn />)
    await user.click(countButton())

    act(() => realtime.emit(R, hostChanged(JUNHO, 4)))

    expect(rowLabels(listPanel() as HTMLElement)[0]).toBe('준호#000077방장')
  })

  it.each(['Esc', '바깥 누름', '닫기', 'show S'] as const)(
    '판 닫기 %s — 판이 닫히고 포커스가 인원 수 버튼으로 돌아간다 — #32',
    async (how) => {
      const user = userEvent.setup()
      await startTestbed('U3')
      enter(S)
      enter(R)
      render(<PanelStandIn />)
      await user.click(countButton())
      await user.click(screen.getByText('민우'))
      expect(listPanel()).toBeInTheDocument()

      if (how === 'Esc') await user.keyboard('{Escape}')
      if (how === '바깥 누름') await user.click(screen.getByText('채팅 자리'))
      if (how === '닫기')
        await user.click(screen.getByRole('button', { name: '닫기' }))
      if (how === 'show S') act(() => openRooms().show(S))

      expect(screen.queryByRole('region', { name: /^참여자/ })).toBeNull()
      expect(countButton()).toHaveFocus()
    },
  )

  it('누르는 사이 판에서 빠진 요소를 눌러도(확인 창 「취소」처럼) 바깥 누름으로 보지 않는다 — #32', async () => {
    const user = userEvent.setup()
    await startTestbed('U3')
    enter(R)
    render(<PanelStandIn />)
    await user.click(countButton())
    const gone = document.createElement('button')
    gone.addEventListener('click', () => gone.remove())
    ;(listPanel() as HTMLElement).append(gone)

    await user.click(gone)

    expect(listPanel()).toBeInTheDocument()
  })

  it('스냅샷 members가 빈 배열·v0이면 「참여자를 불러오는 중」을 보인다 — #33', async () => {
    const user = userEvent.setup()
    await startTestbed('U3')
    enter(R, snapshotOf(R, { members: [], memberVersion: 0 }))
    render(<PanelStandIn />)

    await user.click(countButton())

    expect(screen.getByText('참여자를 불러오는 중')).toBeInTheDocument()
  })

  it('패널 언어가 en이면 판 제목 「4 in room」과 「Host」·「Me」다 — #34', async () => {
    const user = userEvent.setup()
    await startTestbed('U3')
    enter(R)
    await i18n.changeLanguage('en')
    render(<PanelStandIn />)

    await user.click(
      screen.getByRole('button', { name: 'Open participant list' }),
    )

    const panel = screen.getByRole('region', { name: '4 in room' })
    expect(within(panel).getByText('Host')).toBeInTheDocument()
    expect(within(panel).getByText('Me')).toBeInTheDocument()
  })
})
