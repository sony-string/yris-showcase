import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { RejoinWaitScreen } from '@/components/handoff/RejoinWaitScreen'
import { openWebRoomLogin } from '@/lib/handoff/web-lobby'
import { installHandoffChrome, type HandoffChrome } from '@/test/fake-handoff'
import { renderInLanguage } from '@/test/render-panel'

/**
 * 웹 로그인 뒤 보던 방에 다시 참여하기를 기다리는 대기 화면 — 문구(방 제목 있음 · 없음)와 「YRIS 탭으로 가기」.
 * 상태 전이(언제 이 화면이 뜨는가)는 `lib/handoff/room-picker.test.tsx` 「비회원」.
 */

let chrome: HandoffChrome

beforeEach(() => {
  chrome = installHandoffChrome()
  // 패널은 창 1의 넷플릭스 탭 7에 붙어 있다.
  chrome.addTab(7, { windowId: 1, active: true })
})

/** 띠의 「로그인」을 누른 것처럼 그 방의 웹 로그인 탭을 열고, 열린 탭 번호를 돌려준다. */
async function openLoginTab(roomId: string): Promise<number> {
  openWebRoomLogin(roomId)
  await new Promise((resolve) => setTimeout(resolve, 0))
  const created = await chrome.tabsCreate.mock.results[0]?.value
  const tabId = (created as { id?: number } | undefined)?.id
  if (tabId === undefined) throw new Error('로그인 탭이 열리지 않았다')
  return tabId
}

describe('<RejoinWaitScreen />', () => {
  it('방 제목이 있으면 따로 한 줄(굵게)이고, 문장은 조사 없이 「이 방으로 돌아와요」다', () => {
    render(<RejoinWaitScreen roomId="R" title="하늘의 방" />)

    const region = screen.getByRole('region', { name: '로그인했어요' })
    expect(region).toHaveTextContent(
      '로그인했어요하늘의 방열린 YRIS 탭에서 「참여하기」를 누르면 이 방으로 돌아와요',
    )
    expect(screen.getByText('하늘의 방')).toHaveClass('font-bold')
  })

  it('방 제목이 없으면 제목 줄이 없다', () => {
    render(<RejoinWaitScreen roomId="R" title={null} />)

    expect(
      screen.getByRole('region', { name: '로그인했어요' }),
    ).toHaveTextContent(
      '로그인했어요열린 YRIS 탭에서 「참여하기」를 누르면 이 방으로 돌아와요',
    )
  })

  it('영어 패널이면 영역 이름·문구가 영어이고 방 제목은 따로 한 줄이다', async () => {
    await renderInLanguage(
      <RejoinWaitScreen roomId="R" title="Frieren night" />,
      'en',
    )

    expect(
      screen.getByRole('region', { name: "You're logged in" }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: "You're logged in" }),
    ).toBeInTheDocument()
    expect(screen.getByText('Frieren night')).toHaveClass('font-bold')
    expect(
      screen.getByText(
        'Press Join in the open YRIS tab to return to this room',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Go to YRIS tab' }),
    ).toBeInTheDocument()
  })

  it('「YRIS 탭으로 가기」는 「로그인」으로 열었던 그 탭으로 옮기고 그 창을 앞으로 가져온다', async () => {
    const loginTabId = await openLoginTab('R')
    chrome.tabsCreate.mockClear()
    render(<RejoinWaitScreen roomId="R" title="방 R" />)

    await userEvent.click(
      screen.getByRole('button', { name: 'YRIS 탭으로 가기' }),
    )

    expect(chrome.tabsUpdate).toHaveBeenCalledExactlyOnceWith(loginTabId, {
      active: true,
    })
    expect(chrome.windowsUpdate).toHaveBeenCalledWith(1, { focused: true })
    expect(chrome.tabsCreate).not.toHaveBeenCalled()
  })

  it('그 탭이 닫혔으면 그 방 페이지를 로그인 창 없이 새 탭으로 연다', async () => {
    const loginTabId = await openLoginTab('R')
    await chrome.tabsRemove(loginTabId)
    chrome.tabsCreate.mockClear()
    render(<RejoinWaitScreen roomId="R" title="방 R" />)

    await userEvent.click(
      screen.getByRole('button', { name: 'YRIS 탭으로 가기' }),
    )

    expect(chrome.tabsCreate).toHaveBeenCalledExactlyOnceWith({
      url: 'http://localhost:5173/cowatch/rooms/R',
    })
  })

  it('다른 방의 로그인 탭이거나 기억이 없으면 그 방 페이지를 새 탭으로 연다', async () => {
    await openLoginTab('S')
    chrome.tabsCreate.mockClear()
    chrome.tabsUpdate.mockClear()
    render(<RejoinWaitScreen roomId="R" title={null} />)

    await userEvent.click(
      screen.getByRole('button', { name: 'YRIS 탭으로 가기' }),
    )

    expect(chrome.tabsUpdate).not.toHaveBeenCalled()
    expect(chrome.tabsCreate).toHaveBeenCalledExactlyOnceWith({
      url: 'http://localhost:5173/cowatch/rooms/R',
    })
  })
})
