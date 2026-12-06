import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_JOIN_CODE } from '@/mocks/cowatch-catalog'
import {
  addMockRoom,
  getMockCowatchRooms,
  MOCK_ROOM_R1_ID,
  MOCK_ROOM_R2_ID,
} from '@/mocks/cowatch-rooms'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { i18n } from '@/lib/i18n'
import type { LobbyPage, RoomSummary } from '@/schemas/cowatch'
import {
  installTestExtension,
  sentOfType,
  setPingBehavior,
  setUserActivation,
  setUserAgentData,
  type ReplyBehavior,
} from '@/test/fake-extension'
import { setMatchingMediaQueries } from '@/test/match-media'
import {
  addRoomT1,
  addRoomT2,
  T1_TITLE,
  T2_TITLE,
} from '@/test/cowatch/tving-fixtures'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { BANNER_WIDE_QUERY } from './-MainBanner/MainBannerCarousel'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 같이보기 TVING 방의 OTT 표시·참여 창 이용권 줄·확장 규약(SPEC-FDH-409-web §4 케이스 5·28~44·51·59).
 *
 * TVING 방은 고정 데이터 T1(공개)·T2(비번방)를 목에 더한다. 확장은 가짜로 흉내 낸다 — 규약 2는 TVING을 모르고,
 * 3부터 안다(LD-17).
 */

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

function joinRequests() {
  return requests.filter(
    ({ method, url }) => method === 'POST' && url.pathname.endsWith('/join'),
  )
}

function protocol(protocolVersion: number): ReplyBehavior {
  return {
    kind: 'reply',
    response: { installed: true, protocolVersion },
  }
}

/** PC 크롬 + 그 규약 번호로 답하는 확장 + 살아 있는 활성화. */
function givenExtension(protocolVersion: number) {
  setUserAgentData()
  setUserActivation(true)
  installTestExtension(protocol(protocolVersion))
}

function eventsNamed(name: string): Record<string, unknown>[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params as Record<string, unknown>]
      : [],
  )
}

function mockRoom(roomId: string): RoomSummary {
  const room = getMockCowatchRooms().find(
    (candidate) => candidate.roomId === roomId,
  )
  if (room === undefined) throw new Error(`목에 방 ${roomId}가 없다`)
  return room
}

async function openLobby(path = '/cowatch', language?: 'ko' | 'en') {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: path, language })
  await screen.findAllByRole('article')
  return { ...rendered, user: userEvent.setup() }
}

/** 로비 첫 페이지를 이 방들로 덮는다. */
function givenLobby(items: RoomSummary[]) {
  const page: LobbyPage = {
    items,
    facets: { animes: [] },
    nextCursor: null,
    total: items.length,
  }
  server.use(http.get('*/v1/visitors/rooms', () => HttpResponse.json(page)))
}

function cardOf(title: string): HTMLElement {
  const heading = screen.getByRole('heading', { level: 3, name: title })
  const card = heading.closest('article')
  if (card === null) throw new Error(`「${title}」 카드가 없다`)
  return card
}

/** 카드 커버 위 왼쪽 줄의 배지 글자 — LIVE(또는 시작 시각) → 비번방 → OTT 차례. */
function coverBadges(title: string): string[] {
  const live = within(cardOf(title)).getByText(ko['cowatch.room.live'])
  const row = live.closest('span')?.parentElement
  if (row === null || row === undefined) throw new Error('배지 줄이 없다')
  return Array.from(row.children).map((child) => child.textContent)
}

function joinButtonOf(title: string) {
  return screen.getByRole('button', {
    name: i18n.t('cowatch.room.joinLabel', { title }),
  })
}

/** R1 요약에서 OTT 칸만 바꾼 것 — 키를 빼려면 `undefined`. */
function r1With(provider: string | undefined): RoomSummary {
  const { provider: _provider, ...rest } = mockRoom(MOCK_ROOM_R1_ID)
  void _provider
  return provider === undefined ? rest : { ...rest, provider }
}

const passLine = () => screen.queryByText(ko['cowatch.room.tvingPass'])

describe('로비·메인 OTT 표시', () => {
  // 케이스 5
  it('첫 페이지 항목 하나가 provider 키 없는 옛 요약이어도 페이지가 parse되고 그 카드 배지는 「넷플릭스」다', async () => {
    givenLobby([r1With(undefined), mockRoom(MOCK_ROOM_R2_ID)])

    await openLobby()

    const r1 = mockRoom(MOCK_ROOM_R1_ID).title
    expect(coverBadges(r1)).toStrictEqual([ko['cowatch.room.live'], '넷플릭스'])
  })

  // 케이스 33
  it('로비 카드 커버 위 배지 줄에 방 OTT 이름을 보여 T1은 LIVE·TVING, R1은 LIVE·넷플릭스다', async () => {
    addRoomT1()

    await openLobby()

    expect(coverBadges(T1_TITLE)).toStrictEqual([
      ko['cowatch.room.live'],
      'TVING',
    ])
    expect(coverBadges(mockRoom(MOCK_ROOM_R1_ID).title)).toStrictEqual([
      ko['cowatch.room.live'],
      '넷플릭스',
    ])
  })

  // 케이스 34
  it('TVING 비번방 카드는 LIVE·비번방·TVING 차례다', async () => {
    addRoomT2()

    await openLobby()

    expect(coverBadges(T2_TITLE)).toStrictEqual([
      ko['cowatch.room.live'],
      ko['cowatch.room.private'],
      'TVING',
    ])
  })

  // 케이스 35
  it('provider가 모르는 값(WAVVE)이면 OTT 배지를 뺀다', async () => {
    givenLobby([r1With('WAVVE')])

    await openLobby()

    expect(coverBadges(mockRoom(MOCK_ROOM_R1_ID).title)).toStrictEqual([
      ko['cowatch.room.live'],
    ])
  })

  // 케이스 36
  it.each([
    ['ko', '넷플릭스·TVING·쿠팡플레이에서 볼 수 있어요'],
    ['en', 'Works with Netflix, TVING, and Coupang Play'],
  ] as const)(
    '로비 제목 옆 칩에 지원 OTT 안내를 보인다 — %s',
    async (language, chip) => {
      await openLobby('/cowatch', language)

      const bundle = language === 'ko' ? ko : en
      const title = screen.getByRole('heading', {
        level: 1,
        name: bundle['cowatch.lobby.title'],
      })
      expect(title.parentElement).toHaveTextContent(chip)
    },
  )

  // 케이스 37
  it.each([
    ['hero', true],
    ['compact', false],
  ])(
    '메인 배너 방 장 %s에 T1이면 상태 배지 다음에 「TVING」이 온다',
    async (_label, isWide) => {
      const t1 = addRoomT1()
      givenLobby([t1, mockRoom(MOCK_ROOM_R1_ID)])
      if (isWide) setMatchingMediaQueries([BANNER_WIDE_QUERY])
      setMockSignedIn(true)
      await renderApp({ initialPath: '/' })
      const banner = await screen.findByRole('region', {
        name: ko['mainBanner.label'],
      })

      const [pill] = await within(banner).findAllByText('TVING')
      const row = pill?.parentElement
      expect(row?.children[0]).toHaveTextContent(ko['cowatch.room.live'])
      expect(row?.children[1]).toBe(pill)
      expect(row?.children[2]).toHaveTextContent(
        i18n.t('cowatch.room.viewers', { count: t1.viewerCount }),
      )
    },
  )
})

describe('확장 규약 — TVING 방', () => {
  // 케이스 28
  it('로비 TVING 방 「참여하기」에 확장 규약 2면 입장 없이 설치 안내 「업데이트」(ott=tving)로 보낸다', async () => {
    givenExtension(2)
    const t1 = addRoomT1()
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(T1_TITLE))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.searchStr).toBe(
      `?room=${t1.roomId}&reason=update&ott=tving`,
    )
    expect(joinRequests()).toHaveLength(0)
  })

  // 케이스 29·51
  it('로비 넷플릭스 방은 확장 규약 2여도 지금 판정대로 입장 1회·open-room 1회이고 방문 분석에 netflix를 싣는다', async () => {
    givenExtension(2)
    const { user } = await openLobby()

    await user.click(joinButtonOf(mockRoom(MOCK_ROOM_R1_ID).title))

    await waitFor(() => expect(sentOfType('open-room')).toHaveLength(1))
    expect(joinRequests()).toHaveLength(1)
    expect(eventsNamed('cowatch_room_join')).toStrictEqual([
      expect.objectContaining({ link_provider: 'netflix' }),
    ])
  })

  // 케이스 30·31
  it('TVING 방 설치 안내는 확장이 규약 2로 계속 답하면 「업데이트」에 머물고, 3으로 답하면 W11로 넘어가 TVING 문장을 보인다', async () => {
    givenExtension(2)
    const t1 = addRoomT1()
    setMockSignedIn(true)
    await renderApp({
      initialPath: `/cowatch/install?room=${t1.roomId}&reason=update&ott=tving`,
    })
    const update = await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.install.update.title'],
    })
    // 1초마다 다시 확인한다 — 두 번 더 답을 받아도 그대로다.
    await waitFor(() => expect(sentOfType('ping').length).toBeGreaterThan(2), {
      timeout: 4000,
    })
    expect(update).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', {
        name: ko['cowatch.install.confirmed.title'],
      }),
    ).not.toBeInTheDocument()

    setPingBehavior(protocol(3))

    expect(
      await screen.findByRole(
        'heading',
        { level: 1, name: '확장 프로그램을 찾았어요' },
        { timeout: 4000 },
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '이제 들어가려던 방으로 갈게요. TVING이 새 탭에서 열려요.',
      ),
    ).toBeInTheDocument()
  })

  it('설치 안내에 ott 없이 온 TVING 방은 W11 「이 방으로 입장」의 새 확인이 스냅샷 OTT로 판정해 「업데이트」로 다시 시작한다', async () => {
    givenExtension(2)
    const t1 = addRoomT1()
    setMockSignedIn(true)
    await renderApp({
      initialPath: `/cowatch/install?room=${t1.roomId}&reason=missing`,
    })
    await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.install.confirmed.title'],
    })
    const user = userEvent.setup()
    const enter = await screen.findByRole('button', {
      name: ko['cowatch.install.confirmed.join'],
    })

    await user.click(enter)

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: ko['cowatch.install.update.title'],
      }),
    ).toBeInTheDocument()
    expect(joinRequests()).toHaveLength(0)
  })

  // 케이스 32 — 웹 규약이 3이 되어(cowatch-extension#66) 웹이 뒤처지는 확장은 5부터다.
  it('로비 넷플릭스 방에 확장 규약 5면 웹이 뒤처져 reason=reload다', async () => {
    givenExtension(5)
    const { user, router } = await openLobby()

    await user.click(joinButtonOf(mockRoom(MOCK_ROOM_R1_ID).title))

    await waitFor(() =>
      expect(router.state.location.searchStr).toBe(
        `?room=${MOCK_ROOM_R1_ID}&reason=reload`,
      ),
    )
  })

  // 케이스 59
  it('설치 안내 첫 화면은 방이 정해지기 전이라 아는 OTT 이름을 모두 쓴다', async () => {
    // PC 크롬이지만 확장이 없다 — 설치 필요(W10)에 머문다.
    setUserAgentData()
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch/install?reason=missing' })

    expect(
      await screen.findByText(
        '넷플릭스·TVING·쿠팡플레이 옆에 채팅 창을 띄우고 방장과 재생 시점을 맞추는 데 써요. 한 번만 설치하면 돼요.',
      ),
    ).toBeInTheDocument()
  })
})

describe('이용권 줄', () => {
  // 케이스 39
  it('TVING 공개방 주소로 들어오면 4a 안내 「참여하기를 누르면 TVING 탭과 사이드 패널이 열려요.」 아래에 이용권 줄을 보인다', async () => {
    givenExtension(3)
    const t1 = addRoomT1()
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${t1.roomId}` })

    const dialog = await screen.findByRole('dialog')
    const hint = await within(dialog).findByText(
      '참여하기를 누르면 TVING 탭과 사이드 패널이 열려요.',
    )
    expect(hint.nextElementSibling).toHaveTextContent(
      '이 방은 TVING 이용권이 있어야 끝까지 볼 수 있어요',
    )
  })

  // 케이스 40
  it('TVING 비번방 주소로 들어오면 3a 비밀번호 칸 위에 이용권 줄을 보인다(가린 스냅샷에도 provider가 있다)', async () => {
    givenExtension(3)
    const t2 = addRoomT2()
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${t2.roomId}` })

    const dialog = await screen.findByRole('dialog')
    const line = await within(dialog).findByText(ko['cowatch.room.tvingPass'])
    const password = within(dialog).getByLabelText(ko['cowatch.join.password'])
    expect(
      line.compareDocumentPosition(password) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
  })

  // 케이스 41·51
  it('T1 카드 참여(확장 규약 3, 활성화 있음)는 확인 창 없이 3e 「TVING 탭과 같이보기 패널이 열려요…」 아래 이용권 줄을 보이고 방문 분석에 tving을 싣는다', async () => {
    givenExtension(3)
    addRoomT1()
    const { user } = await openLobby()

    await user.click(joinButtonOf(T1_TITLE))

    const done = await screen.findByText(ko['cowatch.handoff.done_TVING'])
    expect(done.nextElementSibling).toHaveTextContent(
      ko['cowatch.room.tvingPass'],
    )
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toStrictEqual([
      expect.objectContaining({
        message: expect.objectContaining({
          ottUrl: 'https://www.tving.com/player/E003275101',
        }),
      }),
    ])
    expect(eventsNamed('cowatch_room_join')).toStrictEqual([
      expect.objectContaining({ link_provider: 'tving' }),
    ])
  })

  // 케이스 42
  it('활성화가 식었으면 「TVING에서 열기」와 이용권 줄을 보이고, 누르면 open-room을 한 번 보낸다', async () => {
    givenExtension(3)
    addRoomT1()
    const { user } = await openLobby()
    setUserActivation(false)

    await user.click(joinButtonOf(T1_TITLE))

    const open = await screen.findByRole('button', { name: 'TVING에서 열기' })
    expect(passLine()).toBeInTheDocument()
    expect(sentOfType('open-room')).toHaveLength(0)

    await user.click(open)

    expect(sentOfType('open-room')).toHaveLength(1)
  })

  // 케이스 43
  it('넷플릭스 방의 4a·3a·3e에는 이용권 줄이 없고 문구는 지금 그대로다', async () => {
    givenExtension(2)
    setMockSignedIn(true)
    const r1 = await renderApp({
      initialPath: `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    })
    await screen.findByText(ko['cowatch.roomModal.joinHint_NETFLIX'])
    expect(ko['cowatch.roomModal.joinHint_NETFLIX']).toBe(
      '참여하기를 누르면 넷플릭스 탭과 사이드 패널이 열려요.',
    )
    expect(passLine()).not.toBeInTheDocument()
    r1.unmount()

    const r2 = await renderApp({
      initialPath: `/cowatch/rooms/${MOCK_ROOM_R2_ID}`,
    })
    await screen.findByLabelText(ko['cowatch.join.password'])
    expect(passLine()).not.toBeInTheDocument()
    r2.unmount()

    const { user } = await openLobby()
    await user.click(joinButtonOf(mockRoom(MOCK_ROOM_R1_ID).title))
    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    expect(passLine()).not.toBeInTheDocument()
  })

  // 케이스 44
  it('휴대폰 배치로 T1 방 주소에 들어오면 「들어가면 지금 보는 회차를 TVING으로 바로 열 수 있어요…」와 이용권 줄을 보인다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    const t1 = addRoomT1()
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${t1.roomId}` })

    const dialog = await screen.findByRole('dialog')
    expect(
      await within(dialog).findByText(
        '들어가면 지금 보는 회차를 TVING으로 바로 열 수 있어요. 영상 동기화(싱크)는 PC 크롬 확장에서 돼요.',
      ),
    ).toBeInTheDocument()
    expect(within(dialog).getByText(ko['cowatch.room.tvingPass'])).toBeVisible()
  })

  it('TVING 비번방은 비밀번호로 들어가도 3e 아래 이용권 줄이다', async () => {
    givenExtension(3)
    const t2 = addRoomT2()
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${t2.roomId}` })
    const user = userEvent.setup()
    const dialog = await screen.findByRole('dialog')

    await user.type(
      within(dialog).getByLabelText(ko['cowatch.join.password']),
      MOCK_JOIN_CODE,
    )
    await user.click(
      within(dialog).getByRole('button', { name: ko['cowatch.room.join'] }),
    )

    const done = await screen.findByText(ko['cowatch.handoff.done_TVING'])
    expect(done.nextElementSibling).toHaveTextContent(
      ko['cowatch.room.tvingPass'],
    )
  })
})

describe('방문 분석 — 모르는 OTT', () => {
  // 케이스 51
  it('모르는 OTT 방(WAVVE)에 참여하면 cowatch_room_join에서 link_provider 칸을 뺀다', async () => {
    givenExtension(2)
    const r1 = mockRoom(MOCK_ROOM_R1_ID)
    addMockRoom({
      roomId: 'r_000000000000700080000000000009c1',
      title: '모르는 OTT 방',
      visibility: 'PUBLIC',
      anime: r1.anime,
      episodeRange: r1.episodeRange,
      nowEpisode: r1.nowEpisode,
      host: r1.host,
      provider: 'WAVVE',
    })
    const { user } = await openLobby()

    await user.click(joinButtonOf('모르는 OTT 방'))

    await waitFor(() =>
      expect(eventsNamed('cowatch_room_join')).toHaveLength(1),
    )
    expect(eventsNamed('cowatch_room_join')[0]).not.toHaveProperty(
      'link_provider',
    )
  })
})
