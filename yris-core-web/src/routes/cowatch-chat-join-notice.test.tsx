import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  chatSnapshot,
  connectChat,
  envelope,
  HOST,
  ME,
  openChat,
  push,
  ROOM,
} from '@/test/cowatch/chat-screen'
import { preloadCowatchRoutes } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/** 웹 채팅 ⋯ 방 메뉴의 「입장 알림」 스위치(SPEC-FDH-237-join-ui §4 케이스 8~13). */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  vi.restoreAllMocks()
})

const SETTINGS = `*/v1/rooms/${ROOM}/chat-settings`

const failure = () =>
  HttpResponse.json(
    { type: 'internal-error', title: 'internal-error', status: 500 },
    { status: 500 },
  )

/** 내가 방장인 방을 열고 연결한 뒤 ⋯ 시트를 연다. */
async function openSheet({ host = ME } = {}) {
  const user = userEvent.setup()
  await openChat({ snapshot: chatSnapshot({ host }) })
  const socket = await connectChat()
  await user.click(
    await screen.findByRole('button', { name: ko['panel.room.menu'] }),
  )
  const sheet = screen.getByRole('dialog', { name: ko['panel.room.menu'] })
  return { user, socket, sheet }
}

const joinSwitch = (sheet: HTMLElement) =>
  within(sheet).queryByRole('switch', { name: /입장 알림/ })

describe('⋯ 방 메뉴 「입장 알림」', () => {
  it('8 내가 방장이면 스위치 줄이 보이고, 아니면 없다', async () => {
    const { sheet } = await openSheet()
    expect(joinSwitch(sheet)).toBeInTheDocument()
    expect(
      within(sheet).getByText(ko['panel.chat.joinNotice.description']),
    ).toBeVisible()
  })

  it('8 방장이 아니면 스위치 줄이 없다', async () => {
    const { sheet } = await openSheet({ host: HOST })
    expect(joinSwitch(sheet)).not.toBeInTheDocument()
  })

  it('9·13 열면 설정을 읽는다 — 응답 전에는 비활성, 응답 {joinNotice:false} 뒤 꺼짐', async () => {
    server.use(
      http.get(SETTINGS, async () => {
        await delay(50)
        return HttpResponse.json({ joinNotice: false })
      }),
    )
    const { sheet } = await openSheet()
    expect(joinSwitch(sheet)).toBeDisabled()
    await waitFor(() => expect(joinSwitch(sheet)).toBeEnabled())
    expect(joinSwitch(sheet)).not.toBeChecked()
  })

  it('10 켬에서 누르면 바로 꺼지고 응답 전에는 비활성, PUT {joinNotice:false}', async () => {
    const bodies: unknown[] = []
    server.use(
      http.put(SETTINGS, async ({ request }) => {
        bodies.push(await request.json())
        await delay(50)
        return HttpResponse.json({ joinNotice: false })
      }),
    )
    const { user, sheet } = await openSheet()
    await waitFor(() => expect(joinSwitch(sheet)).toBeEnabled())
    expect(joinSwitch(sheet)).toBeChecked()

    await user.click(joinSwitch(sheet) as HTMLElement)

    expect(joinSwitch(sheet)).not.toBeChecked()
    expect(joinSwitch(sheet)).toBeDisabled()
    await waitFor(() => expect(joinSwitch(sheet)).toBeEnabled())
    expect(joinSwitch(sheet)).not.toBeChecked()
    expect(bodies).toEqual([{ joinNotice: false }])
  })

  it('11 저장이 500이면 켬으로 되돌리고 실패 문구를 보인다', async () => {
    server.use(http.put(SETTINGS, failure))
    const { user, sheet } = await openSheet()
    await waitFor(() => expect(joinSwitch(sheet)).toBeEnabled())

    await user.click(joinSwitch(sheet) as HTMLElement)

    expect(await within(sheet).findByRole('alert')).toHaveTextContent(
      ko['panel.chat.cleanbot.saveFailed'],
    )
    expect(joinSwitch(sheet)).toBeChecked()
  })

  it('11 조회가 실패하면 켬으로 두고 실패 문구를 보인다', async () => {
    server.use(http.get(SETTINGS, failure))
    const { sheet } = await openSheet()
    expect(await within(sheet).findByRole('alert')).toHaveTextContent(
      ko['panel.chat.cleanbot.saveFailed'],
    )
    expect(joinSwitch(sheet)).toBeChecked()
  })

  it('12 열린 채 방장이 다른 사람으로 바뀌면 스위치 줄이 사라진다', async () => {
    const { socket, sheet } = await openSheet()
    expect(joinSwitch(sheet)).toBeInTheDocument()

    push(
      socket,
      'room',
      envelope('room.host-changed', 'e1', { host: HOST, hostVersion: 2 }),
    )

    await waitFor(() => expect(joinSwitch(sheet)).not.toBeInTheDocument())
  })
})
