import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import {
  getMockCowatchRooms,
  MOCK_ROOM_R1_ID,
  MOCK_ROOM_R2_ID,
} from '@/mocks/cowatch-rooms'
import { toMockSnapshot } from '@/mocks/cowatch-catalog'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  installTestExtension,
  sentOfType,
  setPingBehavior,
  setUserActivation,
  setUserAgentData,
  type ReplyBehavior,
} from '@/test/fake-extension'
import {
  CREATE_DRAFT_STORAGE_KEY,
  type CreateDraft,
} from '@/lib/cowatch-create-draft'
import type { RoomSummary } from '@/schemas/cowatch'
import ko from '@/locales/ko.json'

/**
 * `/cowatch/install` 설치 확인(W11)의 입장·목록으로·만들기 이어 하기와 만들던 방 요약
 * (SPEC-FDH-234-web-install §4).
 */

const R1 = MOCK_ROOM_R1_ID
const R2 = MOCK_ROOM_R2_ID

const MISSING: ReplyBehavior = { kind: 'lastError' }
const READY: ReplyBehavior = {
  kind: 'reply',
  response: { installed: true, protocolVersion: 2 },
}

/** 진격의 거인(작품 17) 시즌 2 1~4화 — 같이보기 회차 4127~4130. */
const DRAFT: CreateDraft = {
  cowatchTitleId: 17,
  animeTitle: { ko: '진격의 거인', en: 'Attack on Titan' },
  startCowatchEpisodeId: 4127,
  endCowatchEpisodeId: 4130,
  title: '3기 정주행',
  visibility: 'PUBLIC',
}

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

function requestsOf(method: string, pathname: string) {
  return requests.filter(
    (captured) =>
      captured.method === method && captured.url.pathname === pathname,
  )
}

function joinRequests() {
  return requests.filter(
    ({ method, url }) => method === 'POST' && url.pathname.endsWith('/join'),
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

function gate() {
  let release: () => void = () => {}
  const wait = new Promise<void>((resolve) => {
    release = resolve
  })
  return { wait, release: () => release() }
}

function writeDraft(draft: CreateDraft = DRAFT) {
  window.sessionStorage.setItem(
    CREATE_DRAFT_STORAGE_KEY,
    JSON.stringify({ v: 1, ...draft }),
  )
}

async function openInstall(
  path: string,
  { ping = READY, signedIn = true } = {},
) {
  setUserAgentData()
  setUserActivation(true)
  installTestExtension(ping)
  setMockSignedIn(signedIn)
  const rendered = await renderApp({ initialPath: path })
  return { ...rendered, user: userEvent.setup() }
}

/** R1 설치 확인 화면 — 방 카드까지 받은 뒤. */
async function openConfirmedRoom(roomId: string = R1, path?: string) {
  const opened = await openInstall(
    path ?? `/cowatch/install?room=${roomId}&reason=missing`,
  )
  await screen.findByRole('heading', {
    level: 1,
    name: ko['cowatch.install.confirmed.title'],
  })
  await screen.findByRole('heading', {
    level: 2,
    name: mockRoom(roomId).title,
  })
  return opened
}

function joinButton() {
  return screen.getByRole('button', {
    name: ko['cowatch.install.confirmed.join'],
  })
}

describe('/cowatch/install 이 방으로 입장', () => {
  // #35
  it('공개방이면 확장을 새로 한 번 확인하고 입장 한 번 뒤 방을 한 번 넘기고 방 주소에 인계 완료를 보인다', async () => {
    const { user, router } = await openConfirmedRoom()
    const pingsBefore = sentOfType('ping').length
    // 방 주소로 옮긴 뒤 로비·방 모달도 확인을 보낸다 — 입장 요청 순간까지의 확인만 센다.
    let pingsAtJoin = -1
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'POST' && request.url.endsWith('/join')) {
        pingsAtJoin = sentOfType('ping').length
      }
    })

    await user.click(joinButton())

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(pingsAtJoin).toBe(pingsBefore + 1)
    expect(requestsOf('POST', `/v1/rooms/${R1}/join`)).toHaveLength(1)
    expect(sentOfType('open-room')).toStrictEqual([
      expect.objectContaining({
        message: expect.objectContaining({ type: 'open-room', roomId: R1 }),
      }),
    ])
    expect(router.state.location.pathname).toBe(`/cowatch/rooms/${R1}`)
  })

  // #36
  it.each([
    ['같은 주소로 돌아오는', 'missing'],
    ['사유가 바뀌는', 'update'],
  ])(
    '입장 때 새 확인에서 확장이 꺼져 있으면 — %s 경우 — 입장 없이 설치 필요로 다시 시작한다',
    async (_label, reason) => {
      const { user, router } = await openConfirmedRoom(
        R1,
        `/cowatch/install?room=${R1}&reason=${reason}`,
      )
      setPingBehavior(MISSING)

      await user.click(joinButton())

      expect(
        await screen.findByRole('heading', {
          level: 1,
          name: ko['cowatch.install.missing.title'],
        }),
      ).toBeVisible()
      await waitFor(() =>
        expect(router.state.location.searchStr).toBe(
          `?room=${R1}&reason=missing`,
        ),
      )
      expect(joinRequests()).toHaveLength(0)
    },
  )

  // #37
  it('비번방이면 입장하지 않고 방 주소로 옮겨 비밀번호 모달을 연다', async () => {
    const { user, router } = await openConfirmedRoom(R2)

    await user.click(joinButton())

    expect(
      await screen.findByText(ko['cowatch.join.privateTitle']),
    ).toBeVisible()
    expect(router.state.location.pathname).toBe(`/cowatch/rooms/${R2}`)
    expect(joinRequests()).toHaveLength(0)
  })

  // #38
  it('방확인이 실패해 방 스냅샷이 없으면 방 주소로 push 이동한다', async () => {
    let calls = 0
    server.use(
      http.get(`*/v1/rooms/${R1}`, () => {
        calls += 1
        return calls === 1 ? undefined : problem(500, 'about:blank')
      }),
    )
    const { user, router } = await openInstall(
      `/cowatch/install?room=${R1}&reason=missing`,
      { ping: MISSING },
    )
    await screen.findByRole('heading', { level: 2, name: mockRoom(R1).title })
    setPingBehavior(READY)
    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
    )
    await screen.findByText(
      ko['cowatch.handoffTarget.loadFailed'],
      {},
      { timeout: 4_000 },
    )
    const historyBefore = router.history.length

    await user.click(joinButton())

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/cowatch/rooms/${R1}`),
    )
    expect(router.history.length).toBe(historyBefore + 1)
  })

  // #39
  it('연속 두 번 눌러도 입장은 한 번이고 진행 중에는 버튼이 막힌다', async () => {
    const join = gate()
    server.use(
      http.post(`*/v1/rooms/${R1}/join`, async () => {
        await join.wait
      }),
    )
    const { user } = await openConfirmedRoom()

    await user.click(joinButton())
    await waitFor(() => expect(joinButton()).toBeDisabled())
    await user.click(joinButton())

    expect(joinRequests()).toHaveLength(1)
    join.release()
    await waitFor(() => expect(sentOfType('open-room')).toHaveLength(1))
  })

  // #40
  it('비회원 쿠키가 없는 사람이 입장을 누르면 그 방 모달의 나이 질문으로 옮긴다', async () => {
    const { user, router } = await openInstall(
      `/cowatch/install?room=${R1}&reason=missing`,
      { signedIn: false },
    )
    await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.install.confirmed.title'],
    })

    await user.click(joinButton())

    expect(
      await screen.findByRole('dialog', {
        name: ko['cowatch.guest.age.title'],
      }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/cowatch/rooms/${R1}`)
    expect(joinRequests()).toHaveLength(0)
  })

  // #41
  it('입장이 끝난 방으로 거절되면 끝난 방 화면으로 간다', async () => {
    let isEnded = false
    server.use(
      http.post(`*/v1/rooms/${R1}/join`, () => problem(409, 'room-ended')),
      http.get(`*/v1/rooms/${R1}`, () =>
        isEnded
          ? HttpResponse.json(
              toMockSnapshot(
                {
                  ...mockRoom(R1),
                  status: 'ENDED',
                  endedAt: new Date().toISOString(),
                },
                { isMember: true },
              ),
            )
          : undefined,
      ),
    )
    const { user, router } = await openConfirmedRoom()
    isEnded = true

    await user.click(joinButton())

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: ko['cowatch.ended.title'],
      }),
    ).toBeVisible()
    expect(router.state.location.pathname).toBe('/cowatch/ended')
    expect(router.state.location.searchStr).toBe(`?room=${R1}`)
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  // #42
  it('목록으로를 누르면 같이보기 목록으로 간다', async () => {
    const { user, router } = await openConfirmedRoom()

    await user.click(
      screen.getByRole('link', { name: ko['cowatch.handoffTarget.list'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
  })
})

describe('/cowatch/install 만들던 방', () => {
  // #43
  it('입력값이 있으면 만들던 방 칸에 방 제목·작품명·회차 범위를 보이고 작품 상세를 한 번 받는다', async () => {
    writeDraft()
    await openInstall('/cowatch/install?create=1&reason=missing', {
      ping: MISSING,
    })

    expect(
      await screen.findByText(ko['cowatch.handoffTarget.creating']),
    ).toBeVisible()
    expect(screen.getByText('3기 정주행')).toBeVisible()
    expect(screen.getByText('진격의 거인')).toBeVisible()
    expect(await screen.findByText('시즌 2 · 1~4화')).toBeVisible()
    expect(requestsOf('GET', '/v1/cowatch/titles/17')).toHaveLength(1)
  })

  // #44
  it('작품 상세가 실패하면 범위 줄만 없다', async () => {
    server.use(
      http.get('*/v1/cowatch/titles/:id', () => problem(500, 'about:blank')),
    )
    writeDraft()
    await openInstall('/cowatch/install?create=1&reason=missing', {
      ping: MISSING,
    })

    expect(await screen.findByText('3기 정주행')).toBeVisible()
    await waitFor(
      () => expect(requestsOf('GET', '/v1/cowatch/titles/17')).toHaveLength(2),
      { timeout: 4_000 },
    )
    expect(screen.getByText('진격의 거인')).toBeVisible()
    expect(screen.queryByText(/^시즌 /)).not.toBeInTheDocument()
  })

  // #45
  it.each([
    ['회차 ID가 비었으면', { ...DRAFT, startCowatchEpisodeId: null }, 0],
    ['회차 ID가 상세에 없으면', { ...DRAFT, endCowatchEpisodeId: 9999 }, 1],
    [
      '작품 ID가 비었으면',
      { ...DRAFT, cowatchTitleId: null, animeTitle: null },
      0,
    ],
  ])('%s 범위 줄이 없다', async (_label, draft, detailRequests) => {
    writeDraft(draft)
    await openInstall('/cowatch/install?create=1&reason=missing', {
      ping: MISSING,
    })

    expect(await screen.findByText('3기 정주행')).toBeVisible()
    await waitFor(() =>
      expect(requestsOf('GET', '/v1/cowatch/titles/17')).toHaveLength(
        detailRequests,
      ),
    )
    expect(screen.queryByText(/^시즌 /)).not.toBeInTheDocument()
  })

  // #46
  it('입력값이 없으면 만들던 방 칸이 없고 설치 확인 버튼은 방 만들기로다', async () => {
    await openInstall('/cowatch/install?create=1&reason=missing')

    expect(
      await screen.findByRole('link', {
        name: ko['cowatch.install.confirmed.startCreate'],
      }),
    ).toBeVisible()
    expect(
      screen.queryByText(ko['cowatch.handoffTarget.creating']),
    ).not.toBeInTheDocument()
  })

  // #47
  it('같은 탭에서 새로고침해도 요약이 그대로다', async () => {
    writeDraft()
    const first = await openInstall(
      '/cowatch/install?create=1&reason=missing',
      {
        ping: MISSING,
      },
    )
    expect(await screen.findByText('시즌 2 · 1~4화')).toBeVisible()
    first.unmount()

    await openInstall('/cowatch/install?create=1&reason=missing', {
      ping: MISSING,
    })

    expect(await screen.findByText('3기 정주행')).toBeVisible()
    expect(await screen.findByText('시즌 2 · 1~4화')).toBeVisible()
  })

  // #48 #49 #50
  it('설치 확인 뒤 만들기 이어 하기를 누르면 만들기 모달이 입력값 그대로 열리고 입력값은 읽기만 하며 방은 만들지 않는다', async () => {
    writeDraft()
    const stored = window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)
    const { user, router } = await openInstall(
      '/cowatch/install?create=1&reason=missing',
      { ping: MISSING },
    )
    await screen.findByText('시즌 2 · 1~4화')
    expect(window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)).toBe(stored)
    setPingBehavior(READY)
    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
    )
    const resume = await screen.findByRole('link', {
      name: ko['cowatch.install.confirmed.resumeCreate'],
    })
    // 설치 안내를 다 지나도록 입력값은 읽기만 했다.
    expect(window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)).toBe(stored)
    const historyBefore = router.history.length

    await user.click(resume)

    const dialog = await screen.findByRole('dialog', {
      name: ko['cowatch.create.title'],
    })
    expect(router.state.location.pathname).toBe('/cowatch')
    expect(router.state.location.searchStr).toBe('?create=1')
    expect(router.history.length).toBe(historyBefore + 1)
    expect(
      await screen.findByDisplayValue('3기 정주행', {}, { timeout: 2_000 }),
    ).toBeInTheDocument()
    expect(dialog).toBeInTheDocument()
    expect(requestsOf('POST', '/v1/rooms')).toHaveLength(0)
    expect(sentOfType('open-room')).toHaveLength(0)
  })
})
