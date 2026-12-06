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
import type { QueryClient } from '@tanstack/react-query'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import { weekScheduleQueryOptions } from '@/api/cowatch-schedule'
import { SCHEDULE_WIDE_QUERY } from '@/components/cowatch/schedule/ScheduleBoard'
import { SCHEDULE_WATCH_FAST_TICK_MS } from '@/lib/schedule-room-watch'
import type { RoomSummary } from '@/schemas/cowatch'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import { lobbyPage, roomSummary } from '@/test/cowatch-fixtures'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { i18n } from '@/lib/i18n'
import ko from '@/locales/ko.json'

/**
 * 편성 방 지켜보기 — 봇이 편성 방을 열거나 방송이 시작되면 새로고침 없이 로비에 나타난다.
 *
 * 로비 조회는 스스로 다시 부르지 않아서, 편성 직후·방 열림 시각·시작 시각에만 편성표를 짧게(첫 30초는 2초,
 * 그 뒤 5초마다) 다시 부르고, 받은 편성표에 방이 이어지면 바로 로비를 다시 부른다. 90초 뒤 멈춘다. 시계
 * (`Date`)와 타이머를 가짜로 두고 진짜 시간과 함께 흐르게 한 뒤, 필요한 만큼 테스트가 당긴다. 지금은 수 14:40(KST)이다 — 15:00 칸은 방 열림 창(시작 1시간 전부터) 안이고
 * 16:00 칸은 밖이다.
 */

type User = ReturnType<typeof userEvent.setup>

/** 수 14:40 KST. */
const NOW = new Date('2026-10-28T05:40:00Z')
const MINUTE_MS = 60_000
const BOT_ROOM_ID = 'r_bot'
const BOT_ROOM_TITLE = '봇 편성 방'

let visibility: DocumentVisibilityState = 'visible'

beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  visibility = 'visible'
  Object.defineProperty(document, 'visibilityState', {
    configurable: true,
    get: () => visibility,
  })
  vi.useFakeTimers({
    toFake: [
      'Date',
      'setTimeout',
      'clearTimeout',
      'setInterval',
      'clearInterval',
    ],
    now: NOW,
    shouldAdvanceTime: true,
  })
  setMatchingMediaQueries([SCHEDULE_WIDE_QUERY])
})

afterEach(() => {
  vi.useRealTimers()
  delete (document as unknown as { visibilityState?: unknown }).visibilityState
})

/** 가짜 시계를 1초씩 당긴다 — 사이사이 응답이 돌아올 틈을 준다. */
async function advance(ms: number) {
  for (let left = ms; left > 0; left -= 1_000) {
    await act(() => vi.advanceTimersByTimeAsync(Math.min(1_000, left)))
  }
}

/** 가짜 시계를 그 시각(ms)까지 당긴다. */
async function advanceTo(at: number) {
  await advance(at - Date.now())
}

/** 가짜 시계를 조금씩 당기며 조건이 설 때까지 본다. */
async function advanceUntil(assertion: () => void) {
  await vi.waitFor(
    async () => {
      await act(() => vi.advanceTimersByTimeAsync(500))
      assertion()
    },
    { timeout: 10_000 },
  )
}

/** 편성 하나 — 고정 목 편성의 작품·회차·편성자를 빌려 시작 시각·상태·이어진 방만 바꾼다. */
function slotAt(
  startsAt: number,
  status: string,
  roomId: string | null,
): ScheduleSlot {
  const template = buildMockWeekSchedule(NOW).slots[0]
  if (template === undefined) throw new Error('편성표 목이 비었다')
  return {
    ...template,
    slotId: 'watched',
    startsAt: new Date(startsAt).toISOString(),
    endsAt: new Date(startsAt + 26 * MINUTE_MS).toISOString(),
    status,
    roomId,
  }
}

function botRoom(startsAt: string): RoomSummary {
  return roomSummary({
    roomId: BOT_ROOM_ID,
    title: BOT_ROOM_TITLE,
    scheduledStartsAt: startsAt,
  })
}

interface ServerState {
  slots: ScheduleSlot[]
  rooms: RoomSummary[]
  scheduleReads: number
  lobbyReads: number
  /** 편성표 조회를 받은 가짜 시각(ms) — 받은 순서대로. */
  scheduleReadAt: number[]
  /** 로비 조회를 받은 가짜 시각(ms) — 받은 순서대로. */
  lobbyReadAt: number[]
  /** 편성하기를 받은 가짜 시각(ms). */
  createdAt: number | null
}

/**
 * 편성표·로비·편성하기 서버 — 편성표·로비 조회 횟수와 받은 시각을 센다. 편성하기는 고른 칸에 예정 편성(방
 * 없음)을 더한다. 테스트가 `slots`·`rooms`를 바꾸면 다음 조회부터 그 값이 나간다.
 */
function givenServer(slots: ScheduleSlot[] = []): ServerState {
  const week = buildMockWeekSchedule(NOW)
  const state: ServerState = {
    slots,
    rooms: [roomSummary({ roomId: 'r_plain', title: '그냥 방' })],
    scheduleReads: 0,
    lobbyReads: 0,
    scheduleReadAt: [],
    lobbyReadAt: [],
    createdAt: null,
  }
  server.use(
    http.get('*/v1/schedule', () => {
      state.scheduleReads += 1
      state.scheduleReadAt.push(Date.now())
      return HttpResponse.json({ ...week, slots: state.slots })
    }),
    http.get('*/v1/visitors/rooms', () => {
      state.lobbyReads += 1
      state.lobbyReadAt.push(Date.now())
      return HttpResponse.json(lobbyPage(state.rooms))
    }),
    http.post('*/v1/schedule/slots', async ({ request }) => {
      const body = (await request.json()) as { startsAt: string }
      const created = {
        ...slotAt(Date.parse(body.startsAt), 'SCHEDULED', null),
        slotId: 'created',
      }
      state.slots = [...state.slots, created]
      state.createdAt = Date.now()
      return HttpResponse.json(created)
    }),
  )
  return state
}

function createdAtOf(state: ServerState): number {
  if (state.createdAt === null) throw new Error('편성하기를 받지 않았다')
  return state.createdAt
}

/** 그 사이(`from` 초과 `to` 이하) 받은 조회 수. */
function readsBetween(readAt: readonly number[], from: number, to: number) {
  return readAt.filter((at) => at > from && at <= to).length
}

/** 봇이 그 편성의 방을 열었다 — 편성은 입장 가능(방 이어짐), 로비에는 그 방이 있다. */
function openBotRoom(state: ServerState, slotId: string) {
  const slot = state.slots.find((candidate) => candidate.slotId === slotId)
  if (slot === undefined) throw new Error(`편성 ${slotId}가 없다`)
  state.slots = state.slots.map((candidate) =>
    candidate === slot
      ? { ...candidate, status: 'OPEN', roomId: BOT_ROOM_ID }
      : candidate,
  )
  state.rooms = [...state.rooms, botRoom(slot.startsAt)]
}

async function openLobby(path = '/cowatch') {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: path })
  await screen.findByRole('heading', { level: 3, name: '그냥 방' })
  return {
    ...rendered,
    user: userEvent.setup({
      advanceTimers: (ms) => vi.advanceTimersByTime(ms),
    }),
  }
}

function inDialog() {
  return within(screen.getByRole('dialog'))
}

function botCard(): HTMLElement | null {
  return screen.queryByRole('heading', { level: 3, name: BOT_ROOM_TITLE })
}

/** 로비 편성 띠의 「지금 방송중」 소개 줄 — 방송 중인 편성이 띠 맨 앞에 오를 때만 있다. */
function liveStrip(): HTMLElement | null {
  return screen.queryByText(ko['cowatch.lobby.weekStrip.onAir'])
}

function scheduleState(queryClient: QueryClient) {
  return queryClient.getQueryState(weekScheduleQueryOptions().queryKey)?.status
}

/** 편성표 모달에서 그 칸에 진격의 거인 1화를 편성하고 모달을 닫는다. */
async function scheduleAndClose(user: User, cell: string) {
  await screen.findByRole('dialog', { name: ko['cowatch.schedule.title'] })
  await user.click(await inDialog().findByRole('button', { name: cell }))
  await user.click(
    await inDialog().findByRole('combobox', {
      name: ko['cowatch.create.anime.label'],
    }),
  )
  await user.click(await screen.findByRole('option', { name: /^진격의 거인/ }))
  // A1에 TVING 링크도 붙어 작품만 고르면 OTT가 안 골라진다 — 「넷플릭스」 카드를 누른다(SPEC-FDH-409-web §4, SC-1 예외).
  const netflix = inDialog().getByRole('radio', {
    name: ko['cowatch.ott.NETFLIX'],
  })
  await waitFor(() => expect(netflix).toBeEnabled())
  await user.click(netflix)
  await waitFor(() =>
    expect(
      inDialog().getByRole('button', {
        name: ko['cowatch.schedule.form.submit'],
      }),
    ).toBeEnabled(),
  )
  await user.click(
    inDialog().getByRole('button', {
      name: ko['cowatch.schedule.form.submit'],
    }),
  )
  await inDialog().findByText(ko['cowatch.schedule.created'])
  await user.keyboard('{Escape}')
  await waitFor(() =>
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
  )
}

describe('편성 직후 봇 방', () => {
  it('편성 직후 방 열림 창 안이면, 봇이 방을 연 뒤 새로고침 없이 로비에 그 방이 나타난다', async () => {
    const state = givenServer()
    const { user } = await openLobby('/cowatch?schedule=1')
    await scheduleAndClose(user, '수 10/28 15:00 편성하기')
    const afterCreate = state.scheduleReads

    // 봇이 방을 늦게 열면 그동안 편성표를 짧게 다시 부른다.
    await advance(30_000)
    expect(state.scheduleReads).toBeGreaterThan(afterCreate)
    expect(botCard()).not.toBeInTheDocument()

    openBotRoom(state, 'created')
    await advanceUntil(() => expect(botCard()).toBeInTheDocument())
    const card = botCard()?.closest('article')
    if (card == null) throw new Error('봇 방 카드가 없다')
    // 시작 전 편성 방이라 카드에는 「15:00 시작」이 보인다.
    expect(
      within(card).getByText(
        i18n.t('cowatch.lobby.startsAt', { time: '15:00' }),
      ),
    ).toBeVisible()

    // 로비에 방이 보이면 다시 부르지 않는다.
    const found = {
      schedule: state.scheduleReads,
      lobby: state.lobbyReads,
    }
    await advance(30_000)
    expect(state.scheduleReads).toBe(found.schedule)
    expect(state.lobbyReads).toBe(found.lobby)
  })

  it('편성 직후 첫 30초는 2초마다 편성표를 확인한다', async () => {
    const state = givenServer()
    const { user } = await openLobby('/cowatch?schedule=1')
    await scheduleAndClose(user, '수 10/28 15:00 편성하기')
    const createdAt = createdAtOf(state)

    await advanceTo(createdAt + 61_000)

    // 편성하기 직후 한 번 다시 받는 것은 빼고 센다 — 첫 30초는 2초마다(15번), 다음 30초는 5초마다(6번).
    const firstHalf = readsBetween(
      state.scheduleReadAt,
      createdAt + 1_000,
      createdAt + 31_000,
    )
    const secondHalf = readsBetween(
      state.scheduleReadAt,
      createdAt + 31_000,
      createdAt + 61_000,
    )
    expect(firstHalf).toBeGreaterThanOrEqual(14)
    expect(firstHalf).toBeLessThanOrEqual(16)
    expect(secondHalf).toBeGreaterThanOrEqual(5)
    expect(secondHalf).toBeLessThanOrEqual(7)
  })

  it('봇이 5초 안에 방을 열면 그 방이 늦어도 몇 초 안에 로비에 나타난다', async () => {
    const state = givenServer()
    const { user } = await openLobby('/cowatch?schedule=1')
    await scheduleAndClose(user, '수 10/28 15:00 편성하기')
    const createdAt = createdAtOf(state)

    // 봇은 편성을 저장하고 5초 안에 방을 연다.
    await advanceTo(createdAt + 5_000)
    expect(botCard()).not.toBeInTheDocument()
    openBotRoom(state, 'created')
    const openedAt = Date.now()

    await advanceUntil(() => expect(botCard()).toBeInTheDocument())
    expect(Date.now() - createdAt).toBeLessThanOrEqual(8_000)

    // 방이 이어진 편성표를 받자마자 로비를 다시 받는다 — 다음 바퀴를 기다리지 않는다.
    const roomScheduleAt = state.scheduleReadAt.find((at) => at >= openedAt)
    if (roomScheduleAt === undefined)
      throw new Error('편성표를 다시 받지 않았다')
    const lobbyAt = state.lobbyReadAt.find((at) => at >= roomScheduleAt)
    if (lobbyAt === undefined) throw new Error('로비를 다시 받지 않았다')
    expect(lobbyAt - roomScheduleAt).toBeLessThan(SCHEDULE_WATCH_FAST_TICK_MS)
    expect(readsBetween(state.scheduleReadAt, roomScheduleAt, lobbyAt)).toBe(0)
  })

  it('끝까지 방이 안 열리면 90초 뒤 조용히 멈춘다', async () => {
    const state = givenServer()
    const { user } = await openLobby('/cowatch?schedule=1')
    await scheduleAndClose(user, '수 10/28 15:00 편성하기')
    const afterCreate = state.scheduleReads

    await advance(95_000)
    const settled = state.scheduleReads
    expect(settled).toBeGreaterThan(afterCreate)

    await advance(30_000)
    expect(state.scheduleReads).toBe(settled)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(botCard()).not.toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 3, name: '그냥 방' }),
    ).toBeVisible()
  })

  it('방 열림 창 밖(시작이 1시간보다 더 남음)의 편성은 짧게 다시 부르지 않는다', async () => {
    const state = givenServer()
    const { user } = await openLobby('/cowatch?schedule=1')
    await scheduleAndClose(user, '수 10/28 16:00 편성하기')
    const afterCreate = {
      schedule: state.scheduleReads,
      lobby: state.lobbyReads,
    }

    await advance(30_000)

    expect(state.scheduleReads).toBe(afterCreate.schedule)
    expect(state.lobbyReads).toBe(afterCreate.lobby)
  })
})

describe('화면을 켜 둔 채 맞는 편성 시각', () => {
  it('화면을 켜 둔 채 방 열림 시각이 지나면 다시 불러와 방이 나타난다', async () => {
    // 1분 뒤가 방 열림 시각(시작 1시간 전)이다.
    const state = givenServer([
      slotAt(NOW.getTime() + 61 * MINUTE_MS, 'SCHEDULED', null),
    ])
    await openLobby()
    const opened = state.scheduleReads

    // 방 열림 시각 전에는 다시 부르지 않는다.
    await advance(30_000)
    expect(state.scheduleReads).toBe(opened)

    await advance(40_000)
    openBotRoom(state, 'watched')
    await advanceUntil(() => expect(botCard()).toBeInTheDocument())
    expect(state.scheduleReads).toBeGreaterThan(opened)
  })

  it('시작 시각이 지나면 띠에 「지금 방송중」이 나타난다', async () => {
    // 봇 방이 이미 열린 편성이 1분 뒤 시작한다 — 서버는 시작 시각이 지나면 LIVE로 계산한다.
    const startsAt = NOW.getTime() + MINUTE_MS
    const state = givenServer()
    state.rooms = [...state.rooms, botRoom(new Date(startsAt).toISOString())]
    server.use(
      http.get('*/v1/schedule', () => {
        state.scheduleReads += 1
        const isLive = Date.now() >= startsAt
        return HttpResponse.json({
          ...buildMockWeekSchedule(NOW),
          slots: [slotAt(startsAt, isLive ? 'LIVE' : 'OPEN', BOT_ROOM_ID)],
        })
      }),
    )
    const { queryClient } = await openLobby()
    await waitFor(() => expect(scheduleState(queryClient)).toBe('success'))
    expect(liveStrip()).not.toBeInTheDocument()

    await advance(60_000)
    await advanceUntil(() => expect(liveStrip()).toBeInTheDocument())

    // LIVE가 보이면 다시 부르지 않는다.
    const live = state.scheduleReads
    await advance(30_000)
    expect(state.scheduleReads).toBe(live)
  })

  it('방 열림 시각·시작 시각 트리거도 같은 빠르기다', async () => {
    // 20초 뒤가 방 열림 시각인 예정 편성, 50초 뒤 시작하는 입장 가능 편성(봇 방이 이미 로비에 있다).
    const opensAt = NOW.getTime() + 20_000
    const opening = {
      ...slotAt(opensAt + 60 * MINUTE_MS, 'SCHEDULED', null),
      slotId: 'opening',
    }
    const startsAt = NOW.getTime() + 50_000
    const liveRoom = roomSummary({
      roomId: 'r_live',
      title: '곧 시작하는 방',
      scheduledStartsAt: new Date(startsAt).toISOString(),
    })
    const state = givenServer()
    state.rooms = [...state.rooms, liveRoom]
    let hasBotOpened = false
    server.use(
      http.get('*/v1/schedule', () => {
        state.scheduleReads += 1
        state.scheduleReadAt.push(Date.now())
        const isLive = Date.now() >= startsAt
        return HttpResponse.json({
          ...buildMockWeekSchedule(NOW),
          slots: [
            {
              ...slotAt(startsAt, isLive ? 'LIVE' : 'OPEN', 'r_live'),
              slotId: 'starting',
            },
            hasBotOpened
              ? { ...opening, status: 'OPEN', roomId: BOT_ROOM_ID }
              : opening,
          ],
        })
      }),
    )
    const { queryClient } = await openLobby()
    await waitFor(() => expect(scheduleState(queryClient)).toBe('success'))

    // 방 열림 시각 3초 뒤부터 2초마다 — 10초에 다섯 번(5초 간격이면 두 번).
    const openWatchedAt = opensAt + 3_000
    await advanceTo(openWatchedAt)
    expect(
      readsBetween(state.scheduleReadAt, openWatchedAt - 3_000, openWatchedAt),
    ).toBe(0)
    await advance(10_000)
    const openReads = readsBetween(
      state.scheduleReadAt,
      openWatchedAt,
      openWatchedAt + 10_000,
    )
    expect(openReads).toBeGreaterThanOrEqual(4)
    expect(openReads).toBeLessThanOrEqual(6)

    // 봇이 방을 열면 늦어도 다음 바퀴(2초)에 받은 편성표로 바로 로비를 다시 받는다.
    hasBotOpened = true
    state.rooms = [...state.rooms, botRoom(opening.startsAt)]
    const botOpenedAt = Date.now()
    await advanceUntil(() => expect(botCard()).toBeInTheDocument())
    expect(Date.now() - botOpenedAt).toBeLessThanOrEqual(3_000)

    // 시작 시각 3초 뒤부터도 2초마다 — 2초 뒤 받은 편성표로 띠에 「지금 방송중」이 나타난다.
    const startWatchedAt = startsAt + 3_000
    await advanceTo(startWatchedAt)
    expect(liveStrip()).not.toBeInTheDocument()
    await advanceUntil(() => expect(liveStrip()).toBeInTheDocument())
    expect(Date.now() - startWatchedAt).toBeLessThanOrEqual(3_000)
  })

  it('탭이 백그라운드면 짧게 다시 부르지 않는다', async () => {
    visibility = 'hidden'
    const state = givenServer([
      slotAt(NOW.getTime() + 61 * MINUTE_MS, 'SCHEDULED', null),
    ])
    await openLobby()
    const opened = {
      schedule: state.scheduleReads,
      lobby: state.lobbyReads,
    }

    // 방 열림 시각이 지나고 봇이 방을 열어도, 탭이 숨겨진 동안은 묻지 않는다.
    await advance(70_000)
    openBotRoom(state, 'watched')
    await advance(30_000)

    expect(state.scheduleReads).toBe(opened.schedule)
    expect(state.lobbyReads).toBe(opened.lobby)
    expect(botCard()).not.toBeInTheDocument()
  })
})
