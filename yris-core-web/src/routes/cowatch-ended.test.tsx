import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { getMockCowatchRooms, MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { toMockSnapshot } from '@/mocks/cowatch-catalog'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { lobbyPage, roomSummary, rooms } from '@/test/cowatch-fixtures'
import { givenReadyExtension, sentOfType } from '@/test/fake-extension'
import { i18n } from '@/lib/i18n'
import { useAuthStore } from '@/stores/auth-store'
import type { RoomSummary } from '@/schemas/cowatch'
import ko from '@/locales/ko.json'

/**
 * `/cowatch/ended`(W12) — 끝난 방 안내와 같은 작품 공개방 추천(SPEC-FDH-234-web-install §4 · LD-6).
 *
 * 끝난 방 E1은 진격의 거인(작품 17)의 방이다 — 단건은 테스트마다 `server.use`로 준다.
 */

const E1 = `r_${'e'.repeat(32)}`

const ENDED_E1: RoomSummary = roomSummary({
  roomId: E1,
  title: '끝난 진격 방',
  status: 'ENDED',
  endedAt: new Date().toISOString(),
})

interface Captured {
  method: string
  url: URL
}

const requests: Captured[] = []

beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  requests.length = 0
  server.events.on('request:start', ({ request }) => {
    requests.push({ method: request.method, url: new URL(request.url) })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function lobbyRequests() {
  return requests.filter(({ url }) => url.pathname === '/v1/visitors/rooms')
}

function roomGets() {
  return requests.filter(
    ({ method, url }) => method === 'GET' && url.pathname === `/v1/rooms/${E1}`,
  )
}

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: type },
    { status },
  )
}

function givenE1(respond: () => Response) {
  server.use(http.get(`*/v1/rooms/${E1}`, respond))
}

function givenEndedE1() {
  givenE1(() =>
    HttpResponse.json(toMockSnapshot(ENDED_E1, { isMember: false })),
  )
}

function givenLobby(items: RoomSummary[]) {
  server.use(
    http.get('*/v1/visitors/rooms', () => HttpResponse.json(lobbyPage(items))),
  )
}

async function openEnded({ signedIn = true } = {}) {
  setMockSignedIn(signedIn)
  const rendered = await renderApp({ initialPath: `/cowatch/ended?room=${E1}` })
  expect(
    await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.ended.title'],
    }),
  ).toBeVisible()
  return { ...rendered, user: userEvent.setup() }
}

function joinLabel(room: RoomSummary) {
  return i18n.t('cowatch.room.joinLabel', { title: room.title })
}

async function waitForSuggestionsSettled() {
  await waitFor(() =>
    expect(
      screen.queryByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).not.toBeInTheDocument(),
  )
}

describe('/cowatch/ended 추천', () => {
  // #71
  it('끝난 방이면 같은 작품 공개방을 시청자순으로 한 번 받아 앞의 2개를 로비 카드로 보인다', async () => {
    givenEndedE1()
    const lobby = rooms(3, 's')
    givenLobby(lobby)
    await openEnded()

    expect(
      await screen.findByRole('button', { name: joinLabel(lobby[0]) }),
    ).toBeVisible()
    expect(
      screen.getByRole('button', { name: joinLabel(lobby[1]) }),
    ).toBeVisible()
    expect(
      screen.queryByRole('button', { name: joinLabel(lobby[2]) }),
    ).not.toBeInTheDocument()
    expect(screen.getAllByRole('article')).toHaveLength(2)
    expect(screen.getByText(ko['cowatch.ended.body'])).toBeVisible()
    expect(lobbyRequests()).toHaveLength(1)
    const params = lobbyRequests()[0]?.url.searchParams
    expect(params?.get('cowatchTitleId')).toBe('17')
    expect(params?.get('visibility')).toBe('PUBLIC')
    expect(params?.get('sort')).toBe('viewer_count_desc')
  })

  // #72
  it('같은 작품 공개방이 하나면 카드도 하나다', async () => {
    givenEndedE1()
    givenLobby(rooms(1, 's'))
    await openEnded()

    await waitForSuggestionsSettled()
    expect(await screen.findAllByRole('article')).toHaveLength(1)
  })

  // #73
  it('같은 작품 공개방이 없으면 카드 없이 방이 닫혔다는 설명과 같이보기 목록으로만 보인다', async () => {
    givenEndedE1()
    givenLobby([])
    await openEnded()

    expect(
      await screen.findByText(ko['cowatch.ended.bodyNoRooms']),
    ).toBeVisible()
    await waitForSuggestionsSettled()
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: ko['cowatch.handoffTarget.toList'] }),
    ).toHaveAttribute('href', '/cowatch')
  })

  // #74
  it('끝난 방이 404면 추천을 받지 않고 카드가 없다', async () => {
    givenE1(() => problem(404, 'room-not-found'))
    await openEnded()

    await waitFor(() => expect(roomGets()).toHaveLength(1))
    await waitForSuggestionsSettled()
    expect(lobbyRequests()).toHaveLength(0)
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
    expect(screen.getByText(ko['cowatch.ended.bodyNoRooms'])).toBeVisible()
  })

  // #75
  it('그 방이 아직 진행 중이면 방 주소로 교체 이동한다', async () => {
    givenE1(() =>
      HttpResponse.json(
        toMockSnapshot(
          { ...ENDED_E1, status: 'LIVE', endedAt: null },
          { isMember: false },
        ),
      ),
    )
    setMockSignedIn(true)
    const { router } = await renderApp({
      initialPath: `/cowatch/ended?room=${E1}`,
    })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/cowatch/rooms/${E1}`),
    )
    expect(router.history.length).toBe(1)
  })

  // #76
  it('비회원이면 방도 추천도 받지 않고 카드가 없다', async () => {
    givenEndedE1()
    await openEnded({ signedIn: false })

    // 세션이 비로그인으로 확정될 때까지 — 흔적 없는 비회원은 재발급을 보내지 않으므로 그 요청을
    // 기다릴 수 없다(FDH-234 SD-33).
    await waitFor(() =>
      expect(useAuthStore.getState().isSessionResolved).toBe(true),
    )
    await waitForSuggestionsSettled()
    expect(roomGets()).toHaveLength(0)
    expect(lobbyRequests()).toHaveLength(0)
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
  })

  // #77
  it('추천 조회가 실패하면 오류 화면 없이 카드만 없다', async () => {
    givenEndedE1()
    server.use(
      http.get('*/v1/visitors/rooms', () => problem(500, 'about:blank')),
    )
    await openEnded()

    await waitFor(() => expect(lobbyRequests()).toHaveLength(2), {
      timeout: 4_000,
    })
    await waitForSuggestionsSettled()
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
    expect(screen.getByText(ko['cowatch.ended.bodyNoRooms'])).toBeVisible()
    expect(
      screen.getByRole('heading', {
        level: 1,
        name: ko['cowatch.ended.title'],
      }),
    ).toBeVisible()
  })

  // #78
  it('추천 결과에 끝난 방이 섞여 있어도 그 방 카드는 없다', async () => {
    givenEndedE1()
    const others = rooms(2, 's')
    givenLobby([{ ...ENDED_E1, status: 'LIVE' }, ...others])
    await openEnded()

    const cards = await screen.findAllByRole('article')
    expect(cards).toHaveLength(2)
    expect(
      screen.queryByRole('button', { name: joinLabel(ENDED_E1) }),
    ).not.toBeInTheDocument()
    others.forEach((room) => {
      expect(
        within(screen.getByRole('list')).getByRole('button', {
          name: joinLabel(room),
        }),
      ).toBeVisible()
    })
  })

  // #79
  it('추천 카드의 참여하기는 입장을 한 번 요청하고 방을 한 번 넘긴다', async () => {
    givenReadyExtension()
    givenEndedE1()
    const r1 = getMockCowatchRooms().find(
      (room) => room.roomId === MOCK_ROOM_R1_ID,
    )
    if (r1 === undefined) throw new Error('목에 R1이 없다')
    givenLobby([r1])
    const { user } = await openEnded()

    await user.click(await screen.findByRole('button', { name: joinLabel(r1) }))

    await waitFor(() => expect(sentOfType('open-room')).toHaveLength(1))
    expect(
      requests.filter(
        ({ method, url }) =>
          method === 'POST' &&
          url.pathname === `/v1/rooms/${MOCK_ROOM_R1_ID}/join`,
      ),
    ).toHaveLength(1)
  })
})
