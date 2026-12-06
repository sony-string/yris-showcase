import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { RoomFrame } from '@/components/RoomFrame'
import { roomSnapshotSchema } from '@/schemas/room-snapshot'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { renderInLanguage, roomSnapshot } from '@/test/render-panel'

const store = () => useOpenRoomsStore.getState()

function openRoom(roomId: string, title: string, viewerCount: number) {
  store().show(roomId)
  store().setSnapshot(roomId, roomSnapshot(roomId, title, viewerCount))
}

describe('<RoomFrame />', () => {
  it('show(R) 뒤 setSnapshot(R)이면 머리줄에 제목과 「4명 시청 중」을 보인다 — #46', async () => {
    openRoom('R', '프리렌 3화 같이 봐요', 4)

    render(<RoomFrame menuItems={[]}>본문</RoomFrame>)

    const header = screen.getByRole('banner')
    expect(within(header).getByRole('heading')).toHaveTextContent(
      '프리렌 3화 같이 봐요',
    )
    expect(within(header).getByText('4명 시청 중')).toBeInTheDocument()
  })

  it('setViewerCount(R, 37)이면 「37명 시청 중」·「37 watching」으로 고친다 — #47', async () => {
    openRoom('R', '프리렌 3화 같이 봐요', 4)
    const { unmount } = await renderInLanguage(
      <RoomFrame menuItems={[]}>본문</RoomFrame>,
      'ko',
    )

    act(() => store().setViewerCount('R', 37))
    expect(screen.getByText('37명 시청 중')).toBeInTheDocument()
    unmount()

    await renderInLanguage(<RoomFrame menuItems={[]}>본문</RoomFrame>, 'en')
    expect(screen.getByText('37 watching')).toBeInTheDocument()
  })

  it('보이는 방이 바뀌면 새 방의 제목과 인원 수를 보인다 — #48', async () => {
    openRoom('A', '방 A', 4)
    act(() => store().setViewerCount('A', 37))
    render(<RoomFrame menuItems={[]}>본문</RoomFrame>)

    act(() => openRoom('B', '방 B', 5))
    expect(screen.getByRole('heading')).toHaveTextContent('방 B')
    expect(screen.getByText('5명 시청 중')).toBeInTheDocument()

    act(() => store().show('A'))
    expect(screen.getByRole('heading')).toHaveTextContent('방 A')
    expect(screen.getByText('37명 시청 중')).toBeInTheDocument()
  })

  it('⋮ 메뉴 — 항목이 없으면 버튼이 없고, 「설정」 하나면 버튼 → 메뉴 → onSelect 1회 — #49', async () => {
    const user = userEvent.setup()
    openRoom('R', '방', 4)
    const { unmount } = render(<RoomFrame menuItems={[]}>본문</RoomFrame>)
    expect(
      screen.queryByRole('button', { name: '방 메뉴' }),
    ).not.toBeInTheDocument()
    unmount()

    const onSelect = vi.fn()
    render(
      <RoomFrame menuItems={[{ id: 'settings', label: '설정', onSelect }]}>
        본문
      </RoomFrame>,
    )
    await user.click(screen.getByRole('button', { name: '방 메뉴' }))
    await user.click(await screen.findByRole('menuitem', { name: '설정' }))

    expect(onSelect).toHaveBeenCalledTimes(1)
  })

  it('스냅샷에 모르는 필드(sync·anime·subscribe)가 있어도 검사를 통과하고 세 칸만 읽는다 — #50', () => {
    const raw = {
      roomId: 'R',
      title: '프리렌 3화 같이 봐요',
      viewerCount: 4,
      sync: { playing: true },
      anime: { cowatchTitleId: 17 },
      subscribe: ['/topic/rooms/R/room'],
    }

    const parsed = roomSnapshotSchema.parse(raw)
    store().show('R')
    store().setSnapshot('R', parsed)
    render(<RoomFrame menuItems={[]}>본문</RoomFrame>)

    // 편성 시작 시각은 키가 없는 응답이면 null로 채운다(편성표 이전 cowatch-api).
    expect(parsed).toEqual({ ...raw, scheduledStartsAt: null })
    expect(screen.getByRole('heading')).toHaveTextContent(
      '프리렌 3화 같이 봐요',
    )
    expect(screen.getByText('4명 시청 중')).toBeInTheDocument()
  })

  it('onViewerCountClick이 있으면 「참여자 목록 열기」 버튼이고, 없으면 글자만 그린다 — #71', async () => {
    const user = userEvent.setup()
    openRoom('R', '방', 4)
    const onViewerCountClick = vi.fn()
    const { unmount } = render(
      <RoomFrame menuItems={[]} onViewerCountClick={onViewerCountClick}>
        본문
      </RoomFrame>,
    )

    await user.click(screen.getByRole('button', { name: '참여자 목록 열기' }))
    expect(onViewerCountClick).toHaveBeenCalledTimes(1)
    unmount()

    render(<RoomFrame menuItems={[]}>본문</RoomFrame>)
    expect(
      screen.queryByRole('button', { name: '참여자 목록 열기' }),
    ).not.toBeInTheDocument()
    expect(screen.getByText('4명 시청 중')).toBeInTheDocument()
  })

  it('banner는 머리줄 바로 아래, 싱크 바 위에 그린다 — #72', () => {
    openRoom('R', '방', 4)

    render(
      <RoomFrame
        menuItems={[]}
        banner={<p>방이 끝났어요</p>}
        syncBar={<p>싱크 바</p>}
      >
        본문
      </RoomFrame>,
    )

    const header = screen.getByRole('banner')
    const banner = screen.getByText('방이 끝났어요')
    const syncBar = screen.getByText('싱크 바')
    expect(header.nextElementSibling).toBe(banner)
    expect(banner.nextElementSibling).toBe(syncBar)
  })
})
