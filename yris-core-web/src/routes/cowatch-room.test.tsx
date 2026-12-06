import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import {
  getMockCowatchRooms,
  MOCK_ROOM_R1_ID,
  MOCK_ROOM_R2_ID,
} from '@/mocks/cowatch-rooms'
import { MOCK_JOIN_CODE, toMockSnapshot } from '@/mocks/cowatch-catalog'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  givenReadyExtension,
  installTestExtension,
  sentOfType,
  setUserActivation,
  setUserAgentData,
} from '@/test/fake-extension'
import { i18n } from '@/lib/i18n'
import { LOGIN_RETURN_STORAGE_KEY } from '@/lib/login-return'
import type { RoomSnapshot, RoomSummary } from '@/schemas/cowatch'
import ko from '@/locales/ko.json'

/**
 * 방 주소 모달 — 링크로 받은 방 주소에 직접 들어온 흐름.
 *
 * 확장은 `window.chrome.runtime.sendMessage` 가짜로, 지원 브라우저 판별·사용자 활성화는 `navigator`
 * 주입으로 흉내 낸다. 넘김이 실제로 확장을 여는지는 확장 스토리와의 통합 검증 몫이다.
 */

interface CapturedRequest {
  method: string
  url: URL
  request: Request
}

const requests: CapturedRequest[] = []

// 테스트 도중 같이보기 라우트로 옮겨 간다 — 그 청크의 첫 로드를 테스트 대기 밖에서 끝낸다.
beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  requests.length = 0
  server.events.on('request:start', ({ request }) => {
    requests.push({
      method: request.method,
      url: new URL(request.url),
      // 본문은 핸들러가 읽어 버린다 — 잡을 때 복제해 둔다.
      request: request.clone(),
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.useRealTimers()
  vi.restoreAllMocks()
})

/** 가짜 타이머를 켠 뒤에만 흘린다 — 입력 단계는 진짜 타이머로 돈다. */
function advanceFakeTimers(ms: number) {
  if (vi.isFakeTimers()) vi.advanceTimersByTime(ms)
}

const roomPath = (roomId: string) => `/cowatch/rooms/${roomId}`

function joinRequests(roomId?: string) {
  return requests.filter(
    ({ method, url }) =>
      method === 'POST' &&
      url.pathname.endsWith('/join') &&
      (roomId === undefined || url.pathname.includes(roomId)),
  )
}

function singleRequests(roomId: string) {
  return requests.filter(
    ({ method, url }) =>
      method === 'GET' && url.pathname === `/v1/rooms/${roomId}`,
  )
}

function mockRoom(roomId: string): RoomSummary {
  const room = getMockCowatchRooms().find(
    (candidate) => candidate.roomId === roomId,
  )
  if (room === undefined) throw new Error(`목에 방 ${roomId}가 없다`)
  return room
}

/** 단건 응답을 덮는다 — 기본 목 스냅샷에서 필드만 바꾼다. */
function useSingleRoom(
  roomId: string,
  overrides: (snapshot: RoomSnapshot) => Record<string, unknown>,
) {
  const base = toMockSnapshot(mockRoom(roomId), { isMember: false })
  server.use(
    http.get(`*/v1/rooms/${roomId}`, () => HttpResponse.json(overrides(base))),
  )
}

function useJoinError(
  status: number,
  type: string,
  extra: Record<string, unknown> = {},
) {
  server.use(
    http.post('*/v1/rooms/:roomId/join', () =>
      HttpResponse.json(
        { type, title: type, status, detail: type, ...extra },
        { status },
      ),
    ),
  )
}

async function openRoom(roomId: string, { signedIn = true } = {}) {
  setMockSignedIn(signedIn)
  return renderApp({ initialPath: roomPath(roomId) })
}

function roomDialog() {
  return screen.findByRole('dialog')
}

function joinButton() {
  return screen.getByRole('button', { name: ko['cowatch.room.join'] })
}

function passwordInput() {
  return screen.getByLabelText(ko['cowatch.join.password'])
}

describe('방 주소 모달 — 공개방', () => {
  it('로그인 사용자가 공개방 주소로 들어오면 로비 위에 방 요약을 보이고 입장하지 않는다', async () => {
    givenReadyExtension()
    useSingleRoom(MOCK_ROOM_R1_ID, (snapshot) => ({
      ...snapshot,
      createdAt: new Date(Date.now() - 12 * 60_000).toISOString(),
    }))
    await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    expect(
      within(dialog).getByRole('heading', {
        name: '진격의 거인 2기 같이 봐요',
      }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        `${i18n.t('cowatch.roomModal.watching', { count: 200 })} · 진격의 거인`,
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(i18n.t('cowatch.room.now', { episode: 5 })),
    ).toBeInTheDocument()
    // 방장은 닉네임만 — 코드는 보이지 않는다.
    expect(
      within(dialog).getByText(
        new RegExp(
          `^${i18n.t('cowatch.room.range', { season: 2, start: 1, end: 12 })} · ${i18n.t('cowatch.roomModal.host', { nickname: '민우' })} · 12분 전 시작$`,
        ),
      ),
    ).toBeInTheDocument()
    expect(within(dialog).queryByText(/#/)).not.toBeInTheDocument()
    expect(
      within(dialog).queryByRole('button', { name: ko['common.close'] }),
    ).not.toBeInTheDocument()
    // 모달 아래 로비가 그대로 있다.
    expect(
      screen.getByRole('heading', { name: ko['cowatch.lobby.title'] }),
    ).toBeInTheDocument()
    expect(joinRequests()).toHaveLength(0)
  })

  it('공개방 「참여하기」는 빈 본문으로 입장하고 확장에 방을 한 번 넘긴 뒤 인계 완료를 보인다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()

    await user.click(joinButton())

    expect(
      await screen.findByRole('button', { name: ko['cowatch.handoff.reopen'] }),
    ).toHaveFocus()
    expect(
      screen.getByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    const [join] = joinRequests(MOCK_ROOM_R1_ID)
    expect(await join?.request.json()).toStrictEqual({})
    expect(sentOfType('open-room')).toStrictEqual([
      expect.objectContaining({
        message: {
          type: 'open-room',
          roomId: MOCK_ROOM_R1_ID,
          ottUrl: expect.stringContaining('https://www.netflix.com/watch/'),
        },
      }),
    ])
  })

  it('이미 참여 중인 공개방도 참여 표시 없이 같은 흐름으로 넘긴다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R1_ID)
    const dialog = await roomDialog()

    expect(within(dialog).queryByText(/참여 중/)).not.toBeInTheDocument()
    await user.click(joinButton())

    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    expect(joinRequests(MOCK_ROOM_R1_ID)).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('응답 지연 중 「참여하기」를 두 번 눌러도 입장 요청은 1회다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    let releaseJoin: () => void = () => {}
    const joined = new Promise<void>((resolve) => {
      releaseJoin = resolve
    })
    server.use(
      http.post('*/v1/rooms/:roomId/join', async () => {
        await joined
        return HttpResponse.json(
          toMockSnapshot(mockRoom(MOCK_ROOM_R1_ID), { isMember: true }),
        )
      }),
    )
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()

    await user.dblClick(joinButton())
    await waitFor(() => expect(joinRequests()).toHaveLength(1))
    expect(joinButton()).toBeDisabled()
    act(() => releaseJoin())

    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    expect(joinRequests()).toHaveLength(1)
  })

  it('확장 확인이 진행 중일 때 누르면 응답 뒤 판정하고, 그 대기 중 두 번 눌러도 입장·넘김은 1회다', async () => {
    const user = userEvent.setup()
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({
      kind: 'reply',
      response: { installed: true, protocolVersion: 4 },
      delayMs: 800,
    })
    // 확인 응답(800ms)을 당길 수 있게 모달이 뜨기 전에 시계를 가짜로 둔다.
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout'],
      shouldAdvanceTime: true,
    })
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()

    await user.click(joinButton())
    await user.click(joinButton())
    expect(joinRequests()).toHaveLength(0)
    await act(() => vi.advanceTimersByTimeAsync(800))

    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('보낼 때 활성화가 식었으면 넘기지 않고 「넷플릭스에서 열기」에 포커스를 두며, 누르면 한 번 넘기고 인계 완료다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()
    setUserActivation(false)

    await user.click(joinButton())

    const openButton = await screen.findByRole('button', {
      name: ko['cowatch.handoff.expired_NETFLIX'],
    })
    expect(openButton).toHaveFocus()
    expect(sentOfType('open-room')).toHaveLength(0)

    await user.click(openButton)

    expect(sentOfType('open-room')).toHaveLength(1)
    expect(
      screen.getByRole('button', { name: ko['cowatch.handoff.reopen'] }),
    ).toHaveFocus()
  })

  it('활성화 판별 API가 없으면 그대로 넘긴다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    setUserActivation(undefined)
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()

    await user.click(joinButton())

    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('인계 완료에서 「패널 다시 열기」는 같은 방·주소를 다시 보낸다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()
    await user.click(joinButton())
    const reopen = await screen.findByRole('button', {
      name: ko['cowatch.handoff.reopen'],
    })

    await user.click(reopen)

    const sent = sentOfType('open-room')
    expect(sent).toHaveLength(2)
    expect(sent[1]?.message).toStrictEqual(sent[0]?.message)
  })

  it('모달에서 입장이 403 kicked면 내보내진 방 안내를 보이고 넘기지 않는다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    useJoinError(403, 'kicked')
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()

    await user.click(joinButton())

    const kicked = await screen.findByRole('dialog', {
      name: ko['cowatch.join.kicked'],
    })
    expect(
      within(kicked).queryByRole('button', { name: ko['cowatch.room.join'] }),
    ).not.toBeInTheDocument()
    expect(
      within(kicked).queryByText('진격의 거인 2기 같이 봐요'),
    ).not.toBeInTheDocument()
    await waitFor(() =>
      expect(
        within(kicked).getByRole('button', {
          name: ko['cowatch.roomModal.toLobby'],
        }),
      ).toHaveFocus(),
    )
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('강퇴된 사람이 방 주소로 들어오면 모달이 뜨고, 참여하기를 누르면 내보내진 방 안내다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    useJoinError(403, 'kicked')
    await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    expect(singleRequests(MOCK_ROOM_R1_ID)).toHaveLength(1)
    await user.click(
      within(dialog).getByRole('button', { name: ko['cowatch.room.join'] }),
    )

    const kicked = await screen.findByRole('dialog', {
      name: ko['cowatch.join.kicked'],
    })
    expect(kicked).toHaveAccessibleDescription(
      `${ko['cowatch.join.kickedHint']}${ko['cowatch.join.kickedSuggest']}`,
    )
    expect(
      within(kicked).queryByRole('button', { name: ko['cowatch.room.join'] }),
    ).not.toBeInTheDocument()
  })

  it.each([
    ['네트워크 단절', () => HttpResponse.error()],
    [
      '500',
      () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'x', status: 500, detail: 'x' },
          { status: 500 },
        ),
    ],
  ])(
    '공개방 입장이 %s로 실패하면 일반 안내를 보이고 포커스를 모달 안 그 안내로 옮긴다',
    async (_label, respond) => {
      const user = userEvent.setup()
      givenReadyExtension()
      server.use(http.post('*/v1/rooms/:roomId/join', respond))
      await openRoom(MOCK_ROOM_R1_ID)
      const dialog = await roomDialog()

      await user.click(joinButton())

      const alert = await within(dialog).findByRole('alert')
      expect(alert).toHaveTextContent(ko['cowatch.error.retryLater'])
      await waitFor(() => expect(alert).toHaveFocus())
      expect(joinButton()).toBeEnabled()
    },
  )

  it('모달에서 입장이 404면 없는 방 화면이다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    useJoinError(404, 'room-not-found')
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()

    await user.click(joinButton())

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.roomModal.notFound'],
      }),
    ).toBeInTheDocument()
  })
})

describe('방 주소 모달 — 비번방', () => {
  it('비참여자 비번방 스냅샷은 가림 필드가 null이어도 비밀번호를 묻고 회차 범위는 보이며 「지금 n화」는 없다', async () => {
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R2_ID)

    const dialog = await roomDialog()
    expect(
      within(dialog).getByText(ko['cowatch.join.privateTitle']),
    ).toBeInTheDocument()
    expect(passwordInput()).toHaveAttribute('type', 'text')
    expect(passwordInput()).toHaveAttribute('autocomplete', 'off')
    expect(passwordInput()).toHaveAttribute('spellcheck', 'false')
    expect(
      within(dialog).getByText(
        `예시 작품 · ${i18n.t('cowatch.room.range', { season: 1, start: 1, end: 3 })} · ${i18n.t('cowatch.roomModal.people', { count: 5 })}`,
      ),
    ).toBeInTheDocument()
    expect(within(dialog).queryByText(/지금/)).not.toBeInTheDocument()
    // 안내 문구의 「방장에게」가 아니라 「방장 닉네임」 조각이 없다.
    expect(within(dialog).queryByText(/방장 \S/)).not.toBeInTheDocument()
  })

  it('비번방 모달에 맞는 비밀번호를 넣고 참여하기를 누르면 숫자뿐인 비밀번호도 문자열로 실어 입장하고 추가 클릭 없이 넘긴다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R2_ID)
    await roomDialog()

    await user.type(passwordInput(), MOCK_JOIN_CODE)
    await user.click(joinButton())

    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    const [join] = joinRequests(MOCK_ROOM_R2_ID)
    const body = (await join?.request.json()) as { joinCode: unknown }
    expect(body).toStrictEqual({ joinCode: '482913' })
    expect(typeof body.joinCode).toBe('string')
    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('비밀번호가 틀리면 입력값을 둔 채 칸에 오류를 표시하고 포커스를 옮기며 넘기지 않는다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    server.use(
      http.post('*/v1/rooms/:roomId/join', async ({ request }) => {
        const body = (await request.json()) as { joinCode?: string }
        return body.joinCode === 'Abc123'
          ? HttpResponse.json(
              toMockSnapshot(mockRoom(MOCK_ROOM_R2_ID), { isMember: true }),
            )
          : HttpResponse.json(
              {
                type: 'join-condition-failed',
                title: 'x',
                status: 403,
                detail: 'x',
              },
              { status: 403 },
            )
      }),
    )
    await openRoom(MOCK_ROOM_R2_ID)
    await roomDialog()

    await user.type(passwordInput(), 'abc123')
    await user.click(joinButton())

    await screen.findByText(ko['cowatch.join.wrong'])
    expect(passwordInput()).toHaveAttribute('aria-invalid', 'true')
    expect(passwordInput()).toHaveAccessibleDescription(
      ko['cowatch.join.wrong'],
    )
    expect(passwordInput()).toHaveFocus()
    expect(passwordInput()).toHaveValue('abc123')
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('비밀번호 칸에서 한글 입력기 조합 중 Enter는 입장을 요청하지 않는다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R2_ID)
    await roomDialog()
    await user.type(passwordInput(), MOCK_JOIN_CODE)

    // 사용자 이벤트 도구는 조합 상태의 키 입력을 만들지 못해 브라우저가 보내는 이벤트를 그대로 싣는다.
    const enter = new KeyboardEvent('keydown', {
      key: 'Enter',
      bubbles: true,
      cancelable: true,
      isComposing: true,
    })
    passwordInput().dispatchEvent(enter)

    expect(enter.defaultPrevented).toBe(true)
    expect(joinRequests()).toHaveLength(0)
  })

  it('형식이 틀린 비밀번호는 입장을 요청하지 않고 틀림 안내를 보인다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R2_ID)
    await roomDialog()

    await user.type(passwordInput(), 'ab1')
    await user.click(joinButton())

    expect(
      await screen.findByText(ko['cowatch.join.wrong']),
    ).toBeInTheDocument()
    expect(joinRequests()).toHaveLength(0)
  })

  it('비밀번호가 비어도 참여하기는 눌리고, 누르면 입장을 요청하지 않고 입력란에 틀림을 달아 포커스를 옮긴다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R2_ID)
    await roomDialog()

    expect(joinButton()).toBeEnabled()
    await user.click(joinButton())

    expect(
      await screen.findByText(ko['cowatch.join.wrong']),
    ).toBeInTheDocument()
    expect(passwordInput()).toHaveAttribute('aria-invalid', 'true')
    await waitFor(() => expect(passwordInput()).toHaveFocus())
    expect(joinRequests()).toHaveLength(0)
  })

  it('이미 참여 중인 비번방 주소도 비밀번호를 다시 묻는다', async () => {
    givenReadyExtension()
    useSingleRoom(MOCK_ROOM_R2_ID, () =>
      toMockSnapshot(mockRoom(MOCK_ROOM_R2_ID), { isMember: true }),
    )
    await openRoom(MOCK_ROOM_R2_ID)

    await roomDialog()
    expect(passwordInput()).toBeInTheDocument()
  })

  it('시도 초과면 안내에 포커스를 두고 입력·버튼을 막았다가 알려준 5초 뒤 다시 연다', async () => {
    const user = userEvent.setup({
      advanceTimers: advanceFakeTimers,
    })
    givenReadyExtension()
    useJoinError(429, 'join-attempts-exceeded', { retryAfterMs: 5_000 })
    await openRoom(MOCK_ROOM_R2_ID)
    await roomDialog()
    await user.type(passwordInput(), MOCK_JOIN_CODE)
    // 조회 라이브러리의 알림도 setTimeout을 쓴다 — 진짜 시간과 함께 흐르게 두고 잠금 시간만 당긴다.
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout'],
      shouldAdvanceTime: true,
    })

    await user.click(joinButton())

    const alert = await within(await screen.findByRole('dialog')).findByRole(
      'alert',
    )
    expect(alert).toHaveTextContent(ko['cowatch.join.tooMany'])
    expect(alert).toHaveFocus()
    expect(passwordInput()).toBeDisabled()
    expect(joinButton()).toBeDisabled()

    act(() => {
      vi.advanceTimersByTime(4_000)
    })
    expect(passwordInput()).toBeDisabled()
    act(() => {
      vi.advanceTimersByTime(1_000)
    })
    expect(passwordInput()).toBeEnabled()
    expect(joinButton()).toBeEnabled()
  })

  it('시도 초과 응답에 기다릴 시간이 없으면 60초 뒤 다시 연다', async () => {
    const user = userEvent.setup({
      advanceTimers: advanceFakeTimers,
    })
    givenReadyExtension()
    useJoinError(429, 'join-attempts-exceeded')
    await openRoom(MOCK_ROOM_R2_ID)
    await roomDialog()
    await user.type(passwordInput(), MOCK_JOIN_CODE)
    // 조회 라이브러리의 알림도 setTimeout을 쓴다 — 진짜 시간과 함께 흐르게 두고 잠금 시간만 당긴다.
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout'],
      shouldAdvanceTime: true,
    })

    await user.click(joinButton())
    await within(await screen.findByRole('dialog')).findByRole('alert')

    act(() => {
      vi.advanceTimersByTime(59_000)
    })
    expect(passwordInput()).toBeDisabled()
    act(() => {
      vi.advanceTimersByTime(1_000)
    })
    expect(passwordInput()).toBeEnabled()
  })

  it.each([
    ['네트워크 단절', () => HttpResponse.error()],
    [
      '500',
      () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'x', status: 500, detail: 'x' },
          { status: 500 },
        ),
    ],
  ])(
    '입장이 %s로 실패하면 일반 안내를 보이고 입력을 둔다',
    async (_label, respond) => {
      const user = userEvent.setup()
      givenReadyExtension()
      server.use(http.post('*/v1/rooms/:roomId/join', respond))
      await openRoom(MOCK_ROOM_R2_ID)
      await roomDialog()

      await user.type(passwordInput(), MOCK_JOIN_CODE)
      await user.click(joinButton())

      const alert = await within(await screen.findByRole('dialog')).findByRole(
        'alert',
      )
      expect(alert).toHaveTextContent(ko['cowatch.error.retryLater'])
      // 요청 중 비활성이 된 버튼이 포커스를 잃는다 — 모달 밖으로 빠지지 않게 안내로 옮긴다.
      await waitFor(() => expect(alert).toHaveFocus())
      expect(passwordInput()).toHaveValue(MOCK_JOIN_CODE)
      expect(joinButton()).toBeEnabled()
    },
  )

  it('비밀번호는 콘솔·세션 저장소·주소·history state 어디에도 남지 않는다', async () => {
    const user = userEvent.setup()
    const consoleCalls: unknown[] = []
    for (const method of ['log', 'info', 'warn', 'error', 'debug'] as const) {
      vi.spyOn(console, method).mockImplementation((...args: unknown[]) => {
        consoleCalls.push(args)
      })
    }
    givenReadyExtension()
    const { router, queryClient } = await openRoom(MOCK_ROOM_R2_ID)
    await roomDialog()

    // 틀린 비밀번호(403) → 맞는 비밀번호 순서로 두 흐름을 모두 지난다.
    server.use(
      http.post(
        '*/v1/rooms/:roomId/join',
        () =>
          HttpResponse.json(
            {
              type: 'join-condition-failed',
              title: 'x',
              status: 403,
              detail: 'x',
            },
            { status: 403 },
          ),
        { once: true },
      ),
    )
    await user.type(passwordInput(), 'abc123')
    await user.click(joinButton())
    await screen.findByText(ko['cowatch.join.wrong'])
    await user.clear(passwordInput())
    await user.type(passwordInput(), MOCK_JOIN_CODE)
    await user.click(joinButton())
    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])

    const surfaces = [
      JSON.stringify(consoleCalls),
      JSON.stringify({ ...window.sessionStorage }),
      router.state.location.href,
      JSON.stringify(router.state.location.state),
      JSON.stringify(window.history.state),
      // 요청이 끝난 mutation 기록 — 변수에 비밀번호가 실리면 여기(개발 도구)에 평문으로 남는다.
      JSON.stringify(
        queryClient
          .getMutationCache()
          .getAll()
          .map((mutation) => mutation.state),
      ),
    ].join('\n')
    expect(surfaces).not.toContain('abc123')
    expect(surfaces).not.toContain(MOCK_JOIN_CODE)
  })
})

describe('방 주소 모달 — 조회', () => {
  it('형식이 틀린 방 ID는 조회 없이 없는 방이다', async () => {
    await openRoom('abc')

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.roomModal.notFound'],
      }),
    ).toBeInTheDocument()
    expect(
      requests.filter(({ url }) => url.pathname.startsWith('/v1/rooms/')),
    ).toHaveLength(0)
  })

  it('방장 닉네임이 null이면 방장 자리를 비운다', async () => {
    useSingleRoom(MOCK_ROOM_R1_ID, (base) => ({
      ...base,
      host: { ...base.host, nickname: null },
      createdAt: new Date(Date.now() - 12 * 60_000).toISOString(),
    }))
    await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    // 범위·방장·시작 시각은 한 줄이다 — 방장 조각째 빠져 범위 바로 뒤에 시작 시각이 온다.
    expect(
      within(dialog).getByText(
        `${i18n.t('cowatch.room.range', { season: 2, start: 1, end: 12 })} · 12분 전 시작`,
      ),
    ).toBeInTheDocument()
    expect(within(dialog).queryByText(/방장 /)).not.toBeInTheDocument()
  })

  it('만든 지 1분이 안 된 방은 로비 카드와 같이 「방금 시작」이다', async () => {
    useSingleRoom(MOCK_ROOM_R1_ID, (base) => ({
      ...base,
      createdAt: new Date(Date.now() - 20_000).toISOString(),
    }))
    await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    expect(
      within(dialog).getByText(
        new RegExp(
          ` · ${i18n.t('cowatch.roomModal.host', { nickname: '민우' })} · ${ko['cowatch.room.startedJustNow']}$`,
        ),
      ),
    ).toBeInTheDocument()
    expect(within(dialog).queryByText(/현재 분/)).not.toBeInTheDocument()
  })

  it('작품명 두 언어·회차 번호가 null이면 「작품 정보 없음」·「회차 정보 없음」이다', async () => {
    useSingleRoom(MOCK_ROOM_R1_ID, (base) => ({
      ...base,
      anime: { ...base.anime, title: { ko: null, en: null } },
      episodeRange: {
        start: { cowatchEpisodeId: 4127, season: null, episode: null },
        end: { cowatchEpisodeId: 4138, season: null, episode: null },
      },
    }))
    await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    expect(
      within(dialog).getByText(
        `${i18n.t('cowatch.roomModal.watching', { count: 200 })} · ${ko['cowatch.room.animeUnknown']}`,
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        new RegExp(`^${ko['cowatch.room.rangeUnknown']} · `),
      ),
    ).toBeInTheDocument()
  })

  it('방장 코드가 null이면 닉네임만 보인다', async () => {
    useSingleRoom(MOCK_ROOM_R1_ID, (base) => ({
      ...base,
      host: { ...base.host, nicknameCode: null },
    }))
    await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    expect(
      within(dialog).getByText(
        new RegExp(
          ` · ${i18n.t('cowatch.roomModal.host', { nickname: '민우' })} · `,
        ),
      ),
    ).toBeInTheDocument()
    expect(within(dialog).queryByText(/#/)).not.toBeInTheDocument()
  })

  it('알 수 없는 상태와 모르는 필드는 파싱하되 모달 안 실패 화면이다', async () => {
    useSingleRoom(MOCK_ROOM_R1_ID, (base) => ({
      ...base,
      status: 'PAUSED',
      somethingNew: { nested: true },
    }))
    await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    expect(
      within(dialog).getByText(ko['cowatch.roomModal.error']),
    ).toBeInTheDocument()
  })

  it('단건이 500이면 모달 안 실패 화면이고 로비 카드는 그대로이며, 「다시 시도」로 다시 요청한다', async () => {
    const user = userEvent.setup()
    server.use(
      http.get(`*/v1/rooms/${MOCK_ROOM_R1_ID}`, () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'x', status: 500, detail: 'x' },
          { status: 500 },
        ),
      ),
    )
    const { queryClient } = await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    expect(
      within(dialog).getByText(ko['cowatch.roomModal.error']),
    ).toBeInTheDocument()
    expect(await screen.findAllByRole('article')).not.toHaveLength(0)
    const before = singleRequests(MOCK_ROOM_R1_ID).length

    await user.click(
      within(dialog).getByRole('button', { name: ko['common.retry'] }),
    )

    await waitFor(() =>
      expect(singleRequests(MOCK_ROOM_R1_ID).length).toBeGreaterThan(before),
    )
    // 다시 받은 단건도 500이라 운영 설정대로 약 1초 뒤 한 번 더 받으려 한다 — 그 재시도를 거둬야 늦은
    // 요청이 다음 테스트의 요청 기록에 섞이지 않는다.
    await queryClient.cancelQueries()
  })

  it('cowatch 입장·단건 요청은 cowatch 주소로 토큰을 싣고 자격 증명을 빼고 보낸다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()
    await user.click(joinButton())
    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])

    for (const captured of [
      ...singleRequests(MOCK_ROOM_R1_ID),
      ...joinRequests(MOCK_ROOM_R1_ID),
    ]) {
      expect(captured.url.origin).toBe('http://localhost:3001')
      expect(captured.request.headers.get('Authorization')).toMatch(/^Bearer /)
      expect(captured.request.credentials).toBe('omit')
    }
    expect(singleRequests(MOCK_ROOM_R1_ID)).toHaveLength(1)
    expect(joinRequests(MOCK_ROOM_R1_ID)).toHaveLength(1)
  })
})

describe('방 주소 모달 — 닫기·새로고침', () => {
  it('주소로 직접 연 모달을 닫으면 로비 조건을 둔 /cowatch로 교체된다', async () => {
    const user = userEvent.setup()
    setMockSignedIn(true)
    const { router } = await renderApp({
      initialPath: `${roomPath(MOCK_ROOM_R1_ID)}?sort=created_at_desc`,
    })
    const dialog = await roomDialog()
    const historyLength = router.history.length

    await user.click(
      within(dialog).getByRole('button', {
        name: ko['cowatch.roomModal.toList'],
      }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(router.state.location.searchStr).toBe(`?sort=created_at_desc`)
    expect(router.history.length).toBe(historyLength)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it.each([
    ['공개방', MOCK_ROOM_R1_ID],
    ['비번방', MOCK_ROOM_R2_ID],
    ['없는 방', 'abc'],
  ])(
    '%s 모달에는 아이콘 닫기 버튼이 없고 Esc로 닫으면 로비 조건을 둔 /cowatch로 교체된다',
    async (_label, roomId) => {
      const user = userEvent.setup()
      setMockSignedIn(true)
      const { router } = await renderApp({
        initialPath: `${roomPath(roomId)}?sort=created_at_desc`,
      })
      const dialog = await roomDialog()
      const historyLength = router.history.length

      expect(
        within(dialog).queryByRole('button', { name: ko['common.close'] }),
      ).not.toBeInTheDocument()
      await user.keyboard('{Escape}')

      await waitFor(() =>
        expect(router.state.location.pathname).toBe('/cowatch'),
      )
      expect(router.state.location.searchStr).toBe(`?sort=created_at_desc`)
      expect(router.history.length).toBe(historyLength)
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    },
  )

  it.each([
    ['비번방의 취소', MOCK_ROOM_R2_ID, ko['cowatch.join.cancel']],
    ['없는 방의 같이보기 목록으로', 'abc', ko['cowatch.roomModal.toLobby']],
  ])(
    '%s도 로비 조건을 둔 /cowatch로 교체한다',
    async (_label, roomId, buttonName) => {
      const user = userEvent.setup()
      setMockSignedIn(true)
      const { router } = await renderApp({
        initialPath: `${roomPath(roomId)}?sort=created_at_desc`,
      })
      const dialog = await roomDialog()
      const historyLength = router.history.length

      await user.click(within(dialog).getByRole('button', { name: buttonName }))

      await waitFor(() =>
        expect(router.state.location.pathname).toBe('/cowatch'),
      )
      expect(router.state.location.searchStr).toBe(`?sort=created_at_desc`)
      expect(router.history.length).toBe(historyLength)
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    },
  )

  it('로그인 사용자가 방 주소를 새로고침하면 로그인 창 없이 모달이 열린다', async () => {
    setUserAgentData()
    await openRoom(MOCK_ROOM_R1_ID)

    const dialog = await roomDialog()
    expect(
      within(dialog).getByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['auth.login.cowatch.title']),
    ).not.toBeInTheDocument()
  })

  it('인계 완료로 연 방 주소는 결과를 한 번만 쓰고, 새로고침하면 처음 화면이다', async () => {
    setUserAgentData()
    setMockSignedIn(true)
    const { router, unmount, queryClient } = await renderApp({
      initialPath: '/cowatch',
    })
    await act(async () => {
      await router.navigate({
        to: '/cowatch/rooms/$roomId',
        params: { roomId: MOCK_ROOM_R1_ID },
        state: {
          cowatchJoin: {
            roomId: MOCK_ROOM_R1_ID,
            outcome: 'done',
            ottUrl: null,
          },
        },
      })
    })

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(router.state.location.state.cowatchJoin).toBeUndefined(),
    )

    // 새로고침 — 앞 앱을 걷고 같은 주소를 새 앱으로 다시 띄운다(결과는 history state에서 이미 빠졌다).
    const href = router.state.location.href
    unmount()
    queryClient.clear()
    const { router: reloaded } = await renderApp({ initialPath: href })
    expect(reloaded.state.location.state.cowatchJoin).toBeUndefined()
    expect(
      within(await roomDialog()).getByRole('button', {
        name: ko['cowatch.room.join'],
      }),
    ).toBeInTheDocument()
  })
})

describe('방 주소 모달 — 비회원·세션', () => {
  it('비회원 쿠키가 없으면 방 주소로 들어와도 방을 조회하지 않고 로그인 창 대신 나이 질문을 띄운다', async () => {
    await openRoom(MOCK_ROOM_R1_ID, { signedIn: false })

    expect(
      await screen.findByRole('dialog', {
        name: ko['cowatch.guest.age.title'],
      }),
    ).toBeInTheDocument()
    expect(singleRequests(MOCK_ROOM_R1_ID)).toHaveLength(0)
    expect(
      screen.queryByText(ko['auth.login.cowatch.title']),
    ).not.toBeInTheDocument()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
  })

  it('입장이 401이고 재발급이 성공하면 core 재발급 1회 뒤 다시 입장한다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    server.use(
      http.post(
        '*/v1/rooms/:roomId/join',
        () =>
          HttpResponse.json(
            { type: 'unauthenticated', title: 'x', status: 401, detail: 'x' },
            { status: 401 },
          ),
        { once: true },
      ),
    )
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()
    const refreshesBefore = requests.filter(({ url }) =>
      url.pathname.endsWith('/auth/refresh'),
    ).length

    await user.click(joinButton())

    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    const refreshes = requests.filter(({ url }) =>
      url.pathname.endsWith('/auth/refresh'),
    )
    expect(refreshes).toHaveLength(refreshesBefore + 1)
    expect(refreshes.at(-1)?.url.origin).toBe('http://localhost:3000')
    expect(joinRequests()).toHaveLength(2)
  })

  it('재발급은 됐는데 다시 보낸 입장이 또 401이면 로그인한 채 일반 안내이고 로그인 창·복귀 기록이 없다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    useJoinError(401, 'unauthenticated')
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()

    await user.click(joinButton())

    expect(
      await within(await screen.findByRole('dialog')).findByRole('alert'),
    ).toHaveTextContent(ko['cowatch.error.retryLater'])
    expect(
      screen.queryByText(ko['auth.login.cowatch.title']),
    ).not.toBeInTheDocument()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
    expect(joinRequests()).toHaveLength(2)
    expect(joinButton()).toBeEnabled()
  })

  it('입장이 401이고 재발급이 거절되면 방 모달이 나이 질문으로 바뀐다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()
    setMockSignedIn(false)
    useJoinError(401, 'unauthenticated')

    await user.click(joinButton())

    expect(
      await screen.findByRole('dialog', {
        name: ko['cowatch.guest.age.title'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['auth.login.cowatch.title']),
    ).not.toBeInTheDocument()
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('단건이 401이고 재발급이 거절되면 모달 대신 나이 질문이다', async () => {
    server.use(
      http.get(`*/v1/rooms/${MOCK_ROOM_R1_ID}`, () =>
        HttpResponse.json(
          { type: 'unauthenticated', title: 'x', status: 401, detail: 'x' },
          { status: 401 },
        ),
      ),
      http.post('*/auth/refresh', ({ request }) =>
        // 부팅 재발급은 통과시키고, 단건 401 뒤의 재발급만 거절한다.
        requests.some(
          ({ url }) => url.pathname === `/v1/rooms/${MOCK_ROOM_R1_ID}`,
        )
          ? HttpResponse.json(
              {
                type: 'refresh-rejected',
                title: 'x',
                status: 401,
                detail: 'x',
              },
              { status: 401 },
            )
          : HttpResponse.json({ accessToken: `token-${request.url.length}` }),
      ),
    )
    await openRoom(MOCK_ROOM_R1_ID)

    expect(
      await screen.findByRole('dialog', {
        name: ko['cowatch.guest.age.title'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: ko['cowatch.room.join'] }),
    ).not.toBeInTheDocument()
  })
})

describe('방 주소 모달 — 방 바꾸기', () => {
  it('인계 완료를 본 방 주소에서 다른 방 주소로 옮기면 그 방의 처음 화면이다', async () => {
    const user = userEvent.setup()
    givenReadyExtension()
    const { router } = await openRoom(MOCK_ROOM_R1_ID)
    await roomDialog()
    await user.click(joinButton())
    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])

    await act(async () => {
      await router.navigate({
        to: '/cowatch/rooms/$roomId',
        params: { roomId: MOCK_ROOM_R2_ID },
      })
    })

    expect(
      await screen.findByLabelText(ko['cowatch.join.password']),
    ).toHaveValue('')
    expect(
      screen.queryByText(ko['cowatch.handoff.done_NETFLIX']),
    ).not.toBeInTheDocument()
  })
})

describe('방 주소 모달 — 작품명 언어', () => {
  it('영어 화면의 방 모달 요약은 영어 작품명이다', async () => {
    setMockSignedIn(true)
    await renderApp({
      initialPath: roomPath(MOCK_ROOM_R1_ID),
      language: 'en',
    })
    expect(
      within(await roomDialog()).getByText(/ · Attack on Titan$/),
    ).toBeInTheDocument()
  })

  it('영어 화면에서도 만든 지 1분이 안 된 방은 「Started just now」다', async () => {
    useSingleRoom(MOCK_ROOM_R1_ID, (base) => ({
      ...base,
      createdAt: new Date(Date.now() - 20_000).toISOString(),
    }))
    setMockSignedIn(true)
    await renderApp({
      initialPath: roomPath(MOCK_ROOM_R1_ID),
      language: 'en',
    })
    const dialog = await roomDialog()
    expect(
      within(dialog).getByText(/ · Host 민우 · Started just now$/),
    ).toBeInTheDocument()
    expect(within(dialog).queryByText(/this minute/)).not.toBeInTheDocument()
  })

  it('영어 화면에서 12분 지난 방은 「Started 12 minutes ago」다', async () => {
    useSingleRoom(MOCK_ROOM_R1_ID, (base) => ({
      ...base,
      createdAt: new Date(Date.now() - 12 * 60_000).toISOString(),
    }))
    setMockSignedIn(true)
    await renderApp({
      initialPath: roomPath(MOCK_ROOM_R1_ID),
      language: 'en',
    })
    expect(
      within(await roomDialog()).getByText(
        / · Host 민우 · Started 12 minutes ago$/,
      ),
    ).toBeInTheDocument()
  })

  it('영어 작품명이 없는 방은 영어 화면에서도 한국어 작품명이다', async () => {
    setMockSignedIn(true)
    await renderApp({
      initialPath: roomPath(MOCK_ROOM_R2_ID),
      language: 'en',
    })
    expect(
      within(await roomDialog()).getByText(/^예시 작품 · /),
    ).toBeInTheDocument()
  })
})
