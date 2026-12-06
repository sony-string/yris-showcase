import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { getMockCowatchRooms, MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { toMockSnapshot } from '@/mocks/cowatch-catalog'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  clearUserAgentData,
  installTestExtension,
  sentOfType,
  setPingBehavior,
  setUserActivation,
  setUserAgentData,
  type ReplyBehavior,
} from '@/test/fake-extension'
import { resetBootSession } from '@/lib/boot-session'
import { resetAuthStore, useAuthStore } from '@/stores/auth-store'
import { roomQueryOptions } from '@/api/cowatch-rooms'
import type { RoomSummary } from '@/schemas/cowatch'
import ko from '@/locales/ko.json'

/**
 * `/cowatch/install` — 주소와 대상, 첫 그림과 확인 결과, 「다시 확인」, 스토어 링크, 방 카드와 방확인,
 * 포커스(SPEC-FDH-234-web-install §4). 케이스 번호는 각 테스트 위 주석이다.
 *
 * 확인은 1초마다 다시 나간다 — 여기서는 진짜 시계로 두고, 간격·숨긴 탭은 `cowatch-install-polling`이
 * 가짜 시계로 본다.
 */

const R1 = MOCK_ROOM_R1_ID

const MISSING: ReplyBehavior = { kind: 'lastError' }
const SILENT: ReplyBehavior = { kind: 'silent' }

function protocol(version: number): ReplyBehavior {
  return {
    kind: 'reply',
    response: { installed: true, protocolVersion: version },
  }
}

const READY = protocol(4)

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

function roomGets(roomId: string = R1) {
  return requests.filter(
    ({ method, url }) =>
      method === 'GET' && url.pathname === `/v1/rooms/${roomId}`,
  )
}

function anyRoomGets() {
  return requests.filter(
    ({ method, url }) =>
      method === 'GET' && /^\/v1\/rooms\/[^/]+$/.test(url.pathname),
  )
}

function mockRoom(roomId: string): RoomSummary {
  const room = getMockCowatchRooms().find(
    (candidate) => candidate.roomId === roomId,
  )
  if (room === undefined) throw new Error(`목에 방 ${roomId}가 없다`)
  return room
}

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: type },
    { status },
  )
}

/** 응답을 테스트가 직접 풀어 주는 관문. */
function gate() {
  let release: () => void = () => {}
  const wait = new Promise<void>((resolve) => {
    release = resolve
  })
  return { wait, release: () => release() }
}

/** PC 크롬 + 살아 있는 활성화 + 확인 동작이 주어진 확장. */
function givenExtension(ping: ReplyBehavior) {
  setUserAgentData()
  setUserActivation(true)
  installTestExtension(ping)
}

async function openInstall(path: string, { signedIn = true } = {}) {
  setMockSignedIn(signedIn)
  const rendered = await renderApp({ initialPath: path })
  return { ...rendered, user: userEvent.setup() }
}

function heading(key: keyof typeof ko) {
  return screen.findByRole('heading', { level: 1, name: ko[key] })
}

/** R1 단건 — 첫 번째는 목 그대로 두고, 그 뒤 응답만 바꾼다(방확인의 재조회). */
function overrideRefetch(respond: () => Response | Promise<Response>) {
  let calls = 0
  server.use(
    http.get(`*/v1/rooms/${R1}`, () => {
      calls += 1
      return calls === 1 ? undefined : respond()
    }),
  )
}

/** W10에서 R1 카드를 받은 뒤 확장을 설치된 것으로 바꾸고 「설치했어요, 다시 확인」을 누른다. */
async function passFromW10WithCard() {
  givenExtension(MISSING)
  const opened = await openInstall(`/cowatch/install?room=${R1}&reason=missing`)
  await screen.findByRole('heading', { level: 2, name: mockRoom(R1).title })
  setPingBehavior(READY)
  await opened.user.click(
    screen.getByRole('button', { name: ko['cowatch.install.missing.recheck'] }),
  )
  return opened
}

describe('/cowatch/install 대상', () => {
  // #2 #3
  it.each([
    ['방 형식 틀림', '/cowatch/install?room=abc'],
    ['인자 없음', '/cowatch/install'],
  ])(
    '%s이면 방을 받지 않고 대상 칸 없이 확인 뒤 같이보기 목록으로만 보인다',
    async (_label, path) => {
      givenExtension(READY)
      await openInstall(path)

      expect(await heading('cowatch.install.confirmed.title')).toBeVisible()
      expect(anyRoomGets()).toHaveLength(0)
      expect(
        screen.queryByText(ko['cowatch.handoffTarget.room']),
      ).not.toBeInTheDocument()
      expect(
        screen.getByRole('link', { name: ko['cowatch.handoffTarget.toList'] }),
      ).toHaveAttribute('href', '/cowatch')
      expect(
        screen.queryByRole('button', {
          name: ko['cowatch.install.confirmed.join'],
        }),
      ).not.toBeInTheDocument()
      expect(
        screen.queryByRole('link', { name: ko['cowatch.handoffTarget.list'] }),
      ).not.toBeInTheDocument()
    },
  )

  // #4
  it('방과 만들기가 함께 있으면 방 대상으로 그린다', async () => {
    givenExtension(MISSING)
    await openInstall(`/cowatch/install?room=${R1}&create=1&reason=missing`)

    expect(
      await screen.findByRole('heading', {
        level: 2,
        name: mockRoom(R1).title,
      }),
    ).toBeVisible()
    expect(screen.getByText(ko['cowatch.handoffTarget.room'])).toBeVisible()
    expect(
      screen.queryByText(ko['cowatch.handoffTarget.creating']),
    ).not.toBeInTheDocument()
  })

  // #5
  it('설치 안내 주소를 새로고침하거나 새 탭으로 열어도 같은 방 카드이고 입장 대상도 그 방이다', async () => {
    const path = `/cowatch/install?room=${R1}&reason=missing`
    givenExtension(READY)
    const first = await openInstall(path)
    expect(
      await screen.findByRole('heading', {
        level: 2,
        name: mockRoom(R1).title,
      }),
    ).toBeVisible()
    first.unmount()
    // 새 탭 — 세션을 처음부터 다시 확정한다.
    resetAuthStore()
    resetBootSession()

    const second = await openInstall(path)
    expect(
      await screen.findByRole('heading', {
        level: 2,
        name: mockRoom(R1).title,
      }),
    ).toBeVisible()
    await heading('cowatch.install.confirmed.title')
    await second.user.click(
      screen.getByRole('button', {
        name: ko['cowatch.install.confirmed.join'],
      }),
    )

    await waitFor(() =>
      expect(
        requests.filter(
          ({ method, url }) =>
            method === 'POST' && url.pathname === `/v1/rooms/${R1}/join`,
        ),
      ).toHaveLength(1),
    )
  })
})

describe('/cowatch/install 첫 그림과 확인 결과', () => {
  // #7
  it('reason=update로 열어도 확인이 통과하면 업데이트 안내 뒤 설치 확인이 된다', async () => {
    givenExtension({ ...protocol(4), delayMs: 50 } as ReplyBehavior)
    await openInstall('/cowatch/install?reason=update')

    expect(
      screen.getByRole('heading', {
        level: 1,
        name: ko['cowatch.install.update.title'],
      }),
    ).toBeVisible()
    expect(await heading('cowatch.install.confirmed.title')).toBeVisible()
  })

  // #8
  it('reason이 없고 확인이 무응답이면 설치 필요다', async () => {
    givenExtension(SILENT)
    await openInstall('/cowatch/install')

    expect(await heading('cowatch.install.missing.title')).toBeVisible()
  })

  // #9
  it.each([
    [
      '모바일 크롬',
      () => setUserAgentData({ brands: ['Google Chrome'], mobile: true }),
    ],
    ['userAgentData 없음', () => clearUserAgentData()],
  ])(
    '%s면 확인을 보내지 않고 방 주소로 교체 이동한다(방 모달의 채팅 참여)',
    async (_label, given) => {
      installTestExtension(READY)
      given()
      const { router } = await openInstall(
        `/cowatch/install?room=${R1}&reason=missing`,
      )

      await waitFor(() =>
        expect(router.state.location.pathname).toBe(`/cowatch/rooms/${R1}`),
      )
      expect(router.history.length).toBe(1)
      expect(sentOfType('ping')).toHaveLength(0)
    },
  )

  // #10 #11 #12 #13
  it.each([
    ['확장 뒤처짐 -1', protocol(-1), 'cowatch.install.update.title'],
    ['웹 뒤처짐 5', protocol(5), 'cowatch.install.reload.title'],
    [
      '응답 모양 다름',
      { kind: 'reply', response: { installed: true } } as ReplyBehavior,
      'cowatch.install.update.title',
    ],
    ['직전 규약 2', protocol(2), 'cowatch.install.confirmed.title'],
  ] as const)(
    '%s면 그 안내를 그리고 넘김은 보내지 않는다',
    async (_label, ping, titleKey) => {
      givenExtension(ping)
      await openInstall('/cowatch/install?reason=missing')

      expect(await heading(titleKey)).toBeVisible()
      expect(sentOfType('open-room')).toHaveLength(0)
    },
  )
})

describe('/cowatch/install 다시 확인과 스토어 링크', () => {
  // #19
  it('설치했어요 다시 확인에도 확장이 없으면 아직 찾지 못했다고 상태 줄에 알린다', async () => {
    givenExtension(MISSING)
    const { user } = await openInstall('/cowatch/install?reason=missing')
    await heading('cowatch.install.missing.title')

    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
    )

    expect(
      await screen.findByText(ko['cowatch.install.notFound']),
    ).toHaveAttribute('role', 'status')
  })

  // #20
  it('설치했어요 다시 확인이 통과하면 설치 확인이다', async () => {
    givenExtension(MISSING)
    const { user } = await openInstall('/cowatch/install?reason=missing')
    await heading('cowatch.install.missing.title')
    setPingBehavior(READY)

    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
    )

    expect(await heading('cowatch.install.confirmed.title')).toBeVisible()
  })

  // #22
  it('크롬 웹 스토어 링크는 확장 ID로 조립한 주소를 새 탭으로 연다', async () => {
    givenExtension(MISSING)
    await openInstall('/cowatch/install?reason=missing')

    const store = await screen.findByRole('link', {
      name: ko['cowatch.install.store'],
    })
    expect(store).toHaveAttribute(
      'href',
      'https://chromewebstore.google.com/detail/abcdefghijklmnopabcdefghijklmnop',
    )
    expect(store).toHaveAttribute('target', '_blank')
    expect(store.getAttribute('rel')).toContain('noopener')
  })
})

describe('/cowatch/install 방 카드', () => {
  // #24
  it('로그인 상태면 설치 필요 화면 대상 칸에 방 카드를 그리고 참여하기는 없다', async () => {
    givenExtension(MISSING)
    await openInstall(`/cowatch/install?room=${R1}&reason=missing`)
    const r1 = mockRoom(R1)

    const title = await screen.findByRole('heading', {
      level: 2,
      name: r1.title,
    })
    const card = title.closest('article')
    if (card === null) throw new Error('방 카드가 없다')
    expect(within(card).getByText(ko['cowatch.room.live'])).toBeVisible()
    expect(within(card).getByText('진격의 거인')).toBeVisible()
    expect(within(card).getByText('지금 5화')).toBeVisible()
    expect(within(card).getByText('시즌 2 · 1~12화')).toBeVisible()
    expect(within(card).getByText(/^방장 민우 · /)).toBeVisible()
    expect(within(card).getByText('시청자 200명')).toBeInTheDocument()
    expect(
      within(card).queryByRole('button', { name: /참여하기/ }),
    ).not.toBeInTheDocument()
    expect(screen.getByText(ko['cowatch.handoffTarget.room'])).toBeVisible()
  })

  // #25
  it('비회원이면 방을 받지 않고 대상 칸이 없다', async () => {
    givenExtension(MISSING)
    await openInstall(`/cowatch/install?room=${R1}&reason=missing`, {
      signedIn: false,
    })

    expect(await heading('cowatch.install.missing.title')).toBeVisible()
    // 세션이 비로그인으로 확정될 때까지 — 흔적 없는 비회원은 재발급을 보내지 않으므로 그 요청을
    // 기다릴 수 없다(FDH-234 SD-33).
    await waitFor(() =>
      expect(useAuthStore.getState().isSessionResolved).toBe(true),
    )
    expect(roomGets()).toHaveLength(0)
    expect(
      screen.queryByText(ko['cowatch.handoffTarget.room']),
    ).not.toBeInTheDocument()
  })

  // #26
  it('부팅 재발급 중에 열면 세션이 확정된 뒤 방을 한 번 받는다', async () => {
    const refresh = gate()
    server.use(
      http.post('*/auth/refresh', async () => {
        await refresh.wait
      }),
    )
    givenExtension(MISSING)
    await openInstall(`/cowatch/install?room=${R1}&reason=missing`)

    expect(
      await screen.findByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).toBeInTheDocument()
    expect(roomGets()).toHaveLength(0)

    refresh.release()

    expect(
      await screen.findByRole('heading', {
        level: 2,
        name: mockRoom(R1).title,
      }),
    ).toBeVisible()
    expect(roomGets()).toHaveLength(1)
  })

  // #25 뒤 로그인 — 받기 전의 캐시는 쓰지 않는다(§2 useHandoffRoom)
  it('비회원으로 뜬 화면에서 로그인하면 캐시에 방이 있어도 방을 한 번 받아 카드를 그린다', async () => {
    givenExtension(MISSING)
    const { router, queryClient } = await openInstall('/cowatch', {
      signedIn: false,
    })
    // 화면이 뜨기 전에 60초 안의 방 캐시가 있다.
    queryClient.setQueryData(
      roomQueryOptions(R1).queryKey,
      toMockSnapshot(mockRoom(R1), { isMember: false }),
    )
    await act(async () => {
      await router.navigate({
        to: '/cowatch/install',
        search: { room: R1, reason: 'missing' },
      })
    })
    expect(await heading('cowatch.install.missing.title')).toBeVisible()
    await waitFor(() =>
      expect(useAuthStore.getState().isSessionResolved).toBe(true),
    )
    expect(roomGets()).toHaveLength(0)
    expect(
      screen.queryByText(ko['cowatch.handoffTarget.room']),
    ).not.toBeInTheDocument()

    setMockSignedIn(true)
    act(() => {
      useAuthStore.getState().setAccessToken('test-access-token')
    })

    expect(
      await screen.findByRole('heading', {
        level: 2,
        name: mockRoom(R1).title,
      }),
    ).toBeVisible()
    expect(roomGets()).toHaveLength(1)
  })

  // #27
  it('방 조회가 404면 대상 칸이 없고 다른 버튼은 그대로다', async () => {
    server.use(
      http.get(`*/v1/rooms/${R1}`, () => problem(404, 'room-not-found')),
    )
    givenExtension(MISSING)
    await openInstall(`/cowatch/install?room=${R1}&reason=missing`)

    await waitFor(() => expect(roomGets()).toHaveLength(1))
    await waitFor(() =>
      expect(
        screen.queryByRole('status', { name: ko['cowatch.lobby.loading'] }),
      ).not.toBeInTheDocument(),
    )
    expect(
      screen.queryByText(ko['cowatch.handoffTarget.room']),
    ).not.toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: ko['cowatch.install.store'] }),
    ).toBeVisible()
    expect(
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
    ).toBeVisible()
  })

  // #28 #29
  it('방 조회가 503이면 불러오지 못했다는 안내와 다시 시도를 보이고, 다시 시도가 성공하면 카드가 보인다', async () => {
    let isDown = true
    server.use(
      http.get(`*/v1/rooms/${R1}`, () =>
        isDown ? problem(503, 'about:blank') : undefined,
      ),
    )
    givenExtension(MISSING)
    const { user } = await openInstall(
      `/cowatch/install?room=${R1}&reason=missing`,
    )

    expect(
      await screen.findByText(
        ko['cowatch.handoffTarget.loadFailed'],
        {},
        { timeout: 4_000 },
      ),
    ).toBeVisible()
    expect(
      screen.getByRole('link', { name: ko['cowatch.install.store'] }),
    ).toBeVisible()

    isDown = false
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.handoffTarget.retry'] }),
    )

    expect(
      await screen.findByRole('heading', {
        level: 2,
        name: mockRoom(R1).title,
      }),
    ).toBeVisible()
  })
})

describe('/cowatch/install 방확인', () => {
  // #30
  it('확인이 통과하면 방을 한 번 더 받아 진행 중이면 이 방으로 입장과 목록으로를 보인다', async () => {
    await passFromW10WithCard()

    expect(await heading('cowatch.install.confirmed.title')).toBeVisible()
    expect(roomGets()).toHaveLength(2)
    expect(
      screen.getByRole('button', {
        name: ko['cowatch.install.confirmed.join'],
      }),
    ).toBeEnabled()
    expect(
      screen.getByRole('link', { name: ko['cowatch.handoffTarget.list'] }),
    ).toHaveAttribute('href', '/cowatch')
  })

  // #31 #32
  it.each([
    [
      'ENDED',
      () =>
        HttpResponse.json(
          toMockSnapshot(
            {
              ...mockRoom(R1),
              status: 'ENDED',
              endedAt: new Date().toISOString(),
            },
            { isMember: true },
          ),
        ),
    ],
    ['404', () => problem(404, 'room-not-found')],
  ])(
    '재조회가 %s면 끝난 방 화면으로 교체 이동한다',
    async (_label, respond) => {
      overrideRefetch(respond)
      const { router } = await passFromW10WithCard()

      await waitFor(() =>
        expect(router.state.location.pathname).toBe('/cowatch/ended'),
      )
      expect(router.state.location.searchStr).toBe(`?room=${R1}`)
      expect(router.history.length).toBe(1)
    },
  )

  // #33
  it.each([
    ['500', () => problem(500, 'about:blank')],
    [
      "status 'PAUSED'",
      () =>
        HttpResponse.json(
          toMockSnapshot(
            { ...mockRoom(R1), status: 'PAUSED' },
            { isMember: true },
          ),
        ),
    ],
  ])(
    '재조회가 %s면 설치 확인에 실패 칸을 보이고 이 방으로 입장은 남는다',
    async (_label, respond) => {
      overrideRefetch(respond)
      await passFromW10WithCard()

      expect(
        await screen.findByText(
          ko['cowatch.handoffTarget.loadFailed'],
          {},
          { timeout: 4_000 },
        ),
      ).toBeVisible()
      expect(
        screen.getByRole('heading', {
          level: 1,
          name: ko['cowatch.install.confirmed.title'],
        }),
      ).toBeVisible()
      expect(
        screen.getByRole('button', {
          name: ko['cowatch.install.confirmed.join'],
        }),
      ).toBeVisible()
    },
  )

  // #34
  it('방확인 재조회가 늦으면 응답 전까지 이전 화면 그대로다', async () => {
    const refetch = gate()
    let calls = 0
    server.use(
      http.get(`*/v1/rooms/${R1}`, async () => {
        calls += 1
        if (calls > 1) await refetch.wait
      }),
    )
    await passFromW10WithCard()

    await waitFor(() => expect(roomGets()).toHaveLength(2))
    expect(
      screen.getByRole('heading', {
        level: 1,
        name: ko['cowatch.install.missing.title'],
      }),
    ).toBeVisible()
    expect(
      screen.queryByRole('heading', {
        name: ko['cowatch.install.confirmed.title'],
      }),
    ).not.toBeInTheDocument()

    refetch.release()

    expect(await heading('cowatch.install.confirmed.title')).toBeVisible()
  })
})

describe('/cowatch/install 포커스', () => {
  // #82
  it('설치 필요에서 설치 확인으로 바뀌면 새 제목으로 포커스를 옮기고 첫 그림에서는 옮기지 않는다', async () => {
    givenExtension(MISSING)
    const { user } = await openInstall('/cowatch/install?reason=missing')
    const first = await heading('cowatch.install.missing.title')
    expect(first).not.toHaveFocus()
    setPingBehavior(READY)

    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
    )

    const confirmed = await heading('cowatch.install.confirmed.title')
    await waitFor(() => expect(confirmed).toHaveFocus())
  })
})

describe('/cowatch/install 지원 브라우저 판별 정보 없음', () => {
  it('판별 정보가 없는 브라우저도 PC 크롬 계열 아님 화면으로 간다', async () => {
    clearUserAgentData()
    const { router } = await openInstall('/cowatch/install?create=1')

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/unsupported'),
    )
    expect(router.state.location.searchStr).toBe('?create=1')
  })
})
