import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetSlackNotifySettingsMocks } from '@/mocks/slack-notify-settings-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * Slack 알림 화면 (SPEC-FDH-300 §2 스위치 화면 · §3 admin-web · §4 케이스 16).
 *
 * 목은 서버처럼 경로마다 값 하나를 메모리에 들고 돈다(`mocks/slack-notify-settings-handlers.ts`) — 처음은 꺼짐이다.
 * 보내는 동안·불러오는 동안을 보려는 케이스는 응답을 붙잡아 두는 핸들러를 앞에 얹는다.
 */

const CHAT_URL = '*/v1/cowatch-settings/chat-slack-notify'
const ROOM_URL = '*/v1/cowatch-settings/room-slack-notify'
const JOIN_URL = '*/v1/cowatch-settings/join-slack-notify'
const SIGNUP_URL = '*/v1/core-settings/signup-slack-notify'

const CHAT = '같이보기 채팅 알림'
const ROOM = '같이보기 방 생성·종료 알림'
const JOIN = '같이보기 방 참여 알림'
const SIGNUP = '회원가입 알림'

const CHAT_DESCRIPTION =
  '켜면 같이보기 채팅이 올 때마다 Slack 채널에 방 정보(방 제목·작품·회차)를 보냅니다. 끄면 1분 안에 멈춥니다.'
const ROOM_DESCRIPTION =
  '켜면 같이보기 방이 열리고 닫힐 때마다 Slack 채널에 방 정보를 보냅니다. 끄면 1분 안에 멈춥니다.'
const JOIN_DESCRIPTION =
  '켜면 같이보기 방에 새 참여가 생길 때마다 Slack 채널에 방 정보와 접속 수를 보냅니다. 참여자 정보는 보내지 않습니다. 끄면 1분 안에 멈춥니다.'
const SIGNUP_DESCRIPTION =
  '켜면 회원가입이 있을 때마다 Slack 채널에 알립니다. 가입자 정보는 보내지 않습니다. 끄면 1분 안에 멈춥니다.'

beforeEach(() => {
  resetSlackNotifySettingsMocks()
})

/** 풀어 줄 때까지 응답을 붙잡아 두는 문. */
function gate() {
  let open!: () => void
  const opened = new Promise<void>((resolve) => {
    open = resolve
  })
  return { open, opened }
}

function slackSwitch(name: string) {
  return screen.findByRole('switch', { name })
}

async function renderLoaded() {
  await renderAppWithSession({ initialPath: '/slack-notify' })
  const chat = await slackSwitch(CHAT)
  const signup = await slackSwitch(SIGNUP)
  for (const toggle of [
    chat,
    signup,
    await slackSwitch(ROOM),
    await slackSwitch(JOIN),
  ]) {
    await waitFor(() => expect(toggle).toBeEnabled())
  }
  return { chat, signup }
}

describe('Slack 알림 스위치', () => {
  it('화면이 열리면 스위치 네 개를 두고, 불러오는 동안 잠갔다가 불러온 현재 값을 스위치마다 보인다', async () => {
    const loading = gate()
    server.use(
      http.get(CHAT_URL, async () => {
        await loading.opened
        return HttpResponse.json({ enabled: true })
      }),
    )
    await renderAppWithSession({ initialPath: '/slack-notify' })

    const chat = await slackSwitch(CHAT)
    const signup = await slackSwitch(SIGNUP)
    expect(chat).toBeDisabled()
    expect(chat).toHaveAccessibleDescription(CHAT_DESCRIPTION)
    expect(await slackSwitch(ROOM)).toHaveAccessibleDescription(
      ROOM_DESCRIPTION,
    )
    expect(await slackSwitch(JOIN)).toHaveAccessibleDescription(
      JOIN_DESCRIPTION,
    )
    expect(signup).toHaveAccessibleDescription(SIGNUP_DESCRIPTION)
    expect(screen.getAllByRole('switch')).toHaveLength(4)
    // 스위치마다 따로 불러온다 — 채팅이 붙잡혀 있어도 회원가입은 먼저 풀린다.
    await waitFor(() => expect(signup).toBeEnabled())
    expect(signup).not.toBeChecked()

    loading.open()

    await waitFor(() => expect(chat).toBeEnabled())
    expect(chat).toBeChecked()
  })

  it.each([
    { name: CHAT, url: CHAT_URL },
    { name: ROOM, url: ROOM_URL },
    { name: JOIN, url: JOIN_URL },
    { name: SIGNUP, url: SIGNUP_URL },
  ])(
    '$name 스위치를 누르면 바꾼 값을 그 경로로 보내고, 보내는 동안 잠갔다가 응답 값으로 맞춘다',
    async ({ name, url }) => {
      const user = userEvent.setup()
      const bodies: unknown[] = []
      const saving = gate()
      // 본문을 적고 응답을 붙잡아 두기만 한다 — 응답은 목의 기본 핸들러(메모리 값)가 낸다.
      server.use(
        http.put(url, async ({ request }) => {
          bodies.push(await request.clone().json())
          await saving.opened
        }),
      )
      await renderLoaded()
      const toggle = await slackSwitch(name)
      expect(toggle).not.toBeChecked()

      await user.click(toggle)

      await waitFor(() => expect(bodies).toStrictEqual([{ enabled: true }]))
      // 보내는 동안은 보낸 값을 보이되 누를 수 없다.
      await waitFor(() => expect(toggle).toBeDisabled())
      expect(toggle).toBeChecked()

      saving.open()

      await waitFor(() => expect(toggle).toBeEnabled())
      expect(toggle).toBeChecked()
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    },
  )

  it('케이스 16 — 변경이 500이면 그 스위치만 이전 값으로 되돌리고 그 자리에 오류 문구를 보인다', async () => {
    const user = userEvent.setup()
    server.use(
      http.put(SIGNUP_URL, () => new HttpResponse(null, { status: 500 })),
    )
    const { chat, signup } = await renderLoaded()

    await user.click(signup)

    const area = screen.getByRole('region', { name: SIGNUP })
    expect(await within(area).findByRole('alert')).toHaveTextContent(
      '설정을 바꾸지 못했습니다. 다시 시도해 주세요.',
    )
    expect(signup).not.toBeChecked()
    expect(signup).toBeEnabled()
    expect(
      within(screen.getByRole('region', { name: CHAT })).queryByRole('alert'),
    ).not.toBeInTheDocument()
    expect(chat).toBeEnabled()
  })

  it('조회에 실패하면 그 자리에 오류 문구와 다시 시도 버튼을 보이고, 다시 시도하면 스위치를 보인다', async () => {
    const user = userEvent.setup()
    server.use(
      http.get(CHAT_URL, () => new HttpResponse(null, { status: 500 }), {
        once: true,
      }),
    )
    await renderAppWithSession({ initialPath: '/slack-notify' })

    expect(await screen.findByText('불러오지 못했습니다')).toBeInTheDocument()
    expect(screen.queryByRole('switch', { name: CHAT })).not.toBeInTheDocument()
    expect(await slackSwitch(SIGNUP)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: `${CHAT} 다시 시도` }))

    const toggle = await slackSwitch(CHAT)
    await waitFor(() => expect(toggle).toBeEnabled())
    expect(toggle).not.toBeChecked()
  })
})
