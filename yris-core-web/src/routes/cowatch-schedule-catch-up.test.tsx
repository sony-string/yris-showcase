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
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { weekScheduleQueryOptions } from '@/api/cowatch-schedule'
import { lobbyPageSchema, type RoomSummary } from '@/schemas/cowatch'
import {
  weekScheduleSchema,
  type ScheduleSlot,
} from '@/schemas/cowatch-schedule'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { i18n } from '@/lib/i18n'
import reproRooms from '@/test/cowatch/repro-lobby-1929/visitors-rooms.json'
import reproSchedule from '@/test/cowatch/repro-lobby-1929/schedule.json'

/**
 * 편성 따라잡기 — 로비를 열어 둔 탭이 자기가 편성하지 않은(다른 탭·다른 회원·어드민) 편성의 봇 방도 새로고침
 * 없이 보인다.
 *
 * 시험대 재현(10-29 19:2x KST, 「방이 만들어졌는데도 로비 방 목록에 안 뜬다」)에서 받은 로비 응답
 * (`visitors-rooms.json`, 19:20:47)과 이번 주 편성표(`schedule.json`)를 바탕으로 한다. 19:30 편성은 입장
 * 가능(OPEN)이고 봇(편성봇4)이 연 방이 이어져 있다 — 19:20:47은 그 편성의 방 열림 창(18:30부터) 안이다.
 * 시계(`Date`)와 타이머를 가짜로 두고 진짜 시간과 함께 흐르게 한 뒤, 필요한 만큼 테스트가 당긴다.
 */

/** 로비 응답을 받은 시각 — 목 19:20:47 KST. */
const CAPTURED_AT = new Date('2026-10-29T10:20:47Z')
const REPRO_ROOM_TITLE = '[19:30 편성] 장송의 프리렌 1~4화'
const SCHEDULE_KEY = weekScheduleQueryOptions().queryKey

const REPRO_WEEK = weekScheduleSchema.parse(reproSchedule)
const REPRO_LOBBY = lobbyPageSchema.parse(reproRooms)
/** 19:30 편성 — 입장 가능, 봇 방이 이어졌다. */
const REPRO_SLOT = requireValue(
  REPRO_WEEK.slots.find((slot) => slot.roomId !== null),
  '재현 편성표에 방이 이어진 편성이 없다',
)
const REPRO_ROOM = requireValue(
  REPRO_LOBBY.items[0],
  '재현 로비 응답에 방이 없다',
)
/** 19:30 편성을 뺀 나머지 — 이미 끝난 편성 둘. */
const OTHER_SLOTS = REPRO_WEEK.slots.filter((slot) => slot !== REPRO_SLOT)
/** 19:30 편성이 막 들어와 봇이 아직 방을 열지 않았다. */
const PENDING_SLOT: ScheduleSlot = {
  ...REPRO_SLOT,
  status: 'SCHEDULED',
  roomId: null,
}

let visibility: DocumentVisibilityState = 'visible'

function requireValue<T>(value: T | undefined, message: string): T {
  if (value === undefined) throw new Error(message)
  return value
}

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
    now: CAPTURED_AT,
    shouldAdvanceTime: true,
  })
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

interface ServerState {
  slots: ScheduleSlot[]
  rooms: RoomSummary[]
  scheduleReads: number
  lobbyReads: number
}

/**
 * 편성표·로비 서버 — 조회 횟수를 센다. 테스트가 `slots`·`rooms`를 바꾸면 다음 조회부터 그 값이 나간다(다른
 * 탭의 편성하기·봇의 방 열기).
 */
function givenServer(slots: ScheduleSlot[], rooms: RoomSummary[]): ServerState {
  const state: ServerState = { slots, rooms, scheduleReads: 0, lobbyReads: 0 }
  server.use(
    http.get('*/v1/schedule', () => {
      state.scheduleReads += 1
      return HttpResponse.json({ ...REPRO_WEEK, slots: state.slots })
    }),
    http.get('*/v1/visitors/rooms', () => {
      state.lobbyReads += 1
      return HttpResponse.json({
        ...REPRO_LOBBY,
        items: state.rooms,
        facets: state.rooms.length > 0 ? REPRO_LOBBY.facets : { animes: [] },
        total: state.rooms.length,
      })
    }),
  )
  return state
}

/** 봇이 19:30 편성의 방을 열었다 — 편성은 입장 가능(방 이어짐), 로비에는 그 방이 있다. */
function openBotRoom(state: ServerState) {
  state.slots = [...OTHER_SLOTS, REPRO_SLOT]
  state.rooms = [REPRO_ROOM]
}

async function openLobby() {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: '/cowatch' })
  await waitFor(() =>
    expect(rendered.queryClient.getQueryState(SCHEDULE_KEY)?.status).toBe(
      'success',
    ),
  )
  return rendered
}

function reproCard(): HTMLElement | null {
  return (
    screen
      .queryByRole('heading', { level: 3, name: REPRO_ROOM_TITLE })
      ?.closest('article') ?? null
  )
}

function readsOf(state: ServerState) {
  return { schedule: state.scheduleReads, lobby: state.lobbyReads }
}

describe('시험대 재현 자료', () => {
  it('재현 자료 그대로: 시작 전 편성 방이 로비 목록에 「19:30 시작」 카드로 보인다', async () => {
    server.use(
      http.get('*/v1/schedule', () => HttpResponse.json(reproSchedule)),
      http.get('*/v1/visitors/rooms', () => HttpResponse.json(reproRooms)),
    )
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch' })

    await screen.findByRole('heading', { level: 3, name: REPRO_ROOM_TITLE })
    const card = reproCard()
    if (card === null) throw new Error('재현 방 카드가 없다')
    expect(
      within(card).getByText(
        i18n.t('cowatch.lobby.startsAt', { time: '19:30' }),
      ),
    ).toBeVisible()
    // 시작 전 편성 방의 방장 줄은 닉네임만 — 「N분 전 시작」이 붙지 않는다.
    expect(within(card).getByText('방장 편성봇4')).toBeVisible()
    expect(within(card).queryByText(/분 전 시작/)).not.toBeInTheDocument()
  })
})

describe('열어 둔 로비의 편성 따라잡기', () => {
  it('다른 탭에서 넣은 편성: 로비를 열어 둔 뒤 편성표에 방 열림 창 안 편성이 새로 생기고 봇이 방을 열면, 새로고침 없이 로비에 그 방이 나타난다', async () => {
    const state = givenServer(OTHER_SLOTS, [])
    await openLobby()
    const opened = readsOf(state)

    // 다른 탭에서 19:30 칸에 편성했다 — 이 탭은 1분마다 편성표를 다시 받아야 안다.
    state.slots = [...OTHER_SLOTS, PENDING_SLOT]
    await advance(30_000)
    expect(state.scheduleReads).toBe(opened.schedule)

    // 1분이 지나 편성표를 다시 받으면(1번) 그 편성을 짧게(첫 30초는 2초마다) 지켜본다 — 15초에 일곱 번.
    await advance(45_000)
    expect(state.scheduleReads).toBeGreaterThanOrEqual(opened.schedule + 7)
    expect(reproCard()).not.toBeInTheDocument()

    openBotRoom(state)
    await advanceUntil(() => expect(reproCard()).toBeInTheDocument())
    const card = reproCard()
    if (card === null) throw new Error('재현 방 카드가 없다')
    expect(
      within(card).getByText(
        i18n.t('cowatch.lobby.startsAt', { time: '19:30' }),
      ),
    ).toBeVisible()
    expect(state.lobbyReads).toBeGreaterThan(opened.lobby)

    // 로비에 방이 보이면 짧게 다시 부르지 않는다(편성표의 1분 주기만 남는다).
    const found = readsOf(state)
    await advance(30_000)
    expect(readsOf(state)).toStrictEqual(found)
  })

  it('이미 방이 이어진 편성인데 로비 캐시에 그 방이 없으면 로비를 다시 받아 보인다', async () => {
    const state = givenServer(OTHER_SLOTS, [])
    await openLobby()
    const opened = readsOf(state)

    // 이 탭이 모르는 사이 다른 탭에서 편성했고 봇이 방까지 열었다.
    openBotRoom(state)
    await advance(30_000)
    expect(reproCard()).not.toBeInTheDocument()
    expect(state.lobbyReads).toBe(opened.lobby)

    // 1분 주기로 받은 편성표에는 방이 이어졌는데 로비 캐시에는 없다 — 로비를 다시 받는다.
    await advance(30_000)
    await advanceUntil(() => expect(reproCard()).toBeInTheDocument())
    expect(state.lobbyReads).toBeGreaterThan(opened.lobby)

    const found = readsOf(state)
    await advance(30_000)
    expect(state.lobbyReads).toBe(found.lobby)
  })

  it('처음 받은 편성표에 이미 이어진 방이 로비에 없으면(조건이 가린 방) 로비를 다시 받지 않는다', async () => {
    // 로비를 열 때부터 봇 방이 이어져 있는데 로비 응답에는 없다 — 탭·작품·검색이 가린 경우와 같다.
    const state = givenServer([...OTHER_SLOTS, REPRO_SLOT], [])
    await openLobby()
    const opened = readsOf(state)

    await advance(30_000)
    expect(state.lobbyReads).toBe(opened.lobby)
  })

  it('방이 이어졌는데 로비가 그 방을 계속 안 돌려주면 로비는 두 번까지만 다시 받는다', async () => {
    const state = givenServer(OTHER_SLOTS, [])
    await openLobby()
    const opened = readsOf(state)

    // 다른 탭의 편성에 봇이 방을 열었지만, 지금 로비 조건에는 그 방이 나오지 않는다.
    state.slots = [...OTHER_SLOTS, REPRO_SLOT]
    await advance(150_000)
    expect(state.lobbyReads - opened.lobby).toBeGreaterThanOrEqual(1)
    expect(state.lobbyReads - opened.lobby).toBeLessThanOrEqual(2)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('같은 편성을 계속 다시 지켜보지 않는다', async () => {
    // 방 열림 창 안 편성인데 봇이 끝까지 방을 열지 않는다.
    const state = givenServer([...OTHER_SLOTS, PENDING_SLOT], [])
    await openLobby()
    const opened = readsOf(state)

    // 받자마자 그 편성을 첫 30초는 2초마다(15번), 그 뒤 5초마다(12번) 지켜보고, 90초가 지나면 조용히 멈춘다.
    await advance(95_000)
    const settled = state.scheduleReads
    expect(settled).toBeGreaterThanOrEqual(opened.schedule + 24)

    // 그 뒤로는 1분 주기로 같은 편성표를 받아도 그 편성을 다시 지켜보지 않는다.
    await advance(120_000)
    const later = state.scheduleReads - settled
    expect(later).toBeGreaterThanOrEqual(1)
    expect(later).toBeLessThanOrEqual(2)
    expect(state.lobbyReads).toBe(opened.lobby)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('탭이 숨으면 60초 다시 받기도 하지 않는다', async () => {
    const state = givenServer(OTHER_SLOTS, [])
    await openLobby()
    const opened = readsOf(state)

    visibility = 'hidden'
    state.slots = [...OTHER_SLOTS, PENDING_SLOT]
    await advance(130_000)
    expect(readsOf(state)).toStrictEqual(opened)

    // 돌아오면 묵은 편성표를 다시 받고(창 포커스 재조회), 그 사이 들어온 편성을 따라잡아 짧게 지켜본다.
    visibility = 'visible'
    act(() => {
      document.dispatchEvent(new Event('visibilitychange', { bubbles: true }))
    })
    await advanceUntil(() =>
      expect(state.scheduleReads).toBeGreaterThanOrEqual(opened.schedule + 2),
    )
  })
})
