import {
  beforeAll,
  afterEach,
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
import { getMockCowatchRooms, MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { toMockSnapshot } from '@/mocks/cowatch-catalog'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { setMatchingMediaQueries } from '@/test/match-media'
import { BANNER_WIDE_QUERY } from './-MainBanner/MainBannerCarousel'
import { lobbyPage } from '@/test/cowatch-fixtures'
import {
  clearUserAgentData,
  givenReadyExtension,
  sentOfType,
} from '@/test/fake-extension'
import { i18n } from '@/lib/i18n'
import { useAuthStore } from '@/stores/auth-store'
import type { RoomSummary } from '@/schemas/cowatch'
import ko from '@/locales/ko.json'

/**
 * 메인 공지 배너 방 장에서의 참여 — 같이보기 섹션 스위치가 켜져(목 기본값) 장이 공개방 1~5위일 때, lg 이상
 * 큰 카드의 「참여하기」와 좁은 폭 카드 전체 버튼이 로비 공개방 카드와 같은 참여 흐름을 타는지, 그리고
 * 확장 확인이 방 장을 그릴 때 한 번인지.
 *
 * 장은 공용 목의 공개방 시청자순이라 1위가 R1이다. 메인에서 부른 참여는 로비 밖 화면이므로 방 주소로
 * 옮길 때 로비 조건도 로비에서 열었다는 표시도 싣지 않는다.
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
  vi.restoreAllMocks()
})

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

function mockRoom(roomId: string): RoomSummary {
  const room = getMockCowatchRooms().find(
    (candidate) => candidate.roomId === roomId,
  )
  if (room === undefined) throw new Error(`목에 방 ${roomId}가 없다`)
  return room
}

function bannerRegion() {
  return screen.getByRole('region', { name: ko['mainBanner.label'] })
}

function findBannerRegion() {
  return screen.findByRole('region', { name: ko['mainBanner.label'] })
}

function joinName(roomId: string) {
  return i18n.t('cowatch.room.joinLabel', { title: mockRoom(roomId).title })
}

/** lg 이상 큰 카드의 「참여하기」 — 링크 밖에 있는 버튼. 겹쳐 쌓기라 앞 장 것만 접근 트리에 있다. */
function bigCardJoin(roomId: string) {
  return within(bannerRegion()).getByRole('button', { name: joinName(roomId) })
}

/** 좁은 폭 모양 카드 — 링크 없는 카드 전체 버튼. */
function compactCard(roomId: string) {
  return within(bannerRegion()).getByRole('button', { name: joinName(roomId) })
}

/** 메인을 열고 방 장이 뜰 때까지 기다린다 — 마우스를 올려 두어 자동 넘김이 앞 장을 바꾸지 않게 한다. */
async function openMain({ signedIn = true, isWide = true } = {}) {
  setMockSignedIn(signedIn)
  if (!signedIn) useAuthStore.getState().clear()
  if (isWide) setMatchingMediaQueries([BANNER_WIDE_QUERY])
  const rendered = await renderApp({ initialPath: '/' })
  const user = userEvent.setup()
  await user.hover(await findBannerRegion())
  await within(bannerRegion()).findAllByRole('button', {
    name: joinName(MOCK_ROOM_R1_ID),
  })
  return { ...rendered, user }
}

describe('메인 배너 방 장 참여', () => {
  it('로그인 사용자가 큰 카드의 참여하기를 누르면 빈 본문으로 입장하고 한 번 넘긴 뒤 로비 조건 없는 방 주소에 인계 완료를 보이며, 목록으로는 로비로 교체 이동한다', async () => {
    givenReadyExtension()
    const { user, router } = await openMain()

    await user.click(bigCardJoin(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeVisible()
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
    expect(router.state.location.searchStr).toBe('')
    expect(router.state.location.state.cowatchFromLobby).toBeUndefined()
    const [join] = joinRequests()
    expect(joinRequests()).toHaveLength(1)
    expect(await join?.request.json()).toStrictEqual({})
    expect(sentOfType('open-room')).toStrictEqual([
      expect.objectContaining({
        message: {
          type: 'open-room',
          roomId: MOCK_ROOM_R1_ID,
          ottUrl: toMockSnapshot(mockRoom(MOCK_ROOM_R1_ID), { isMember: true })
            .sync?.ott?.url,
        },
      }),
    ])
    const index = router.history.location.state.__TSR_index

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.roomModal.toList'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(router.history.location.state.__TSR_index).toBe(index)
  })

  it('큰 카드 본문 — 참여하기 밖 — 을 누르면 방 주소로 가 공개방 모달을 보이고 입장하지 않는다', async () => {
    givenReadyExtension()
    const { user, router } = await openMain()

    await user.click(
      within(bannerRegion()).getByRole('link', {
        name: mockRoom(MOCK_ROOM_R1_ID).title,
      }),
    )

    const dialog = await screen.findByRole('dialog')
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
    expect(
      within(dialog).getByRole('heading', {
        name: mockRoom(MOCK_ROOM_R1_ID).title,
      }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeInTheDocument()
    expect(joinRequests()).toHaveLength(0)
  })

  it('다음 배너로 넘긴 뒤 큰 카드의 참여하기를 누르면 2위 방으로 입장한다', async () => {
    givenReadyExtension()
    const { user, router } = await openMain()
    const second = getMockCowatchRooms()
      .filter((room) => room.visibility === 'PUBLIC')
      .toSorted((a, b) => b.viewerCount - a.viewerCount)[1]
    if (second === undefined) throw new Error('공개방 2위가 없다')

    await user.click(
      within(bannerRegion()).getByRole('button', {
        name: ko['mainBanner.next'],
      }),
    )
    await user.click(bigCardJoin(second.roomId))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${second.roomId}`,
      ),
    )
    expect(joinRequests()[0]?.url.pathname).toBe(
      `/v1/rooms/${second.roomId}/join`,
    )
  })

  it('좁은 폭 모양 카드 전체 버튼도 같은 흐름으로 입장하고 넘긴다', async () => {
    givenReadyExtension()
    const { user, router } = await openMain({ isWide: false })

    await user.click(compactCard(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeVisible()
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('좁은 폭 모양 카드는 방 주소 링크도 보이는 참여하기 글씨도 없는 카드 전체 버튼이다', async () => {
    givenReadyExtension()
    await openMain({ isWide: false })

    const compact = compactCard(MOCK_ROOM_R1_ID)

    expect(within(compact).queryByRole('link')).toBeNull()
    expect(compact).not.toHaveTextContent(ko['cowatch.room.join'])
  })

  it('비회원 쿠키가 없는 사람이 좁은 폭 카드를 누르면 입장 없이 그 방 모달의 나이 질문으로 옮긴다', async () => {
    givenReadyExtension()
    const { router } = await openMain({ signedIn: false, isWide: false })

    await userEvent.setup().click(compactCard(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByRole('dialog', {
        name: ko['cowatch.guest.age.title'],
      }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(
      `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    )
    expect(joinRequests()).toHaveLength(0)
  })

  it('PC 크롬 계열이 아니면 좁은 폭 카드를 누르면 open-room 없이 입장한 뒤 채팅 화면으로 간다', async () => {
    givenReadyExtension()
    clearUserAgentData()
    const { user, router } = await openMain({ isWide: false })

    await user.click(compactCard(MOCK_ROOM_R1_ID))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${MOCK_ROOM_R1_ID}/chat`,
      ),
    )
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('비회원 쿠키가 없는 사람이 큰 카드의 참여하기를 누르면 방을 조회하지 않고 나이 질문으로 옮기며 로그인 창은 뜨지 않는다', async () => {
    givenReadyExtension()
    const { user, router } = await openMain({ signedIn: false })

    await user.click(bigCardJoin(MOCK_ROOM_R1_ID))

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

  it('입장 응답이 늦는 동안 두 번 눌러도 입장 요청은 1회이고 요청 중에는 버튼이 막힌다', async () => {
    givenReadyExtension()
    let release: () => void = () => {}
    const joined = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.post('*/v1/rooms/:roomId/join', async () => {
        await joined
        return HttpResponse.json(
          toMockSnapshot(mockRoom(MOCK_ROOM_R1_ID), { isMember: true }),
        )
      }),
    )
    const { user } = await openMain()
    const button = bigCardJoin(MOCK_ROOM_R1_ID)

    await user.click(button)
    await waitFor(() => expect(joinRequests()).toHaveLength(1))
    expect(button).toBeDisabled()
    await user.click(button)

    act(() => release())
    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeVisible()
    expect(joinRequests()).toHaveLength(1)
  })
})

describe('메인 배너 방 장 확장 확인', () => {
  it('세션이 확정되기 전에는 확인을 보내지 않고, 로그인으로 확정돼 방 카드가 뜨면 한 번 보낸다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    let release: () => void = () => {}
    const refreshed = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.post('*/auth/refresh', async () => {
        await refreshed
        return HttpResponse.json({ accessToken: 'mock-access-token' })
      }),
    )
    await renderApp({ initialPath: '/' })

    // 재발급 응답 전 — 방 요청은 나가도 메인 본문은 세션 확정 뒤에 그린다.
    await waitFor(() =>
      expect(
        requests.some(({ url }) => url.pathname === '/v1/visitors/rooms'),
      ).toBe(true),
    )
    expect(
      screen.queryByRole('region', { name: ko['mainBanner.label'] }),
    ).not.toBeInTheDocument()
    expect(sentOfType('ping')).toHaveLength(0)

    act(() => release())

    await findBannerRegion()
    await waitFor(() => expect(sentOfType('ping')).toHaveLength(1))
  })

  it('방 카드가 뜬 뒤 확인을 한 번 보내고, 참여하기 때는 다시 확인하지 않고 들고 있던 결과로 판정한다', async () => {
    givenReadyExtension()
    let pingsAtJoin: number | undefined
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'POST' && request.url.endsWith('/join')) {
        pingsAtJoin = sentOfType('ping').length
      }
    })
    const { user } = await openMain()

    await waitFor(() => expect(sentOfType('ping')).toHaveLength(1))
    await user.click(bigCardJoin(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeVisible()
    expect(joinRequests()).toHaveLength(1)
    expect(pingsAtJoin).toBe(1)
  })

  it('공개방이 0개면 칸 배너만 나오고 확인을 보내지 않는다', async () => {
    givenReadyExtension()
    server.use(
      http.get('*/v1/visitors/rooms', () => HttpResponse.json(lobbyPage([]))),
    )
    setMockSignedIn(true)
    await renderApp({ initialPath: '/' })
    // 배너가 뜨면 0개 응답까지 처리된 것이다 — 방 장 없이 칸에 넣은 사진 배너만 남는다.
    await findBannerRegion()
    expect(
      within(bannerRegion()).queryByText(ko['cowatch.room.live']),
    ).not.toBeInTheDocument()
    expect(
      requests.some(({ url }) => url.pathname === '/v1/visitors/rooms'),
    ).toBe(true)

    expect(sentOfType('ping')).toHaveLength(0)
  })

  it('방 조회가 500이면 칸 배너만 나오고 확인을 보내지 않는다', async () => {
    givenReadyExtension()
    server.use(
      http.get('*/v1/visitors/rooms', () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'x', status: 500 },
          { status: 500 },
        ),
      ),
    )
    vi.spyOn(console, 'error').mockImplementation(() => {})
    setMockSignedIn(true)
    await renderApp({ initialPath: '/' })

    // 5xx는 운영 설정대로 한 번 더 받은 뒤 실패로 친다 — 그때 스켈레톤이 칸 배너로 바뀐다.
    await screen.findByRole(
      'region',
      { name: ko['mainBanner.label'] },
      { timeout: 4_000 },
    )
    expect(
      within(bannerRegion()).queryByText(ko['cowatch.room.live']),
    ).not.toBeInTheDocument()
    expect(sentOfType('ping')).toHaveLength(0)
  })

  it('블록 응답을 기다리는 스켈레톤 동안에는 확인을 보내지 않고, 카드가 뜨면 한 번 보낸다', async () => {
    givenReadyExtension()
    let release: () => void = () => {}
    const arrived = new Promise<void>((resolve) => {
      release = resolve
    })
    const rooms = getMockCowatchRooms()
      .filter((room) => room.visibility === 'PUBLIC')
      .slice(0, 5)
    server.use(
      http.get('*/v1/visitors/rooms', async () => {
        await arrived
        return HttpResponse.json(lobbyPage(rooms))
      }),
    )
    setMockSignedIn(true)
    await renderApp({ initialPath: '/' })
    expect(
      await screen.findByRole('status', { name: ko['mainBanner.loading'] }),
    ).toBeInTheDocument()
    expect(sentOfType('ping')).toHaveLength(0)

    act(() => release())

    await waitFor(() => expect(sentOfType('ping')).toHaveLength(1))
  })
})
