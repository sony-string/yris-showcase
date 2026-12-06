import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { mountChat } from '@/test/chat-panel'
import { roomSnapshot } from '@/test/render-panel'

/**
 * 케이스 32를 실제 P01 조립(`PanelBody`)으로 — `ChatRoom`이 `key=roomId`라 보이는 방이 바뀌면 머리줄과
 * 인원 수 버튼이 새로 그려진다. 대역(`PanelStandIn`)은 머리줄을 다시 쓰므로 이 갈래를 못 본다.
 */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

const rooms = () => useOpenRoomsStore.getState()
const countButton = () =>
  screen.getByRole('button', { name: '참여자 목록 열기' })
const listPanel = () => screen.queryByRole('region', { name: /^참여자/ })

/** 방 S를 R 뒤에 연다 — 보이는 방은 R 그대로. */
function openBehind(roomId: string) {
  act(() => {
    rooms().show(roomId)
    rooms().setSnapshot(roomId, roomSnapshot(roomId, '던전밥 1화', 2))
    rooms().show('R')
  })
}

describe('<MemberListPanel /> 실제 P01 조립', () => {
  it.each(['Esc', '바깥 누름', 'show S'] as const)(
    '판 닫기 %s — 판이 닫히고 포커스가 지금 보이는 인원 수 버튼으로 간다 — #32',
    async (how) => {
      const user = userEvent.setup()
      await mountChat(apiFetch)
      openBehind('S')
      await user.click(countButton())
      await user.click(within(listPanel() as HTMLElement).getByText('하늘'))
      expect(listPanel()).toBeInTheDocument()

      if (how === 'Esc') await user.keyboard('{Escape}')
      if (how === '바깥 누름') await user.click(screen.getByRole('log'))
      if (how === 'show S') act(() => rooms().show('S'))

      expect(listPanel()).toBeNull()
      if (how === 'show S') expect(screen.getByText('던전밥 1화')).toBeVisible()
      await waitFor(() => expect(countButton()).toHaveFocus())
    },
  )
})
