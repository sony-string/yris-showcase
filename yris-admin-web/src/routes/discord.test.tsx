import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { resetDiscordSettingsMocks } from '@/mocks/discord-settings-handlers'
import { server } from '@/mocks/server'
import { resetSlackNotifySettingsMocks } from '@/mocks/slack-notify-settings-handlers'
import { isDiscordInviteUrl } from '@/schemas/discord-settings'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 디스코드 화면 (SPEC-FDH-404 §2 디스코드 메뉴 화면 · §3 admin-web · §4 케이스 21·22).
 *
 * 목은 서버처럼 값 하나를 메모리에 들고 돈다(`mocks/discord-settings-handlers.ts`) — 처음은 링크 없음·스위치 꺼짐.
 * 스위치 동작 자체는 Slack 알림 화면 테스트가 지고, 여기서는 경로만 본다.
 */

const INVITE_URL = '*/v1/cowatch-settings/discord-invite'
const EVENTS_URL = '*/v1/cowatch-settings/discord-events'
const SWITCH = '편성을 디스코드 이벤트로 올리기'
const SAVED = '저장했습니다.'
const SAVE_FAILED = '저장하지 못했습니다. 다시 시도해 주세요.'
const INVALID =
  '디스코드 초대 링크(https://discord.gg/… 또는 https://discord.com/invite/…)를 넣어 주세요.'

beforeEach(() => {
  resetDiscordSettingsMocks()
  resetSlackNotifySettingsMocks()
})

/** PUT 본문을 적기만 하고 응답은 목의 기본 핸들러에 넘긴다. */
function recordPuts() {
  const bodies: unknown[] = []
  server.use(
    http.put(INVITE_URL, async ({ request }) => {
      bodies.push(await request.clone().json())
    }),
  )
  return bodies
}

async function renderLoaded() {
  await renderAppWithSession({ initialPath: '/discord' })
  const input = await screen.findByRole('textbox', { name: '초대 링크' })
  await waitFor(() => expect(input).toBeEnabled())
  return { input, save: screen.getByRole('button', { name: '저장' }) }
}

describe('디스코드 화면', () => {
  it.each([
    {
      typed: ' https://discord.gg/abc ',
      sent: 'https://discord.gg/abc',
      shown: 'https://discord.gg/abc',
    },
    { typed: '', sent: null, shown: '' },
  ])(
    '케이스 21 — 「$typed」를 저장하면 $sent 를 보내고, 저장하는 동안 버튼을 잠갔다가 응답 값으로 입력을 맞추고 「저장했습니다.」를 보인다',
    async ({ typed, sent, shown }) => {
      const user = userEvent.setup()
      server.use(
        http.get(INVITE_URL, () =>
          HttpResponse.json({ inviteUrl: 'https://discord.gg/old' }),
        ),
      )
      let release!: () => void
      const held = new Promise<void>((resolve) => (release = resolve))
      const bodies: unknown[] = []
      server.use(
        http.put(INVITE_URL, async ({ request }) => {
          bodies.push(await request.clone().json())
          await held
        }),
      )
      const { input, save } = await renderLoaded()
      expect(input).toHaveValue('https://discord.gg/old')

      await user.clear(input)
      if (typed !== '') await user.type(input, typed)
      await user.click(save)

      await waitFor(() => expect(bodies).toStrictEqual([{ inviteUrl: sent }]))
      expect(save).toBeDisabled()

      release()

      expect(await screen.findByRole('status')).toHaveTextContent(SAVED)
      expect(input).toHaveValue(shown)
      expect(save).toBeEnabled()
    },
  )

  it('케이스 21 — 저장이 500이면 입력을 그대로 두고 실패 문구를 보인다', async () => {
    const user = userEvent.setup()
    server.use(
      http.put(INVITE_URL, () => new HttpResponse(null, { status: 500 })),
    )
    const { input, save } = await renderLoaded()

    await user.type(input, 'https://discord.gg/abc')
    await user.click(save)

    expect(await screen.findByRole('alert')).toHaveTextContent(SAVE_FAILED)
    expect(input).toHaveValue('https://discord.gg/abc')
    expect(save).toBeEnabled()
  })

  it('케이스 22 — 초대 주소 모양이 아니면 보내지 않고 입력 아래에 형식 안내를 보인다', async () => {
    const user = userEvent.setup()
    const bodies = recordPuts()
    const { input, save } = await renderLoaded()

    await user.type(input, 'https://evil.com/x')
    await user.click(save)

    expect(await screen.findByRole('alert')).toHaveTextContent(INVALID)
    expect(input).toHaveAttribute('aria-invalid', 'true')
    expect(input).toHaveAccessibleDescription(expect.stringContaining(INVALID))
    expect(bodies).toStrictEqual([])
  })

  it('초대 링크 조회가 실패하면 그 자리에 다시 시도를 보이고, 스위치는 따로 불러와 이벤트 경로로 바꾼다', async () => {
    const user = userEvent.setup()
    const switchBodies: unknown[] = []
    server.use(
      http.get(INVITE_URL, () => new HttpResponse(null, { status: 500 })),
      http.put(EVENTS_URL, async ({ request }) => {
        switchBodies.push(await request.clone().json())
      }),
    )
    await renderAppWithSession({ initialPath: '/discord' })

    const inviteArea = screen.getByRole('region', { name: '초대 링크' })
    expect(
      await within(inviteArea).findByRole('button', {
        name: '초대 링크 다시 시도',
      }),
    ).toBeInTheDocument()
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()

    const toggle = await screen.findByRole('switch', { name: SWITCH })
    await waitFor(() => expect(toggle).toBeEnabled())
    await user.click(toggle)

    await waitFor(() => expect(toggle).toBeChecked())
    expect(switchBodies).toStrictEqual([{ enabled: true }])
  })
})

describe('isDiscordInviteUrl (§3 초대 주소 모양)', () => {
  it.each([
    'https://discord.gg/abc',
    'https://discord.gg/hQDDZ5whQG',
    'https://discord.com/invite/abc-12',
    'https://www.discord.com/invite/abc',
  ])('%s 는 받는다', (url) => {
    expect(isDiscordInviteUrl(url)).toBe(true)
  })

  it.each([
    'http://discord.gg/abc',
    'https://evil.com/invite/abc',
    'https://discord.com/abc',
    'https://discord.gg/abc?x=1',
    'https://discord.gg/abc#x',
    'https://discord.gg/a',
    `https://discord.gg/${'a'.repeat(33)}`,
    'https://discord.gg/abc/def',
    '123',
  ])('%s 는 받지 않는다', (url) => {
    expect(isDiscordInviteUrl(url)).toBe(false)
  })
})
