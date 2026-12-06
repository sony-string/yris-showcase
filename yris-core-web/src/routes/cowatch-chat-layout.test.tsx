import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { THEME_STORAGE_KEY } from '@/lib/cowatch/theme'
import { latestSocket } from '@/test/cowatch/fake-sockets'
import {
  connectChat,
  envelope,
  openChat,
  OTHER,
  push,
  restMessage,
} from '@/test/cowatch/chat-screen'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadCowatchRoutes } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 웹 채팅 화면의 배치·⋯ 방 메뉴·테마(SPEC-FDH-344-chat-web §4 케이스 15·16). 휴대폰 배치는 `(pointer: coarse)`가
 * 맞는 `matchMedia` 스텁으로 본다. 사이트 헤더·푸터·상담 버튼을 숨기는 것은 CSS(`data-page`)라 e2e가 본다.
 */

const VIEWPORT = 'width=device-width, initial-scale=1.0'

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  vi.restoreAllMocks()
  document.head.querySelector('meta[name="viewport"]')?.remove()
})

const log = () => screen.getByRole('log', { name: ko['panel.chat.list'] })
const card = () =>
  screen.getByRole('region', { name: ko['cowatch.chat.card.label'] })
const composer = () =>
  screen.getByRole('textbox', { name: ko['panel.chat.placeholder'] })

/** 문서에서 앞에 있는가. */
function isBefore(first: Element, second: Element): boolean {
  return Boolean(
    first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING,
  )
}

async function openConnected(options: Parameters<typeof openChat>[0] = {}) {
  const app = await openChat(options)
  const socket = await connectChat()
  await within(card()).findByRole('timer')
  return { ...app, socket }
}

describe('휴대폰 배치', () => {
  // 케이스 15
  it('재생 카드와 입력 영역을 채팅 아래에 두고 viewport에 viewport-fit=cover를 켜며, 입력창에 포커스가 있으면 카드를 접었다가 빠지면 펼친다', async () => {
    const user = userEvent.setup()
    const meta = document.createElement('meta')
    meta.name = 'viewport'
    meta.content = VIEWPORT
    document.head.append(meta)
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    await openConnected()

    expect(
      screen.getByRole('heading', {
        level: 1,
        name: /진격의 거인 2기 같이 봐요/,
      }),
    ).toHaveTextContent('3명')
    expect(isBefore(log(), card())).toBe(true)
    expect(isBefore(card(), composer())).toBe(true)
    expect(document.querySelector('[data-page="cowatch-chat"]')).not.toBeNull()
    expect(meta.content).toBe(`${VIEWPORT}, viewport-fit=cover`)

    await user.click(composer())
    expect(within(card()).queryByRole('timer')).not.toBeInTheDocument()
    expect(within(card()).getByText('12:14')).toBeVisible()
    expect(
      within(card()).getByRole('link', {
        name: '넷플릭스에서 12분 14초부터 열기',
      }),
    ).toHaveTextContent(ko['cowatch.chat.card.openShort'])

    await user.click(log())
    expect(within(card()).getByRole('timer')).toHaveTextContent('12:14')
  })

  // 케이스 15
  it('남의 메시지를 0.5초 길게 누르면 닉네임·본문과 「신고」·「차단」·「취소」 시트를 연다', async () => {
    const user = userEvent.setup()
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    await openConnected({
      messages: { messages: [restMessage(1, OTHER, '이 장면 소름이다')] },
    })
    const text = await within(log()).findByText('이 장면 소름이다')
    // 휴대폰 배치는 「•••」 대신 길게 누름이다.
    expect(
      within(log()).queryByRole('button', { name: ko['panel.chat.more'] }),
    ).not.toBeInTheDocument()

    await user.pointer({ keys: '[TouchA>]', target: text })
    const sheet = await screen.findByRole(
      'dialog',
      { name: ko['cowatch.chat.messageMenu'] },
      { timeout: 2000 },
    )
    await user.pointer({ keys: '[/TouchA]', target: text })

    expect(within(sheet).getByText(OTHER.nickname)).toBeVisible()
    expect(within(sheet).getByText(`#${OTHER.nicknameCode}`)).toBeVisible()
    expect(within(sheet).getByText('이 장면 소름이다')).toBeVisible()
    expect(
      within(sheet)
        .getAllByRole('button')
        .map((button) => button.textContent),
    ).toStrictEqual([
      ko['panel.chat.report.menu'],
      ko['panel.chat.block.menu'],
      ko['common.cancel'],
    ])

    await user.click(
      within(sheet).getByRole('button', { name: ko['panel.chat.report.menu'] }),
    )
    expect(
      screen.queryByRole('dialog', { name: ko['cowatch.chat.messageMenu'] }),
    ).not.toBeInTheDocument()
    expect(await screen.findByRole('dialog')).toBeVisible()
  })

  // 케이스 15
  it('뒤로를 누르면 같이보기 목록으로 가고, 연결을 닫고 viewport를 원래 값으로 되돌린다', async () => {
    const user = userEvent.setup()
    const meta = document.createElement('meta')
    meta.name = 'viewport'
    meta.content = VIEWPORT
    document.head.append(meta)
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const { router } = await openConnected()
    const socket = latestSocket()

    await user.click(screen.getByRole('link', { name: ko['panel.toLobby'] }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(socket.closedByClient).toBe(true)
    expect(meta.content).toBe(VIEWPORT)
  })
})

describe('⋯ 방 메뉴 · 테마', () => {
  // 케이스 16
  it.each([
    ['PC 배치', [] as string[]],
    ['휴대폰 배치', [PHONE_LAYOUT_QUERY]],
  ])(
    '%s에서 ⋯를 누르면 클린챗·다크 모드 스위치와 「시청자 목록 3명」 시트가 올라온다',
    async (_label, queries) => {
      const user = userEvent.setup()
      setMatchingMediaQueries(queries)
      await openConnected()

      await user.click(
        screen.getByRole('button', { name: ko['panel.room.menu'] }),
      )

      const sheet = screen.getByRole('dialog', { name: ko['panel.room.menu'] })
      expect(
        within(sheet).getByRole('switch', { name: /클린챗/ }),
      ).toBeChecked()
      expect(
        within(sheet).getByText(ko['panel.chat.cleanbot.description']),
      ).toBeVisible()
      expect(
        within(sheet).getByRole('switch', {
          name: ko['panel.chat.darkMode.name'],
        }),
      ).not.toBeChecked()
      expect(
        within(sheet).getByRole('button', { name: /시청자 목록/ }),
      ).toHaveTextContent('3명')
    },
  )

  // 케이스 16
  it('클린챗 저장이 500이면 시트에 저장 실패 줄을 보인다', async () => {
    const user = userEvent.setup()
    server.use(
      http.put('*/v1/chat/settings/cleanbot', () =>
        HttpResponse.json(
          { type: 'internal-error', title: 'internal-error', status: 500 },
          { status: 500 },
        ),
      ),
    )
    await openConnected()
    await user.click(
      screen.getByRole('button', { name: ko['panel.room.menu'] }),
    )
    const sheet = screen.getByRole('dialog', { name: ko['panel.room.menu'] })

    await user.click(within(sheet).getByRole('switch', { name: /클린챗/ }))

    expect(await within(sheet).findByRole('alert')).toHaveTextContent(
      ko['panel.chat.cleanbot.saveFailed'],
    )
  })

  // 케이스 16
  it('방이 끝난 뒤 ⋯ 시트에는 시청자 목록이 없다', async () => {
    const user = userEvent.setup()
    const { socket } = await openConnected()
    push(socket, 'room', envelope('room.ended', 'e1', { reason: 'HOST_ENDED' }))
    await within(log()).findByText(ko['panel.chat.roomEnded'])

    await user.click(
      screen.getByRole('button', { name: ko['panel.room.menu'] }),
    )

    const sheet = screen.getByRole('dialog', { name: ko['panel.room.menu'] })
    expect(
      within(sheet).getByRole('switch', {
        name: ko['panel.chat.darkMode.name'],
      }),
    ).toBeVisible()
    expect(
      within(sheet).queryByRole('button', { name: /시청자 목록/ }),
    ).not.toBeInTheDocument()
  })

  // 케이스 16
  it('저장값이 없고 기기가 다크면 data-theme=dark를 걸고, 「다크 모드」를 끄면 바로 바꿔 저장하며, 화면을 떠나면 속성을 지운다', async () => {
    const user = userEvent.setup()
    setMatchingMediaQueries(['(prefers-color-scheme: dark)'])
    const { router } = await openConnected()
    expect(document.documentElement).toHaveAttribute('data-theme', 'dark')

    await user.click(
      screen.getByRole('button', { name: ko['panel.room.menu'] }),
    )
    const sheet = screen.getByRole('dialog', { name: ko['panel.room.menu'] })
    const darkMode = within(sheet).getByRole('switch', {
      name: ko['panel.chat.darkMode.name'],
    })
    expect(darkMode).toBeChecked()
    await user.click(darkMode)

    expect(document.documentElement).toHaveAttribute('data-theme', 'light')
    expect(darkMode).not.toBeChecked()
    expect(window.localStorage.getItem(THEME_STORAGE_KEY)).toBe('light')

    await user.keyboard('{Escape}')
    await user.click(screen.getByRole('link', { name: ko['panel.toLobby'] }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(document.documentElement).not.toHaveAttribute('data-theme')
  })
})
