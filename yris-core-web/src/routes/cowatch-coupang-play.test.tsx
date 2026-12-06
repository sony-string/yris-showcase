import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_JOIN_CODE, setMockCowatchTitle } from '@/mocks/cowatch-catalog'
import { getMockCowatchRooms, MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { i18n } from '@/lib/i18n'
import type { SyncStateFull } from '@/lib/cowatch/sync/schemas'
import {
  installTestExtension,
  sentOfType,
  setPingBehavior,
  setUserActivation,
  setUserAgentData,
  type ReplyBehavior,
} from '@/test/fake-extension'
import {
  chatSnapshot,
  connectChat,
  COUPANG_PLAY_URL,
  freezeClock,
  fullState,
  openChat,
  positionOf,
} from '@/test/cowatch/chat-screen'
import {
  addRoomC1,
  addRoomC2,
  C1_TITLE,
  C2_TITLE,
  coupangPlayUrlOf,
  titleJC,
  titleJC2,
} from '@/test/cowatch/coupang-play-fixtures'
import { addRoomT1, J_ID, T1_TITLE } from '@/test/cowatch/tving-fixtures'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 같이보기 쿠팡플레이 방(cowatch-extension#66) — 로비 OTT 표시, 확장 규약 4 판정, 이용권 줄, 방 만들기, 채팅 재생
 * 카드. TVING 방 시험(`cowatch-tving-join`·`cowatch-create-tving`·`cowatch-chat-tving`)을 본떴다.
 *
 * 쿠팡플레이 방은 고정 데이터 C1(공개)·C2(비번방)를 목에 더한다. 확장은 가짜로 흉내 낸다 — 규약 3은 TVING까지 알고
 * 쿠팡플레이를 모르며, 4부터 안다.
 */

interface Captured {
  method: string
  url: URL
  request: Request
}

const requests: Captured[] = []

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

type User = ReturnType<typeof userEvent.setup>

function joinRequests() {
  return requests.filter(
    ({ method, url }) => method === 'POST' && url.pathname.endsWith('/join'),
  )
}

function createRequests() {
  return requests.filter(
    ({ method, url }) => method === 'POST' && url.pathname === '/v1/rooms',
  )
}

async function lastCreateBody() {
  const last = createRequests().at(-1)
  return (await last?.request.json()) as Record<string, unknown>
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

async function openLobby() {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: '/cowatch' })
  await screen.findAllByRole('article')
  return { ...rendered, user: userEvent.setup() }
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

const passLine = () => screen.queryByText(ko['cowatch.room.coupangPlayPass'])

/** 고정 넷플릭스 방 R1의 제목. */
function r1Title(): string {
  const r1 = getMockCowatchRooms().find(
    (room) => room.roomId === MOCK_ROOM_R1_ID,
  )
  if (r1 === undefined) throw new Error('목에 R1이 없다')
  return r1.title
}

describe('로비 OTT 표시', () => {
  it('쿠팡플레이 방 카드 커버 위 배지 줄은 LIVE·쿠팡플레이, 비번방이면 LIVE·비번방·쿠팡플레이 차례다', async () => {
    addRoomC1()
    addRoomC2()

    await openLobby()

    expect(coverBadges(C1_TITLE)).toStrictEqual([
      ko['cowatch.room.live'],
      '쿠팡플레이',
    ])
    expect(coverBadges(C2_TITLE)).toStrictEqual([
      ko['cowatch.room.live'],
      ko['cowatch.room.private'],
      '쿠팡플레이',
    ])
  })
})

describe('확장 규약 — 쿠팡플레이 방', () => {
  it.each([2, 3])(
    '로비 쿠팡플레이 방 「참여하기」에 확장 규약 %i이면 입장 없이 설치 안내 「업데이트」(ott=coupang-play)로 보낸다',
    async (version) => {
      givenExtension(version)
      const c1 = addRoomC1()
      const { user, router } = await openLobby()

      await user.click(joinButtonOf(C1_TITLE))

      await waitFor(() =>
        expect(router.state.location.pathname).toBe('/cowatch/install'),
      )
      expect(router.state.location.searchStr).toBe(
        `?room=${c1.roomId}&reason=update&ott=coupang-play`,
      )
      expect(joinRequests()).toHaveLength(0)
    },
  )

  it('확장 규약 3은 TVING 방에는 그대로 입장 1회·open-room 1회다', async () => {
    givenExtension(3)
    addRoomT1()
    const { user } = await openLobby()

    await user.click(joinButtonOf(T1_TITLE))

    await waitFor(() => expect(sentOfType('open-room')).toHaveLength(1))
    expect(joinRequests()).toHaveLength(1)
  })

  it('확장 규약 4는 넷플릭스 방에도 그대로 입장 1회·open-room 1회다', async () => {
    givenExtension(4)
    const { user } = await openLobby()

    await user.click(joinButtonOf(r1Title()))

    await waitFor(() => expect(sentOfType('open-room')).toHaveLength(1))
    expect(joinRequests()).toHaveLength(1)
  })

  it('쿠팡플레이 방 설치 안내는 확장이 규약 3으로 계속 답하면 「업데이트」에 머물고, 4로 답하면 설치 확인으로 넘어가 쿠팡플레이 문장을 보인다', async () => {
    givenExtension(3)
    const c1 = addRoomC1()
    setMockSignedIn(true)
    await renderApp({
      initialPath: `/cowatch/install?room=${c1.roomId}&reason=update&ott=coupang-play`,
    })
    const update = await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.install.update.title'],
    })
    await waitFor(() => expect(sentOfType('ping').length).toBeGreaterThan(2), {
      timeout: 4000,
    })
    expect(update).toBeInTheDocument()

    setPingBehavior(protocol(4))

    expect(
      await screen.findByRole(
        'heading',
        { level: 1, name: ko['cowatch.install.confirmed.title'] },
        { timeout: 4000 },
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '이제 들어가려던 방으로 갈게요. 쿠팡플레이가 새 탭에서 열려요.',
      ),
    ).toBeInTheDocument()
  })
})

describe('이용권 줄', () => {
  it('쿠팡플레이 공개방 주소로 들어오면 4a 안내 「참여하기를 누르면 쿠팡플레이 탭과 사이드 패널이 열려요.」 아래에 쿠팡 계정·와우 안내 줄을 보인다', async () => {
    givenExtension(4)
    const c1 = addRoomC1()
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${c1.roomId}` })

    const dialog = await screen.findByRole('dialog')
    const hint = await within(dialog).findByText(
      '참여하기를 누르면 쿠팡플레이 탭과 사이드 패널이 열려요.',
    )
    expect(hint.nextElementSibling).toHaveTextContent(
      '이 방은 쿠팡 계정으로 로그인해야 볼 수 있어요. 작품에 따라 와우 멤버십이 필요할 수 있어요',
    )
  })

  it('쿠팡플레이 비번방 주소로 들어오면 3a 비밀번호 칸 위에 이용권 줄을 보이고, 비밀번호로 들어가면 3e 아래에도 보인다', async () => {
    givenExtension(4)
    const c2 = addRoomC2()
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${c2.roomId}` })
    const user = userEvent.setup()
    const dialog = await screen.findByRole('dialog')

    const line = await within(dialog).findByText(
      ko['cowatch.room.coupangPlayPass'],
    )
    const password = within(dialog).getByLabelText(ko['cowatch.join.password'])
    expect(
      line.compareDocumentPosition(password) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()

    await user.type(password, MOCK_JOIN_CODE)
    await user.click(
      within(dialog).getByRole('button', { name: ko['cowatch.room.join'] }),
    )

    const done = await screen.findByText(
      ko['cowatch.handoff.done_COUPANG_PLAY'],
    )
    expect(done.nextElementSibling).toHaveTextContent(
      ko['cowatch.room.coupangPlayPass'],
    )
  })

  it('C1 카드 참여(확장 규약 4, 활성화 있음)는 3e 「쿠팡플레이 탭과 같이보기 패널이 열려요…」 아래 이용권 줄을 보이고, 쿠팡플레이 주소를 넘기며 방문 분석에 coupang_play를 싣는다', async () => {
    givenExtension(4)
    addRoomC1()
    const { user } = await openLobby()

    await user.click(joinButtonOf(C1_TITLE))

    const done = await screen.findByText(
      ko['cowatch.handoff.done_COUPANG_PLAY'],
    )
    expect(done.nextElementSibling).toHaveTextContent(
      ko['cowatch.room.coupangPlayPass'],
    )
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toStrictEqual([
      expect.objectContaining({
        message: expect.objectContaining({
          ottUrl: coupangPlayUrlOf(5101),
        }),
      }),
    ])
    expect(eventsNamed('cowatch_room_join')).toStrictEqual([
      expect.objectContaining({ link_provider: 'coupang_play' }),
    ])
  })

  it('활성화가 식었으면 「쿠팡플레이에서 열기」와 이용권 줄을 보이고, 누르면 open-room을 한 번 보낸다', async () => {
    givenExtension(4)
    addRoomC1()
    const { user } = await openLobby()
    setUserActivation(false)

    await user.click(joinButtonOf(C1_TITLE))

    const open = await screen.findByRole('button', {
      name: '쿠팡플레이에서 열기',
    })
    expect(passLine()).toBeInTheDocument()
    expect(sentOfType('open-room')).toHaveLength(0)

    await user.click(open)

    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('TVING 방에는 쿠팡플레이 이용권 줄이 없다', async () => {
    givenExtension(4)
    const t1 = addRoomT1()
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${t1.roomId}` })

    const dialog = await screen.findByRole('dialog')
    await within(dialog).findByText(ko['cowatch.room.tvingPass'])
    expect(passLine()).not.toBeInTheDocument()
  })
})

describe('방 만들기', () => {
  async function openCreate() {
    setMockSignedIn(true)
    const rendered = await renderApp({ initialPath: '/cowatch?create=1' })
    await screen.findByRole('dialog')
    return { ...rendered, user: userEvent.setup() }
  }

  function inDialog() {
    return within(screen.getByRole('dialog'))
  }

  function ottCard(provider: 'NETFLIX' | 'TVING' | 'COUPANG_PLAY') {
    return inDialog().getByRole('radio', {
      name: ko[`cowatch.ott.${provider}`],
    })
  }

  function combobox(key: keyof typeof ko) {
    return inDialog().getByRole('combobox', { name: ko[key] })
  }

  function submitButton() {
    return inDialog().getByRole('button', { name: ko['cowatch.create.submit'] })
  }

  const ep = (episode: number) =>
    i18n.t('cowatch.create.range.episode', { episode })

  async function pickAnime(user: User, name: RegExp) {
    await user.click(combobox('cowatch.create.anime.label'))
    await user.click(await screen.findByRole('option', { name }))
  }

  async function pick(user: User, select: HTMLElement, name: string) {
    await user.click(select)
    const listbox = document.getElementById(
      select.getAttribute('aria-controls') ?? '',
    )
    if (listbox === null) throw new Error('목록이 열리지 않았다')
    await user.click(within(listbox).getByRole('option', { name }))
  }

  /** JC를 골라 쿠팡플레이 카드를 누르고 시즌 2 1~5화로 둔다. */
  async function fillCoupangPlay(user: User) {
    await pickAnime(user, /^주술회전/)
    await waitFor(() => expect(ottCard('COUPANG_PLAY')).toBeEnabled())
    await user.click(ottCard('COUPANG_PLAY'))
    await pick(user, combobox('cowatch.create.range.startEpisode'), ep(1))
    await pick(user, combobox('cowatch.create.range.endEpisode'), ep(5))
    const titleInput = inDialog().getByLabelText(
      ko['cowatch.create.roomTitle.label'],
    )
    await user.clear(titleInput)
    await user.click(titleInput)
    await user.paste('주술 2기 쿠팡')
  }

  it('쿠팡플레이 링크만 있는 작품이면 쿠팡플레이 카드가 골라지고 넷플릭스·TVING 카드는 꺼진 채 「이 작품은 … 링크가 없어요」를 단다', async () => {
    setMockCowatchTitle(titleJC2())
    const { user } = await openCreate()

    await pickAnime(user, /^주술회전/)

    await waitFor(() => expect(ottCard('COUPANG_PLAY')).toBeChecked())
    expect(ottCard('NETFLIX')).toBeDisabled()
    expect(ottCard('TVING')).toBeDisabled()
    expect(ottCard('TVING')).toHaveAccessibleDescription(
      '이 작품은 TVING 링크가 없어요',
    )
  })

  it('세 OTT 링크가 있는 작품이면 카드 세 장이 켜진 채 안 골라지고, 쿠팡플레이 카드를 고르면 안내가 쿠팡플레이 문장이다', async () => {
    setMockCowatchTitle(titleJC())
    const { user } = await openCreate()

    await pickAnime(user, /^주술회전/)

    await waitFor(() => expect(ottCard('COUPANG_PLAY')).toBeEnabled())
    expect(ottCard('NETFLIX')).toBeEnabled()
    expect(ottCard('TVING')).toBeEnabled()
    expect(ottCard('COUPANG_PLAY')).not.toBeChecked()

    await user.click(ottCard('COUPANG_PLAY'))

    expect(
      inDialog().getByText('쿠팡플레이 링크가 있는 회차만 고를 수 있어요.'),
    ).toBeInTheDocument()
  })

  it('쿠팡플레이 방을 만들면 본문에 provider COUPANG_PLAY와 5101~5105를 담고, 완료 화면은 쿠팡플레이 문장이며 방문 분석에 coupang_play를 싣는다', async () => {
    givenExtension(4)
    setMockCowatchTitle(titleJC())
    const { user } = await openCreate()
    await fillCoupangPlay(user)

    await waitFor(() => expect(submitButton()).toBeEnabled())
    await user.click(submitButton())

    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    expect(await lastCreateBody()).toMatchObject({
      provider: 'COUPANG_PLAY',
      title: '주술 2기 쿠팡',
      cowatchTitleId: J_ID,
      episodeRange: { startCowatchEpisodeId: 5101, endCowatchEpisodeId: 5105 },
    })
    const dialog = inDialog()
    expect(
      dialog.getByText('주술회전 · 시즌 2 · 1~5화 · 공개방 · 쿠팡플레이'),
    ).toBeInTheDocument()
    expect(
      dialog.getByText('이제 쿠팡플레이로 가서 같이 봐요'),
    ).toBeInTheDocument()
    expect(eventsNamed('cowatch_room_create')).toStrictEqual([
      expect.objectContaining({ link_provider: 'coupang_play' }),
    ])
  })

  it('쿠팡플레이 방을 만들려는데 확장 규약이 4보다 낮으면 요청 없이 설치 안내 「업데이트」(ott=coupang-play)로 보낸다', async () => {
    givenExtension(3)
    setMockCowatchTitle(titleJC())
    const { user, router } = await openCreate()
    await fillCoupangPlay(user)
    await waitFor(() => expect(submitButton()).toBeEnabled())

    await user.click(submitButton())

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.searchStr).toBe(
      '?create=1&reason=update&ott=coupang-play',
    )
    expect(createRequests()).toHaveLength(0)
  })
})

describe('채팅 화면 재생 카드', () => {
  const card = () =>
    screen.getByRole('region', { name: ko['cowatch.chat.card.label'] })

  async function openCoupangPlayChat(state: SyncStateFull) {
    await openChat({
      sync: state,
      snapshot: {
        ...chatSnapshot({ sync: positionOf(state) }),
        provider: 'COUPANG_PLAY',
      },
    })
    await connectChat()
    await within(card()).findByRole('timer')
  }

  it('재생 중 61초여도 시작 위치 없이 ott.url을 「쿠팡플레이에서 열기」로 열고, 누르면 cowatch_ott_open(coupang_play)을 보낸다', async () => {
    freezeClock()
    await openCoupangPlayChat(fullState({ positionMs: 61_000 }, 'COUPANG_PLAY'))

    const link = within(card()).getByRole('link', {
      name: '쿠팡플레이에서 열기',
    })
    expect(link).toHaveAttribute('href', COUPANG_PLAY_URL)

    const handle = (event: Event) => event.preventDefault()
    document.addEventListener('click', handle)
    await userEvent.click(link)
    document.removeEventListener('click', handle)

    expect(eventsNamed('cowatch_ott_open')).toStrictEqual([
      { link_provider: 'coupang_play' },
    ])
    expect(
      screen.getByText('쿠팡플레이를 보면서 채팅을 따로 띄워 둘 수 있어요.'),
    ).toBeInTheDocument()
  })
})
