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
import { QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRouter,
} from '@tanstack/react-router'
import { render } from '@testing-library/react'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import {
  getMockCowatchRooms,
  MOCK_ROOM_R1_ID,
  MOCK_ROOM_R2_ID,
} from '@/mocks/cowatch-rooms'
import {
  MOCK_JOIN_CODE,
  MOCK_ROOM_R3_ID,
  toMockSnapshot,
} from '@/mocks/cowatch-catalog'
import { routeTree } from '@/routeTree.gen'
import {
  createTestQueryClient,
  preloadCowatchRoutes,
  renderApp,
} from '@/test/test-utils'
import {
  clearUserAgentData,
  givenReadyExtension,
  installTestExtension,
  sentOfType,
  setUserActivation,
  setUserAgentData,
} from '@/test/fake-extension'
import { i18n } from '@/lib/i18n'
import { CREATE_DRAFT_STORAGE_KEY } from '@/lib/cowatch-create-draft'
import { LOGIN_RETURN_STORAGE_KEY, saveLoginReturn } from '@/lib/login-return'
import type { RoomSummary } from '@/schemas/cowatch'
import ko from '@/locales/ko.json'
import { setMatchingMediaQueries } from '@/test/match-media'
import { BANNER_WIDE_QUERY } from './-MainBanner/MainBannerCarousel'

/**
 * 로비 카드의 참여·확장 판정·넘김 화면·비회원 — 로비에서 시작하는 흐름.
 *
 * 로비 카드는 확인 모달 없이 입장하고, 결과(인계 완료·활성화 만료·거절)는 방 주소 모달로 옮겨 보인다.
 */

interface Captured {
  method: string
  url: URL
  request: Request
}

const requests: Captured[] = []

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
      request: request.clone(),
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  server.events.removeAllListeners('response:mocked')
  vi.unstubAllGlobals()
  vi.useRealTimers()
  vi.restoreAllMocks()
})

/** 응답을 테스트가 직접 풀어 주는 관문 — 느린 응답을 시간 대기 없이 흉내 낸다. */
function gate() {
  let release: () => void = () => {}
  const wait = new Promise<void>((resolve) => {
    release = resolve
  })
  return { wait, release: () => release() }
}

/**
 * setTimeout만 가짜로 두고 시계는 스스로 흐르지 않게 한다. Testing Library의 비동기 래퍼가 이벤트 뒤
 * setTimeout(0)을 기다리며 jest의 시계만 당기므로 vitest 시계를 같은 이름으로 이어 준다.
 */
function useFrozenTimers() {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  vi.stubGlobal('jest', {
    advanceTimersByTime: (ms: number) => vi.advanceTimersByTime(ms),
  })
  return userEvent.setup({
    advanceTimers: (ms) => vi.advanceTimersByTime(ms),
  })
}

/** setTimeout만 가짜로 두고 시계는 진짜 시간과 함께 흐르게 한다 — 기다릴 사건만 당긴다. */
function useFlowingFakeTimers() {
  vi.useFakeTimers({
    toFake: ['setTimeout', 'clearTimeout'],
    shouldAdvanceTime: true,
  })
}

function mockRoom(roomId: string): RoomSummary {
  const room = getMockCowatchRooms().find(
    (candidate) => candidate.roomId === roomId,
  )
  if (room === undefined) throw new Error(`목에 방 ${roomId}가 없다`)
  return room
}

function joinRequests() {
  return requests.filter(
    ({ method, url }) => method === 'POST' && url.pathname.endsWith('/join'),
  )
}

function singleRequests(roomId: string) {
  return requests.filter(
    ({ method, url }) =>
      method === 'GET' && url.pathname === `/v1/rooms/${roomId}`,
  )
}

function lobbyRequests() {
  return requests.filter(({ url }) =>
    url.pathname.endsWith('/v1/visitors/rooms'),
  )
}

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: type },
    { status },
  )
}

async function openLobby(path = '/cowatch', { signedIn = true } = {}) {
  setMockSignedIn(signedIn)
  const rendered = await renderApp({ initialPath: path })
  await screen.findAllByRole('article')
  return { ...rendered, user: userEvent.setup() }
}

function joinButtonOf(roomId: string) {
  return screen.getByRole('button', {
    name: i18n.t('cowatch.room.joinLabel', { title: mockRoom(roomId).title }),
  })
}

describe('로비 카드 참여', () => {
  it('공개방 카드의 참여하기는 빈 본문으로 입장하고 방 주소의 넷플릭스 주소로 한 번 넘긴 뒤 방 주소에 인계 완료를 보인다', async () => {
    givenReadyExtension()
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
    const [join] = joinRequests()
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

  it('카드·모달 참여 흐름은 새 창 열기·클립보드를 부르지 않는다', async () => {
    givenReadyExtension()
    const openSpy = vi.spyOn(window, 'open')
    const { user } = await openLobby()
    // user-event가 setup 때 클립보드를 제 스텁으로 갈아 끼운다 — 그 뒤에 감시를 건다.
    const writeSpy = vi.spyOn(navigator.clipboard, 'writeText')

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))
    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.roomModal.toList'] }),
    )
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    await user.click(joinButtonOf(MOCK_ROOM_R2_ID))
    await user.type(
      await screen.findByLabelText(ko['cowatch.join.password']),
      MOCK_JOIN_CODE,
    )
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', {
        name: ko['cowatch.room.join'],
      }),
    )
    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])

    expect(sentOfType('open-room')).toHaveLength(2)
    expect(openSpy).not.toHaveBeenCalled()
    expect(writeSpy).not.toHaveBeenCalled()
  })

  it('비번방 카드의 참여하기는 입장하지 않고 로비 조건을 둔 방 주소로 가 비밀번호를 묻고, 뒤로 가면 로비다', async () => {
    givenReadyExtension()
    const { user, router } = await openLobby('/cowatch?sort=created_at_desc')

    await user.click(joinButtonOf(MOCK_ROOM_R2_ID))

    expect(
      await screen.findByLabelText(ko['cowatch.join.password']),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R2_ID}`,
    )
    expect(router.state.location.searchStr).toBe(`?sort=created_at_desc`)
    expect(joinRequests()).toHaveLength(0)

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.join.cancel'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(router.state.location.searchStr).toBe(`?sort=created_at_desc`)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('끝난 방에 참여하면 방 ID를 실어 끝난 방 화면으로 가고 넘기지 않는다', async () => {
    givenReadyExtension()
    // 끝난 방 화면은 방을 다시 받아 진행 중이면 방 모달로 옮긴다 — 단건도 끝난 방으로 맞춘다.
    const ended = {
      ...mockRoom(MOCK_ROOM_R1_ID),
      status: 'ENDED',
      endedAt: new Date().toISOString(),
    }
    server.use(
      http.post('*/v1/rooms/:roomId/join', () => problem(409, 'room-ended')),
      http.get('*/v1/rooms/:roomId', () =>
        HttpResponse.json(toMockSnapshot(ended, { isMember: true })),
      ),
    )
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/ended'),
    )
    expect(router.state.location.searchStr).toBe(`?room=${MOCK_ROOM_R1_ID}`)
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('카드 입장이 403 kicked면 방 주소 모달로 옮겨 방 요약 없는 내보내진 방 화면을 보이고 넘기지 않는다', async () => {
    givenReadyExtension()
    server.use(
      http.post('*/v1/rooms/:roomId/join', () => problem(403, 'kicked')),
    )
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    const kicked = await screen.findByRole('dialog', {
      name: ko['cowatch.join.kicked'],
    })
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
    expect(
      within(kicked).queryByText(mockRoom(MOCK_ROOM_R1_ID).title),
    ).not.toBeInTheDocument()
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it.each([
    ['500', () => problem(500, 'about:blank'), ko['cowatch.error.retryLater']],
  ])(
    '카드 입장이 %s면 방 주소 모달로 옮겨 그 안내를 보이고 넘기지 않는다',
    async (_label, respond, message) => {
      givenReadyExtension()
      server.use(http.post('*/v1/rooms/:roomId/join', respond))
      const { user, router } = await openLobby()

      await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

      expect(
        await within(await screen.findByRole('dialog')).findByRole('alert'),
      ).toHaveTextContent(message)
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
      )
      // 일반 실패는 공개방 요약 위에 뜬다.
      expect(
        within(screen.getByRole('dialog')).getByRole('heading', {
          name: mockRoom(MOCK_ROOM_R1_ID).title,
        }),
      ).toBeInTheDocument()
      expect(sentOfType('open-room')).toHaveLength(0)
    },
  )

  it('카드 입장이 404면 방 주소 모달이 없는 방 화면이다', async () => {
    givenReadyExtension()
    server.use(
      http.post('*/v1/rooms/:roomId/join', () =>
        problem(404, 'room-not-found'),
      ),
    )
    const { user } = await openLobby()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.roomModal.notFound'],
      }),
    ).toBeInTheDocument()
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('카드 입장 뒤 활성화가 식었으면 넘기지 않고 방 주소 모달이 「넷플릭스에서 열기」를 보인다', async () => {
    givenReadyExtension()
    const { user } = await openLobby()
    setUserActivation(false)

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByRole('button', {
        name: ko['cowatch.handoff.expired_NETFLIX'],
      }),
    ).toHaveFocus()
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('로비 조건을 둔 채 카드로 방 주소 모달을 열면 주소에 조건이 남고 로비를 다시 받거나 스크롤하지 않는다', async () => {
    givenReadyExtension()
    const scrollSpy = vi.spyOn(window, 'scrollTo')
    const { user, router } = await openLobby(
      '/cowatch?visibility=public&sort=created_at_desc',
    )
    const before = lobbyRequests().length
    scrollSpy.mockClear()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))
    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])

    expect(router.state.location.searchStr).toBe(
      `?visibility=public&sort=created_at_desc`,
    )
    expect(lobbyRequests()).toHaveLength(before)
    expect(scrollSpy).not.toHaveBeenCalled()
  })

  it('로비 카드로 연 모달을 닫으면 뒤로 가기로 조건을 유지한 로비다', async () => {
    givenReadyExtension()
    const { user, router } = await openLobby('/cowatch?sort=created_at_desc')
    await user.click(joinButtonOf(MOCK_ROOM_R2_ID))
    await screen.findByLabelText(ko['cowatch.join.password'])
    const index = router.history.location.state.__TSR_index

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.join.cancel'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(router.state.location.searchStr).toBe(`?sort=created_at_desc`)
    expect(router.history.location.state.__TSR_index).toBe(index - 1)
  })
})

describe('확장 판정', () => {
  it.each([
    ['chrome.runtime 없음', () => undefined],
    ['lastError', () => installTestExtension({ kind: 'lastError' })],
  ])(
    '%s면 1초를 기다리지 않고 입장 없이 방 ID와 확장 없음 사유로 설치 안내에 간다',
    async (_label, install) => {
      setUserAgentData()
      setUserActivation(true)
      install()
      const { router } = await openLobby()
      // 시계를 멈춘다 — 확인이 1초를 기다린다면 아래 이동은 일어나지 않는다.
      const user = useFrozenTimers()

      await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

      await vi.waitUntil(async () => {
        await act(() => vi.advanceTimersByTimeAsync(0))
        return router.state.location.pathname === '/cowatch/install'
      })
      expect(router.state.location.searchStr).toBe(
        `?room=${MOCK_ROOM_R1_ID}&reason=missing`,
      )
      expect(joinRequests()).toHaveLength(0)
    },
  )

  it('확장이 1초 안에 답하지 않으면 입장 없이 확장 없음 사유의 설치 안내다', async () => {
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({ kind: 'silent' })
    // 확인은 로비가 뜰 때 시작한다 — 그 1초 시계를 당길 수 있게 먼저 가짜로 둔다.
    useFlowingFakeTimers()
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))
    await act(() => vi.advanceTimersByTimeAsync(1_000))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.searchStr).toContain('reason=missing')
    expect(joinRequests()).toHaveLength(0)
  })

  it('웹 규약 3에 확장 규약 2면 넷플릭스 방이라 통과해 입장하고 한 번 넘긴다', async () => {
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({
      kind: 'reply',
      response: { installed: true, protocolVersion: 2 },
    })
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    await waitFor(() => expect(sentOfType('open-room')).toHaveLength(1))
    expect(joinRequests()).toHaveLength(1)
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
  })

  it('웹 규약 3에 확장 규약 5이면 웹이 뒤처진 것이라 입장 없이 새로고침 사유로 설치 안내에 가고 새로고침을 안내한다', async () => {
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({
      kind: 'reply',
      response: { installed: true, protocolVersion: 5 },
    })
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.searchStr).toBe(
      `?room=${MOCK_ROOM_R1_ID}&reason=reload`,
    )
    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.install.reload.title'],
      }),
    ).toBeVisible()
    expect(joinRequests()).toHaveLength(0)
  })

  it.each([['응답 모양 다름', { ok: true }]])(
    '%s면 입장 없이 업데이트 안내다',
    async (_label, response) => {
      setUserAgentData()
      setUserActivation(true)
      installTestExtension({ kind: 'reply', response })
      const { user, router } = await openLobby()

      await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

      await waitFor(() =>
        expect(router.state.location.pathname).toBe('/cowatch/install'),
      )
      expect(router.state.location.searchStr).toBe(
        `?room=${MOCK_ROOM_R1_ID}&reason=update`,
      )
      expect(joinRequests()).toHaveLength(0)
    },
  )

  it.each([
    ['userAgentData 없음', () => clearUserAgentData()],
    [
      '모바일 크롬',
      () =>
        setUserAgentData({
          brands: ['Chromium', 'Google Chrome'],
          mobile: true,
        }),
    ],
  ])(
    '%s면 확인 메시지와 open-room 없이 입장한 뒤 채팅 화면으로 간다',
    async (_label, given) => {
      installTestExtension()
      setUserActivation(true)
      given()
      const { user, router } = await openLobby()

      await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

      await waitFor(() =>
        expect(router.state.location.pathname).toBe(
          `/cowatch/rooms/${MOCK_ROOM_R1_ID}/chat`,
        ),
      )
      expect(sentOfType('ping')).toHaveLength(0)
      expect(sentOfType('open-room')).toHaveLength(0)
      expect(joinRequests()).toHaveLength(1)
    },
  )

  it.each([
    ['PC 엣지', 'Microsoft Edge'],
    ['PC 웨일', 'Whale'],
  ])('%s면 확인 메시지를 보내고 입장한다', async (_label, brand) => {
    setUserAgentData({ brands: ['Chromium', brand], mobile: false })
    setUserActivation(true)
    installTestExtension()
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    await waitFor(() => expect(sentOfType('open-room')).toHaveLength(1))
    expect(sentOfType('ping')).not.toHaveLength(0)
    expect(joinRequests()).toHaveLength(1)
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
  })
})

describe('끝난 방·응답 전 떠남', () => {
  it('끝난 방 주소는 끝난 방 화면으로 교체된다', async () => {
    setMockSignedIn(true)
    const { router } = await renderApp({
      initialPath: `/cowatch/rooms/${MOCK_ROOM_R3_ID}`,
    })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/ended'),
    )
    expect(router.state.location.searchStr).toBe(`?room=${MOCK_ROOM_R3_ID}`)
    expect(router.history.length).toBe(1)
  })

  it('없는 방 주소는 단건을 한 번만 요청하고 없는 방 화면이다', async () => {
    setMockSignedIn(true)
    const missing = `r_${'f'.repeat(32)}`
    await renderApp({ initialPath: `/cowatch/rooms/${missing}` })

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.roomModal.notFound'],
      }),
    ).toBeInTheDocument()
    expect(singleRequests(missing)).toHaveLength(1)
  })

  it('입장 응답을 기다리는 중에 Esc로 모달을 닫으면 넘기지도 방 주소로 가지도 않는다', async () => {
    givenReadyExtension()
    const joined = gate()
    const responded = vi.fn()
    server.events.on('response:mocked', ({ request }) => {
      if (request.url.endsWith('/join')) responded()
    })
    server.use(
      http.post('*/v1/rooms/:roomId/join', async () => {
        await joined.wait
        return HttpResponse.json(
          toMockSnapshot(mockRoom(MOCK_ROOM_R1_ID), { isMember: true }),
        )
      }),
    )
    setMockSignedIn(true)
    const { router } = await renderApp({
      initialPath: `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    })
    const user = userEvent.setup()
    const dialog = await screen.findByRole('dialog')

    await user.click(
      within(dialog).getByRole('button', { name: ko['cowatch.room.join'] }),
    )
    await waitFor(() => expect(joinRequests()).toHaveLength(1))
    // 누른 「참여하기」가 요청 중이라 막혀 포커스가 모달의 다른 버튼에 있다고 두고 Esc를 누른다 — jsdom은
    // 포커스가 모달 밖이면 브라우저의 모달 Esc 닫기를 흉내 내지 않는다.
    within(dialog)
      .getByRole('button', { name: ko['cowatch.roomModal.toList'] })
      .focus()
    await user.keyboard('{Escape}')
    // 닫은 뒤에야 응답이 온다.
    act(() => joined.release())
    await waitFor(() => expect(responded).toHaveBeenCalledTimes(1))
    await act(async () => {})

    expect(sentOfType('open-room')).toHaveLength(0)
    expect(router.state.location.pathname).toBe('/cowatch')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})

describe('비회원·로그아웃', () => {
  it('비회원 쿠키가 없는 사람이 공개방 카드의 참여하기를 누르면 방을 조회하지 않고 그 방 모달의 나이 질문으로 옮긴다', async () => {
    const { user, router } = await openLobby('/cowatch', { signedIn: false })
    // 로비에 들어와도 로그인 창이 뜨지 않는다.
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    await user.click(joinButtonOf(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByRole('dialog', {
        name: ko['cowatch.guest.age.title'],
      }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
    expect(singleRequests(MOCK_ROOM_R1_ID)).toHaveLength(0)
    expect(joinRequests()).toHaveLength(0)
    expect(
      screen.queryByText(ko['auth.login.cowatch.title']),
    ).not.toBeInTheDocument()
  })

  it('복귀 기록과 만들기 입력값이 있는 채 로그아웃하면 두 세션 저장소 키가 없다', async () => {
    const user = userEvent.setup()
    setMockSignedIn(true)
    await renderApp({ initialPath: '/' })
    saveLoginReturn(`/cowatch/rooms/${MOCK_ROOM_R1_ID}`)
    window.sessionStorage.setItem(
      CREATE_DRAFT_STORAGE_KEY,
      JSON.stringify({
        v: 1,
        cowatchTitleId: null,
        animeTitle: null,
        startCowatchEpisodeId: null,
        endCowatchEpisodeId: null,
        title: '남은 제목',
        visibility: 'PUBLIC',
      }),
    )

    await user.click(await screen.findByRole('button', { name: 'meowing' }))
    await user.click(
      screen.getByRole('menuitem', { name: ko['account.logout'] }),
    )

    await waitFor(() =>
      expect(
        window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY),
      ).toBeNull(),
    )
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
  })

  it('비회원이 링크에 마우스를 올려 방 주소를 미리 불러와도 로그인 창·복귀 기록·단건 요청·비회원 토큰 요청이 없다', async () => {
    const user = userEvent.setup()
    setMockSignedIn(false)
    server.use(
      http.get('*/v1/visitors/rooms', () =>
        HttpResponse.json({
          items: [mockRoom(MOCK_ROOM_R1_ID)],
          facets: { animes: [] },
          nextCursor: null,
          total: 1,
        }),
      ),
    )
    // 공용 렌더 도우미를 쓰지 않으므로 표시 언어를 직접 못박는다. 링크가 있는 큰 카드는 lg 이상 모양이다.
    await i18n.changeLanguage('ko')
    setMatchingMediaQueries([BANNER_WIDE_QUERY])
    const queryClient = createTestQueryClient()
    const router = createRouter({
      routeTree,
      context: { queryClient },
      defaultPreload: 'intent',
      history: createMemoryHistory({ initialEntries: ['/'] }),
    })
    await router.load()
    render(
      <QueryClientProvider client={queryClient}>
        <RouterProvider router={router as never} />
      </QueryClientProvider>,
    )
    const banner = await screen.findByRole('region', {
      name: ko['mainBanner.label'],
    })
    const bigCard = await within(banner).findByRole('link', {
      name: mockRoom(MOCK_ROOM_R1_ID).title,
    })

    const preload = vi.spyOn(router, 'preloadRoute')
    await user.hover(bigCard)

    // 미리 로드가 끝날 때까지 — 링크가 부른 미리 로드 promise를 그대로 기다린다.
    await waitFor(() => expect(preload).toHaveBeenCalled())
    await act(async () => {
      await preload.mock.results[0]?.value
    })
    expect(preload).toHaveBeenCalledWith(
      expect.objectContaining({ to: '/cowatch/rooms/$roomId' }),
    )
    expect(
      screen.queryByText(ko['auth.login.cowatch.title']),
    ).not.toBeInTheDocument()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
    expect(singleRequests(MOCK_ROOM_R1_ID)).toHaveLength(0)
    expect(requests.some(({ url }) => url.pathname === '/auth/guest')).toBe(
      false,
    )
    expect(router.state.location.pathname).toBe('/')
  })
})

describe('요청 형태·비밀번호 비노출', () => {
  it('생성·참여 목록 요청은 cowatch 주소로 토큰을 싣고 자격 증명을 빼고 보내며, 비밀번호는 요청 본문 밖에 남지 않는다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    const { queryClient } = await renderApp({
      initialPath: '/cowatch?create=1',
    })
    const user = userEvent.setup()
    const dialog = await screen.findByRole('dialog')
    await user.click(
      within(dialog).getByRole('combobox', {
        name: ko['cowatch.create.anime.label'],
      }),
    )
    await user.click(
      await within(dialog).findByRole('option', { name: /^진격의 거인/ }),
    )
    // A1에 TVING 링크도 붙어 OTT가 안 골라진다 — 「넷플릭스」 카드를 누른다(SPEC-FDH-409-web §4, SC-1 예외).
    const netflix = within(dialog).getByRole('radio', {
      name: ko['cowatch.ott.NETFLIX'],
    })
    await waitFor(() => expect(netflix).toBeEnabled())
    await user.click(netflix)
    const start = within(dialog).getByRole('combobox', {
      name: ko['cowatch.create.range.startEpisode'],
    })
    await waitFor(() => expect(start).toBeEnabled())
    await user.click(start)
    await user.click(
      screen.getByRole('option', {
        name: i18n.t('cowatch.create.range.episode', { episode: 1 }),
      }),
    )
    await user.click(
      within(dialog).getByRole('combobox', {
        name: ko['cowatch.create.range.endEpisode'],
      }),
    )
    await user.click(
      screen.getByRole('option', {
        name: i18n.t('cowatch.create.range.episode', { episode: 2 }),
      }),
    )
    await user.type(
      within(dialog).getByLabelText(ko['cowatch.create.roomTitle.label']),
      '정주행',
    )
    await user.click(
      within(dialog).getByRole('radio', {
        name: ko['cowatch.create.visibility.private'],
      }),
    )
    const consoleCalls: unknown[] = []
    for (const method of ['log', 'info', 'warn', 'error', 'debug'] as const) {
      vi.spyOn(console, method).mockImplementation((...args: unknown[]) => {
        consoleCalls.push(args)
      })
    }
    await user.type(
      within(dialog).getByLabelText(ko['cowatch.create.password.label']),
      'Abc123',
    )
    await user.click(
      within(dialog).getByRole('button', { name: ko['cowatch.create.submit'] }),
    )
    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })

    const shaped = requests.filter(
      ({ url }) =>
        url.pathname === '/v1/rooms' || url.pathname === '/v1/participations',
    )
    expect(new Set(shaped.map(({ url }) => url.pathname))).toStrictEqual(
      new Set(['/v1/participations', '/v1/rooms']),
    )
    for (const captured of shaped) {
      expect(captured.url.origin).toBe('http://localhost:3001')
      expect(captured.request.headers.get('Authorization')).toMatch(/^Bearer /)
      expect(captured.request.credentials).toBe('omit')
    }
    // 비밀번호는 요청 본문에만 있고 그 밖 어디에도 없다.
    const surfaces = [
      JSON.stringify(consoleCalls),
      JSON.stringify({ ...window.sessionStorage }),
      window.location.href,
      JSON.stringify(window.history.state),
      screen.getByRole('dialog').textContent ?? '',
      // 요청이 끝난 mutation 기록 — 변수에 비밀번호가 실리면 개발 도구에 평문으로 남는다.
      JSON.stringify(
        queryClient
          .getMutationCache()
          .getAll()
          .map((mutation) => mutation.state),
      ),
    ].join('\n')
    expect(surfaces).not.toContain('Abc123')
  })
})
