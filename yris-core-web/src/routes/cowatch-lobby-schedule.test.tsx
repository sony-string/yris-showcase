import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import type { QueryClient } from '@tanstack/react-query'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_SCHEDULED_ROOMS } from '@/mocks/cowatch-rooms'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import { weekScheduleQueryOptions } from '@/api/cowatch-schedule'
import { DISCORD_GUILD_ID } from '@/hooks/use-discord-alarm-url'
import { lobbyPage, roomSummary } from '@/test/cowatch-fixtures'
import { givenReadyExtension } from '@/test/fake-extension'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { i18n } from '@/lib/i18n'
import type { WeekSchedule } from '@/schemas/cowatch-schedule'
import ko from '@/locales/ko.json'

/**
 * 로비의 편성표 표시 — 제목 줄 아래 「지금 실시간 방송중!」 띠와 시작 전인 편성 방 카드의 「21:00 시작」.
 *
 * 편성표는 고정 시각(KST 수 21:11)의 목 편성표(`buildMockWeekSchedule`)로 덮는다 — 방송 중인 편성은 R1에
 * 이어진 21:00~21:26 편성 하나다. 카드 배지는 시계(`Date`·`setInterval`)만 가짜로 두고 흐르게 한다.
 */

const FIXED_NOW = new Date('2026-10-28T12:11:30Z')

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.useRealTimers()
})

/** setTimeout만 가짜로 두고 시계는 진짜 시간과 함께 흐르게 한다 — 재시도 간격만 당긴다. */
function useFlowingFakeTimers() {
  vi.useFakeTimers({
    toFake: ['setTimeout', 'clearTimeout'],
    shouldAdvanceTime: true,
  })
}

/** 가짜 시계를 조금씩 당기며 조건이 설 때까지 본다. */
async function advanceUntil(assertion: () => void) {
  await vi.waitFor(async () => {
    await act(() => vi.advanceTimersByTimeAsync(250))
    assertion()
  })
}

function useSchedule(schedule: WeekSchedule) {
  server.use(http.get('*/v1/schedule', () => HttpResponse.json(schedule)))
}

/** 상태·이어진 방을 바꾼 편성표 — 나머지 칸은 고정 목 그대로다. */
function scheduleWith(
  edit: (slot: WeekSchedule['slots'][number]) => WeekSchedule['slots'][number],
): WeekSchedule {
  const schedule = buildMockWeekSchedule(FIXED_NOW)
  return { ...schedule, slots: schedule.slots.map(edit) }
}

async function openLobby(path = '/cowatch') {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: path })
  await screen.findAllByRole('article')
  return { ...rendered, user: userEvent.setup() }
}

function lobbyRegion(): HTMLElement {
  return screen.getByRole('region', { name: ko['cowatch.lobby.title'] })
}

function weekStrip(): HTMLElement | null {
  return screen.queryByRole('region', {
    name: ko['cowatch.lobby.weekStrip.title'],
  })
}

async function findWeekStrip(): Promise<HTMLElement> {
  return screen.findByRole('region', {
    name: ko['cowatch.lobby.weekStrip.title'],
  })
}

/** 띠의 편성 카드 — 작품명이 모두 같아서(목 편성) 시각 글자로 찾는다. 끝 「편성하기」 카드는 빼고 센다. */
function stripCards(strip: HTMLElement): HTMLElement[] {
  return within(strip)
    .getAllByRole('listitem')
    .filter(
      (item) =>
        within(item).queryByRole('button', {
          name: ko['cowatch.lobby.weekStrip.schedule'],
        }) === null,
    )
}

function cardAt(strip: HTMLElement, when: string): HTMLElement {
  const card = stripCards(strip).find(
    (item) => within(item).queryByText(when) !== null,
  )
  if (card === undefined) throw new Error(`「${when}」 카드가 없다`)
  return card
}

/** 방이 이어진 편성(방송 중·입장 가능)을 끝난 편성으로 돌린 편성표 — 남은 다음 방송은 목 21:00 예정 편성이다. */
function scheduleWithoutRooms(
  edit: (
    slot: WeekSchedule['slots'][number],
  ) => WeekSchedule['slots'][number] = (slot) => slot,
): WeekSchedule {
  return scheduleWith((slot) =>
    edit(
      slot.roomId === null ? slot : { ...slot, status: 'ENDED', roomId: null },
    ),
  )
}

function scheduleState(queryClient: QueryClient) {
  return queryClient.getQueryState(weekScheduleQueryOptions().queryKey)?.status
}

/** 앞 요소가 문서 순서에서 뒤 요소보다 먼저 오는가. */
function isBefore(first: Element, second: Element): boolean {
  return Boolean(
    first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING,
  )
}

/** 방제로 카드를 찾는다. */
function cardOf(title: string): HTMLElement {
  const card = screen
    .getByRole('heading', { level: 3, name: title })
    .closest('article')
  if (card === null) throw new Error(`「${title}」 카드가 없다`)
  return card
}

describe('로비 이번 주 편성 띠', () => {
  // 고정 시각(KST 수 21:11)의 목 편성표 — 방송 중 R1(21:00~21:26), 입장 가능(오늘 21:51), 예정 목 21:00·
  // 금 21:00(내 편성)·토 19:30·일 23:30. 지난 칸과 끝난 편성은 띠에 오르지 않는다.
  it('이번 주 남은 편성이 카드로 늘어서고, 방송 중 편성이 띠 바탕·소개 줄에 먼저 오른다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    useSchedule(buildMockWeekSchedule(FIXED_NOW))
    await openLobby()

    const strip = await findWeekStrip()
    expect(stripCards(strip)).toHaveLength(6)
    expect(
      within(strip).getByText(ko['cowatch.lobby.weekStrip.onAir']),
    ).toBeVisible()
    expect(within(strip).getByText(ko['cowatch.room.live'])).toBeVisible()
    expect(
      within(strip).getByText(/^시즌 2 · 1화 · 수 10\/28 21:00~21:26$/),
    ).toBeInTheDocument()
  })

  // SPEC-FDH-409-web §4 케이스 64 (SD-26)
  it.each([
    { label: '"TVING"', provider: 'TVING', chip: 'TVING', shown: '「TVING」' },
    {
      label: '키 없음',
      provider: undefined,
      chip: '넷플릭스',
      shown: '「넷플릭스」',
    },
    { label: '"WAVVE"', provider: 'WAVVE', chip: null, shown: '없음' },
  ] as const)(
    '편성 줄 첫 편성의 provider가 $label이면 편성 카드·소개 줄 작품명 바로 오른쪽 칩은 $shown이다',
    async ({ provider, chip }) => {
      vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
      useSchedule(
        scheduleWith((slot) => {
          if (slot.status !== 'LIVE') return slot
          const { provider: _provider, ...rest } = slot
          void _provider
          return provider === undefined ? rest : { ...rest, provider }
        }),
      )
      await openLobby()

      const strip = await findWeekStrip()
      const card = cardAt(strip, ko['cowatch.lobby.weekStrip.now'])
      const cardTitle = within(card).getByText('진격의 거인')
      // 소개 줄은 띠 바탕이 된 첫 편성(방송 중)이다 — 카드 목록 밖의 작품명.
      const featureTitle = within(strip)
        .getAllByText('진격의 거인')
        .find((title) => title.closest('li') === null)
      if (featureTitle === undefined) throw new Error('소개 줄 작품명이 없다')
      for (const title of [cardTitle, featureTitle]) {
        // 작품명과 칩은 줄바꿈 있는 한 묶음이다.
        expect(title.parentElement).toHaveClass('flex-wrap')
        if (chip === null) {
          expect(title.nextElementSibling).toBeNull()
        } else {
          expect(title.nextElementSibling).toHaveTextContent(chip)
        }
      }
    },
  )

  it('띠는 「같이보기」 제목·설명 줄 아래, 탭 줄 위에 놓인다', async () => {
    // 설명 줄은 확장을 쓸 수 있는 PC 크롬에서만 그린다.
    givenReadyExtension()
    useSchedule(buildMockWeekSchedule(FIXED_NOW))
    await openLobby()

    const strip = await findWeekStrip()
    const heading = within(lobbyRegion()).getByRole('heading', {
      level: 1,
      name: ko['cowatch.lobby.title'],
    })
    const description = screen.getByText(ko['cowatch.lobby.description'])
    expect(isBefore(heading, strip)).toBe(true)
    expect(isBefore(description, strip)).toBe(true)
    const allTab = within(lobbyRegion()).getByRole('button', {
      name: ko['cowatch.lobby.tab.all'],
    })
    expect(isBefore(strip, allTab)).toBe(true)
  })

  it('카드 시각은 방송 중이면 「지금」, 오늘·내일은 「오늘 21:51」·「내일 21:00」, 그 뒤는 요일이다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    useSchedule(buildMockWeekSchedule(FIXED_NOW))
    await openLobby()

    const strip = await findWeekStrip()
    const whens = stripCards(strip).map(
      (card) =>
        within(card).getByText(/^(지금|오늘|내일|[월화수목금토일]) ?/)
          .textContent,
    )
    expect(whens).toEqual([
      '지금',
      '오늘 21:51',
      '내일 21:00',
      '금 21:00',
      '토 19:30',
      '일 23:30',
    ])
  })

  it('예정 편성 카드는 「알림 받기」 디스코드 링크, 방송 중·입장 가능 카드는 「바로 입장」이다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    const schedule = buildMockWeekSchedule(FIXED_NOW)
    useSchedule(schedule)
    await openLobby()

    const strip = await findWeekStrip()
    for (const when of ['지금', '오늘 21:51']) {
      expect(
        within(cardAt(strip, when)).getByRole('button', {
          name: ko['cowatch.lobby.weekStrip.join'],
        }),
      ).toBeEnabled()
    }
    const thursday = schedule.slots.find(
      (slot) => slot.startsAt === '2026-10-29T12:00:00Z',
    )
    const alarm = await within(cardAt(strip, '내일 21:00')).findByRole('link', {
      name: /내일 21:00 디스코드로 알림 받기$/,
    })
    expect(alarm).toHaveTextContent(ko['cowatch.lobby.weekStrip.alarm'])
    expect(alarm).toHaveAttribute(
      'href',
      `discord://-/events/${DISCORD_GUILD_ID}/${thursday?.discordEventId}`,
    )
  })

  it('「바로 입장」을 누르면 그 방 주소로 간다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    givenReadyExtension()
    useSchedule(buildMockWeekSchedule(FIXED_NOW))
    const joins: string[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'POST' && request.url.endsWith('/join')) {
        joins.push(request.url)
      }
    })
    const { user, router } = await openLobby('/cowatch?sort=created_at_desc')

    const strip = await findWeekStrip()
    await user.click(
      within(cardAt(strip, '오늘 21:51')).getByRole('button', {
        name: ko['cowatch.lobby.weekStrip.join'],
      }),
    )

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${MOCK_SCHEDULED_ROOMS.open.roomId}`,
      ),
    )
    // 로비 카드의 비번방처럼 로비 조건과 로비에서 열었다는 표시를 싣는다 — 입장은 방 모달이 맡는다.
    expect(router.state.location.searchStr).toBe('?sort=created_at_desc')
    expect(router.state.location.state.cowatchFromLobby).toBe(true)
    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    expect(joins).toHaveLength(0)
  })

  it('카드에 마우스를 올리면 그 편성이 띠 바탕과 소개 줄로 오른다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    useSchedule(
      scheduleWith((slot) =>
        slot.startsAt === '2026-10-29T12:00:00Z'
          ? {
              ...slot,
              anime: { ...slot.anime, bannerAssetUrl: '/covers/thu.svg' },
            }
          : slot,
      ),
    )
    const { user } = await openLobby()

    const strip = await findWeekStrip()
    expect(strip.querySelector('img[src="/covers/thu.svg"]')).toBeNull()

    await user.hover(cardAt(strip, '내일 21:00'))

    expect(
      within(strip).getByText(
        i18n.t('cowatch.lobby.weekStrip.startsAt', { when: '내일 21:00' }),
      ),
    ).toBeVisible()
    expect(
      within(strip).queryByText(ko['cowatch.lobby.weekStrip.onAir']),
    ).not.toBeInTheDocument()
    expect(strip.querySelector('img[src="/covers/thu.svg"]')).toHaveAttribute(
      'alt',
      '',
    )
  })

  /** 띠의 카드 줄 — jsdom은 배치를 재지 않으므로 넘길 폭(2000 중 1000이 보임)과 `scrollBy`를 달아 준다. */
  function stripRail(strip: HTMLElement) {
    const rail = stripCards(strip)[0]?.parentElement
    if (!rail) throw new Error('카드 줄이 없다')
    Object.defineProperty(rail, 'scrollWidth', {
      configurable: true,
      value: 2000,
    })
    Object.defineProperty(rail, 'clientWidth', {
      configurable: true,
      value: 1000,
    })
    const scrollBy = vi.fn()
    rail.scrollBy = scrollBy
    return { rail, scrollBy }
  }

  it('넓은 폭에서 오른쪽으로 넘긴 뒤에는 왼쪽 「이전 편성 보기」가 뜨고, 누르면 왼쪽으로 넘긴다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    useSchedule(buildMockWeekSchedule(FIXED_NOW))
    const { user } = await openLobby()
    const strip = await findWeekStrip()
    const { rail, scrollBy } = stripRail(strip)
    const prev = () =>
      within(strip).queryByRole('button', {
        name: ko['cowatch.lobby.weekStrip.prev'],
      })

    act(() => rail.dispatchEvent(new Event('scroll')))
    expect(prev()).not.toBeInTheDocument()

    rail.scrollLeft = 400
    act(() => rail.dispatchEvent(new Event('scroll')))
    expect(
      within(strip).getByRole('button', {
        name: ko['cowatch.lobby.weekStrip.next'],
      }),
    ).toBeInTheDocument()
    const prevButton = prev()
    if (prevButton === null) throw new Error('「이전 편성 보기」가 없다')
    await user.click(prevButton)

    expect(scrollBy).toHaveBeenCalledWith({ left: -800, behavior: 'smooth' })
  })

  it('마우스를 누른 채 좌우로 끌면 카드 줄이 넘어가고, 끌고 놓은 자리의 「바로 입장」은 눌리지 않는다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    useSchedule(buildMockWeekSchedule(FIXED_NOW))
    const { user, router } = await openLobby()
    const strip = await findWeekStrip()
    const { rail } = stripRail(strip)
    const [firstCard] = stripCards(strip)
    if (firstCard === undefined) throw new Error('편성 카드가 없다')
    const join = within(firstCard).getByRole('button', {
      name: ko['cowatch.lobby.weekStrip.join'],
    })
    const path = router.state.location.pathname

    await user.pointer([
      { keys: '[MouseLeft>]', target: join, coords: { clientX: 600 } },
      { target: join, coords: { clientX: 500 } },
      { target: join, coords: { clientX: 350 } },
      { keys: '[/MouseLeft]', target: join, coords: { clientX: 350 } },
    ])

    expect(rail.scrollLeft).toBe(250)
    expect(router.state.location.pathname).toBe(path)
  })

  it('목록 끝 「편성하기」를 누르면 편성표 모달이 열린다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    useSchedule(buildMockWeekSchedule(FIXED_NOW))
    const { user, router } = await openLobby()

    const strip = await findWeekStrip()
    const items = within(strip).getAllByRole('listitem')
    const last = items[items.length - 1]
    expect(
      within(last).getByText(ko['cowatch.lobby.weekStrip.moreTitle']),
    ).toBeInTheDocument()

    await user.click(
      within(last).getByRole('button', {
        name: ko['cowatch.lobby.weekStrip.schedule'],
      }),
    )

    await waitFor(() =>
      expect(router.state.location.searchStr).toContain('schedule=1'),
    )
    expect(await screen.findByRole('dialog')).toBeInTheDocument()
  })

  it('남은 편성이 없으면 빈 띠에 「편성하기」와 「디스코드에서 새 편성 소식 받기」가 보인다', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: FIXED_NOW })
    useSchedule(
      scheduleWithoutRooms((slot) =>
        slot.status === 'SCHEDULED' ? { ...slot, status: 'ENDED' } : slot,
      ),
    )
    const { queryClient } = await openLobby()

    await waitFor(() => expect(scheduleState(queryClient)).toBe('success'))
    expect(weekStrip()).not.toBeInTheDocument()
    const empty = await screen.findByRole('region', {
      name: ko['cowatch.lobby.weekStrip.emptyTitle'],
    })
    expect(
      within(empty).getByRole('button', {
        name: ko['cowatch.lobby.weekStrip.schedule'],
      }),
    ).toBeEnabled()
    expect(
      await within(empty).findByRole('link', {
        name: ko['cowatch.lobby.weekStrip.emptyDiscord'],
      }),
    ).toHaveAttribute('href', 'https://discord.gg/yris-mock')
  })

  it('편성표 조회가 실패해도 로비는 그대로 보인다', async () => {
    useFlowingFakeTimers()
    server.use(
      http.get('*/v1/schedule', () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'error', status: 500, detail: 'x' },
          { status: 500 },
        ),
      ),
    )
    const { queryClient } = await openLobby()

    // 5xx는 한 번 더 묻는다 — 그 간격을 당겨 실패가 확정될 때까지 본다.
    await advanceUntil(() => expect(scheduleState(queryClient)).toBe('error'))
    expect(weekStrip()).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(
      within(lobbyRegion()).getByRole('heading', {
        level: 1,
        name: ko['cowatch.lobby.title'],
      }),
    ).toBeInTheDocument()
  })
})

describe('로비 카드 편성 시작 시각', () => {
  /** 시작 전 편성 방(21:00 KST 시작)과 편성 방이 아닌 방 — 지금은 20:59:30 KST다. */
  async function openWithScheduledRoom() {
    vi.useFakeTimers({
      toFake: ['Date', 'setInterval', 'clearInterval'],
      now: new Date('2026-10-28T11:59:30Z'),
      shouldAdvanceTime: true,
    })
    server.use(
      http.get('*/v1/visitors/rooms', () =>
        HttpResponse.json(
          lobbyPage([
            roomSummary({
              roomId: 'r_scheduled',
              title: '편성 방',
              scheduledStartsAt: '2026-10-28T12:00:00Z',
            }),
            roomSummary({ roomId: 'r_plain', title: '그냥 방' }),
          ]),
        ),
      ),
    )
    await openLobby()
  }

  it('시작 전인 편성 방 카드에는 「21:00 시작」이 보인다', async () => {
    await openWithScheduledRoom()

    const scheduled = cardOf('편성 방')
    expect(
      within(scheduled).getByText(
        i18n.t('cowatch.lobby.startsAt', { time: '21:00' }),
      ),
    ).toBeVisible()
    expect(
      within(scheduled).queryByText(ko['cowatch.room.live']),
    ).not.toBeInTheDocument()
    // 편성 방이 아닌 카드는 그대로 「LIVE」다.
    expect(
      within(cardOf('그냥 방')).getByText(ko['cowatch.room.live']),
    ).toBeVisible()
  })

  it('시작 전인 편성 방 카드의 방장 줄은 방장만 보이고 「· N분 전 시작」은 숨긴다', async () => {
    await openWithScheduledRoom()

    const scheduled = cardOf('편성 방')
    expect(
      within(scheduled).getByText(
        i18n.t('cowatch.room.hostOnly', { nickname: '민우' }),
      ),
    ).toBeVisible()
    expect(within(scheduled).queryByText(/분 전 시작/)).not.toBeInTheDocument()
    // 편성 방이 아닌 카드의 방장 줄은 그대로다.
    expect(
      within(cardOf('그냥 방')).getByText('방장 민우 · 5분 전 시작'),
    ).toBeVisible()
  })

  it('시작 시각이 지나면 다시 LIVE가 보인다', async () => {
    await openWithScheduledRoom()
    expect(
      within(cardOf('편성 방')).getByText(
        i18n.t('cowatch.lobby.startsAt', { time: '21:00' }),
      ),
    ).toBeVisible()

    await act(() => vi.advanceTimersByTimeAsync(60_000))

    const scheduled = cardOf('편성 방')
    expect(within(scheduled).getByText(ko['cowatch.room.live'])).toBeVisible()
    expect(
      within(scheduled).queryByText(
        i18n.t('cowatch.lobby.startsAt', { time: '21:00' }),
      ),
    ).not.toBeInTheDocument()
    // 방송 중인 편성 방의 방장 줄은 보통 방과 같다.
    expect(
      within(scheduled).getByText(/^방장 민우 · \d+분 전 시작$/),
    ).toBeVisible()
  })
})
