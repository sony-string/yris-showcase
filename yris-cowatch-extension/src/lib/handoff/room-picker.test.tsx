import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import {
  afterEach,
  beforeEach,
  describe,
  expect,
  it,
  onTestFinished,
  vi,
} from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { IntroSlot } from '@/components/HandoffSlots'
import { PanelBody } from '@/components/PanelBody'
import { startTokenManager } from '@/lib/auth/token-manager'
import { closeRoom } from '@/lib/handoff/ext-room'
import { getRejoinWait, subscribeRejoinWait } from '@/lib/handoff/rejoin-wait'
import {
  HANDOFF_FRESH_MS,
  retryRoomPick,
  startRoomPicker,
} from '@/lib/handoff/room-picker'
import { startRoomPairs, type RoomPairs } from '@/lib/handoff/room-pairs'
import { openWebRoomLogin } from '@/lib/handoff/web-lobby'
import { hasPlayed, playerChannel } from '@/lib/player-channel'
import type * as PlayerChannelModule from '@/lib/player-channel'
import { startRoomModule } from '@/lib/room/room-state'
import { server } from '@/mocks/server'
import type { Account } from '@/schemas/account'
import type { TabHandoff } from '@/schemas/room-pairs'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { createFakeRealtime } from '@/test/fake-realtime'
import {
  installHandoffChrome,
  readPairs,
  seedPairs,
  type HandoffChrome,
} from '@/test/fake-handoff'
import {
  RECONSENT,
  SIGNED_OUT,
  UNREACHABLE,
  guest,
  signedIn,
  writeAccount,
} from '@/test/render-panel'
import { seedAuth } from '@/test/refresh-server'
import { makeAccessToken } from '@/test/tokens'

// 재생 화면을 떠나면 방을 나가는 판정의 입력 — 기본은 실제(통로가 없어 거짓)이고 케이스가 바꾼다.
vi.mock('@/lib/player-channel', async (importOriginal) => {
  const actual = await importOriginal<typeof PlayerChannelModule>()
  return { ...actual, hasPlayed: vi.fn(actual.hasPlayed) }
})

vi.mock('@/lib/handoff/ext-room', () => ({
  closeRoom: vi.fn(),
  useRoomFrameProps: vi.fn(() => ({})),
}))

const EPISODE_URL = 'https://www.netflix.com/watch/81234567'
const store = () => useOpenRoomsStore.getState()
/** 새 신원의 참여 목록을 확인하고 다시 참여를 기다리기로 정했는가(이유가 정해짐). */
const isWaitingRejoin = () => (getRejoinWait()?.reason ?? null) !== null

let chrome: HandoffChrome
/** 백그라운드 방 짝 처리기 — 넘김(`handOff`)을 웹의 `open-room`처럼 직접 부를 때 쓴다. */
let roomPairs: RoomPairs
let log: string[]
let stops: (() => void)[]

/** 골격 저장소 동작을 감싸 부른 순서를 남긴다(테스트가 끝나면 되돌린다). */
function recordStore(): void {
  const original = store()
  const { show, setSnapshot, markPicked, setEntryResult, markClosed, remove } =
    original
  useOpenRoomsStore.setState({
    show: (id) => (log.push(`show:${id}`), show(id)),
    setSnapshot: (id, snapshot) => (
      log.push(`setSnapshot:${id}`),
      setSnapshot(id, snapshot)
    ),
    markPicked: () => (log.push('markPicked'), markPicked()),
    setEntryResult: (result) => (
      log.push(`setEntryResult:${result}`),
      setEntryResult(result)
    ),
    markClosed: (id, reason) => (
      log.push(`markClosed:${id}`),
      markClosed(id, reason)
    ),
    remove: (id) => (log.push(`remove:${id}`), remove(id)),
  })
  onTestFinished(() =>
    useOpenRoomsStore.setState({
      show,
      setSnapshot,
      markPicked,
      setEntryResult,
      markClosed,
      remove,
    }),
  )
}

type Responder = (roomId: string) => Response | Promise<Response>

function entry(roomId: string, extra: Record<string, unknown> = {}) {
  return HttpResponse.json({
    roomId,
    title: `방 ${roomId}`,
    viewerCount: 3,
    sync: null,
    ...extra,
  })
}

const problem = (status: number, type: string) => () =>
  HttpResponse.json({ type, title: 'Error', status }, { status })

/** 참여 목록과 입장을 덮고 받은 요청을 센다. 입장은 `join:<방>`으로 순서 기록에도 남긴다. */
function mockRooms(
  options: {
    participations?: string[] | (() => Response)
    join?: Responder
  } = {},
) {
  const requests = {
    participations: 0,
    joins: [] as string[],
    bodies: [] as string[],
  }
  server.use(
    http.get('*/v1/participations', () => {
      requests.participations++
      const { participations = [] } = options
      if (typeof participations === 'function') return participations()
      return HttpResponse.json({
        items: participations.map((roomId) => ({
          roomId,
          title: roomId,
          viewerCount: 1,
        })),
      })
    }),
    http.post('*/v1/rooms/:roomId/join', async ({ params, request }) => {
      const roomId = String(params.roomId)
      requests.joins.push(roomId)
      requests.bodies.push(await request.text())
      log.push(`join:${roomId}`)
      return (options.join ?? entry)(roomId)
    }),
  )
  return requests
}

/** 이 패널이 붙은 탭. */
const PANEL_TAB = 7

/** 이 패널 탭의 넘김 기록. */
function handoff(
  roomId: string,
  at: number,
  needsTab = false,
): Record<string, TabHandoff> {
  return { [PANEL_TAB]: { roomId, at, needsTab } }
}

/** 이 패널 탭의 방 짝. */
const paired = (roomId: string) => ({ [PANEL_TAB]: roomId })

function startPanel(): void {
  stops.push(startRoomPicker())
}

async function settle(): Promise<void> {
  for (let i = 0; i < 10; i++) await new Promise((r) => setTimeout(r, 0))
}

beforeEach(async () => {
  log = []
  stops = []
  chrome = installHandoffChrome()
  // 패널은 창 1의 넷플릭스 탭 7에 붙어 있다 — 패널 주소로 자기 탭을 안다.
  chrome.addTab(PANEL_TAB, { windowId: 1, active: true })
  window.history.replaceState(null, '', `/sidepanel.html?tabId=${PANEL_TAB}`)
  roomPairs = startRoomPairs()
  stops.push(() => roomPairs.stop(), startTokenManager())
  await seedAuth({
    accessToken: makeAccessToken({ sub: 'user-a' }),
    expiresAt: Date.now() + 600_000,
  })
  recordStore()
  vi.mocked(closeRoom).mockReset()
  vi.mocked(closeRoom).mockImplementation((roomId, reason) => {
    log.push(`closeRoom:${roomId}:${reason}`)
  })
  vi.spyOn(playerChannel, 'openTab').mockImplementation(() => {})
})

afterEach(() => {
  for (const stop of stops.reverse()) stop()
  vi.restoreAllMocks()
  vi.useRealTimers()
  window.history.replaceState(null, '', '/')
})

/** 이미 R을 보는 중 — 이 탭의 짝 R을 참여 목록 [R]로 고르고 입장까지 끝냈다. */
async function watching(
  roomId: string,
  account: Account = signedIn(),
  requests = mockRooms({ participations: [roomId] }),
) {
  const { byTab } = await readPairs()
  await seedPairs({ byTab: { ...byTab, ...paired(roomId) } })
  await writeAccount(account)
  startPanel()
  await vi.waitFor(() => expect(log).toContain(`setSnapshot:${roomId}`))
  log.length = 0
  return requests
}

describe('넘김으로 고르기', () => {
  it('넘김으로 열린 패널은 참여 목록 없이 show·markPicked 뒤 빈 객체 본문의 join R 1건을 보내고 setSnapshot한다 — #41', async () => {
    const requests = mockRooms()
    startPanel()
    await settle()

    await seedPairs({ handoffs: handoff('R', 2000) })
    await writeAccount(signedIn())

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(log).toEqual([
      'setEntryResult:null',
      'show:R',
      'markPicked',
      'join:R',
      'setSnapshot:R',
    ])
    expect(requests.participations).toBe(0)
    expect(requests.joins).toEqual(['R'])
    expect(requests.bodies).toEqual(['{}'])
  })

  it('넘김 기록이 패널보다 먼저 끝났으면(첫 읽기에 방금 쓴 at) 참여 목록 없이 R에 들어간다 — #41', async () => {
    // 참여 목록을 부르면 503 — 넘김을 놓치면 R 대신 「다시 시도」가 된다.
    const requests = mockRooms({
      participations: problem(503, 'server-busy'),
    })
    await seedPairs({ handoffs: handoff('R', Date.now()) })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(log).toEqual([
      'setEntryResult:null',
      'show:R',
      'markPicked',
      'join:R',
      'setSnapshot:R',
    ])
    expect(requests.participations).toBe(0)
    expect(requests.joins).toEqual(['R'])
  })

  it('먼저 끝난 넘김 R이 needsTab이면 참여 목록 없이 R에 들어가 입장 응답 주소로 탭을 옮긴다 — #41·#42', async () => {
    await seedPairs({
      byTab: paired('R'),
      handoffs: handoff('R', Date.now(), true),
    })
    const requests = mockRooms({
      participations: ['S', 'R'],
      join: (roomId) => entry(roomId, { sync: { ott: { url: EPISODE_URL } } }),
    })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(requests.participations).toBe(0)
    expect(requests.joins).toEqual(['R'])
    expect(playerChannel.openTab).toHaveBeenCalledWith('R', EPISODE_URL)
  })

  it('첫 읽기의 at이 넘김 유효 시간보다 오래됐으면 넘김이 아니라 참여 목록을 확인하고 들어간다', async () => {
    await seedPairs({
      byTab: paired('R'),
      handoffs: handoff('R', Date.now() - HANDOFF_FRESH_MS - 1_000),
    })
    const requests = mockRooms({ participations: ['S', 'R'] })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(requests.joins).toEqual(['R']))
    expect(requests.participations).toBe(1)
  })

  it('needsTab인 넘김의 입장 응답에 넷플릭스 주소 U가 있으면 openTab에 R·U를 1회 넘긴다 — #42', async () => {
    mockRooms({
      join: (roomId) => entry(roomId, { sync: { ott: { url: EPISODE_URL } } }),
    })
    await writeAccount(signedIn())
    startPanel()
    await settle()

    await seedPairs({ handoffs: handoff('R', 2000, true) })

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(playerChannel.openTab).toHaveBeenCalledTimes(1)
    expect(playerChannel.openTab).toHaveBeenCalledWith('R', EPISODE_URL)
  })

  it('needsTab인 넘김의 입장 응답 sync.ott.url이 TVING 1화 주소여도 openTab에 그 주소를 1회 넘긴다 — FDH-409 #20', async () => {
    const tvingUrl = 'https://www.tving.com/player/E003278306'
    mockRooms({
      join: (roomId) => entry(roomId, { sync: { ott: { url: tvingUrl } } }),
    })
    await writeAccount(signedIn())
    startPanel()
    await settle()

    await seedPairs({ handoffs: handoff('R', 2000, true) })

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(playerChannel.openTab).toHaveBeenCalledTimes(1)
    expect(playerChannel.openTab).toHaveBeenCalledWith('R', tvingUrl)
  })

  it('needsTab인데 sync가 null이면 탭 요청 없이 setSnapshot만 한다 — #43', async () => {
    mockRooms()
    await writeAccount(signedIn())
    startPanel()
    await settle()

    await seedPairs({ handoffs: handoff('R', 2000, true) })

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(playerChannel.openTab).not.toHaveBeenCalled()
  })
})

describe('넘김 없이 고르기 — LD-4', () => {
  it('툴바로 다시 열었고 이 탭이 R의 짝이면 참여 S·R에서 R에 들어간다 — #44', async () => {
    await seedPairs({ byTab: paired('R') })
    const requests = mockRooms({ participations: ['S', 'R'] })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(requests.joins).toEqual(['R']))
  })

  it('다른 탭 8이 방금 S를 넘겨받았어도 이 탭의 방 R에 들어간다 — #45', async () => {
    chrome.addTab(8, { windowId: 1, active: true })
    await seedPairs({
      byTab: { ...paired('R'), '8': 'S' },
      handoffs: { '8': { roomId: 'S', at: Date.now(), needsTab: false } },
    })
    const requests = mockRooms({ participations: ['S', 'R'] })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(requests.joins).toEqual(['R']))
    await settle()
    expect(store().rooms.map((room) => room.roomId)).toEqual(['R'])
  })

  it('이 탭에 짝이 없으면 참여 중인 방 R·S가 있어도 서버 요청 없이 markPicked만 부른다 — #46', async () => {
    const requests = mockRooms({ participations: ['R', 'S'] })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(log).toContain('markPicked'))
    await settle()
    expect(log).toEqual(['setEntryResult:null', 'markPicked'])
    expect(requests.participations).toBe(0)
    expect(requests.joins).toEqual([])
  })

  it('주소에 탭이 없는 패널은 고를 방이 없어 markPicked만 부른다 — #46', async () => {
    window.history.replaceState(null, '', '/sidepanel.html')
    await seedPairs({ byTab: paired('R'), handoffs: handoff('R', Date.now()) })
    const requests = mockRooms({ participations: ['R'] })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(log).toContain('markPicked'))
    await settle()
    expect(log).toEqual(['setEntryResult:null', 'markPicked'])
    expect(requests.joins).toEqual([])
  })

  it('이 탭의 짝 R이 참여 S에 없으면 R을 잊고 고르지 않는다 — #47', async () => {
    await seedPairs({ byTab: paired('R') })
    const sendMessage = vi.spyOn(fakeBrowser.runtime, 'sendMessage')
    const requests = mockRooms({ participations: ['S'] })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(log).toContain('markPicked'))
    expect(sendMessage).toHaveBeenCalledWith({
      type: 'room/forget',
      roomId: 'R',
    })
    await vi.waitFor(async () => expect((await readPairs()).byTab).toEqual({}))
    expect(log).toEqual(['setEntryResult:null', 'markPicked'])
    expect(requests.joins).toEqual([])
  })

  it('로그인인데 짝도 참여도 없으면 markPicked만 부른다 — #48', async () => {
    const requests = mockRooms({ participations: [] })
    await writeAccount(signedIn())

    startPanel()

    await vi.waitFor(() => expect(log).toContain('markPicked'))
    await settle()
    expect(log).toEqual(['setEntryResult:null', 'markPicked'])
    expect(requests.joins).toEqual([])
  })

  it('로그아웃이고 짝이 없으면 서버 요청 없이 markPicked만 부른다 — #49', async () => {
    const requests = mockRooms()
    await writeAccount(SIGNED_OUT)

    startPanel()

    await vi.waitFor(() => expect(log).toContain('markPicked'))
    await settle()
    expect(log).toEqual(['setEntryResult:null', 'markPicked'])
    expect(requests.participations).toBe(0)
    expect(requests.joins).toEqual([])
  })

  it('로그아웃이고 이 탭의 짝 R이 있으면 서버 요청 없이 show R·markPicked를 부른다 — #50', async () => {
    await seedPairs({ byTab: paired('R') })
    const requests = mockRooms()
    await writeAccount(SIGNED_OUT)

    startPanel()

    await vi.waitFor(() => expect(log).toContain('markPicked'))
    await settle()
    expect(log).toEqual(['setEntryResult:null', 'show:R', 'markPicked'])
    expect(store().rooms[0]?.snapshot).toBeNull()
    expect(requests.participations + requests.joins.length).toBe(0)
  })

  it.each([
    { name: '재동의·짝 R', account: RECONSENT, hasPair: true, shown: true },
    {
      name: '연결 실패·짝 R',
      account: UNREACHABLE,
      hasPair: true,
      shown: true,
    },
    {
      name: '재동의·짝 없음',
      account: RECONSENT,
      hasPair: false,
      shown: false,
    },
  ])(
    '$name이면 show R은 짝이 있을 때만이다 — #51',
    async ({ account, hasPair, shown }) => {
      if (hasPair) await seedPairs({ byTab: paired('R') })
      const requests = mockRooms()
      await writeAccount(account)

      startPanel()

      await vi.waitFor(() => expect(log).toContain('markPicked'))
      await settle()
      expect(log).toEqual(
        shown
          ? ['setEntryResult:null', 'show:R', 'markPicked']
          : ['setEntryResult:null', 'markPicked'],
      )
      expect(requests.participations).toBe(0)
    },
  )

  it('로그아웃 중 넣은 R은 로그인되면 참여 R로 다시 골라 들어가고 setSnapshot한다 — #52', async () => {
    await seedPairs({ byTab: paired('R') })
    const requests = mockRooms({ participations: ['R'] })
    await writeAccount(SIGNED_OUT)
    startPanel()
    await vi.waitFor(() => expect(log).toContain('show:R'))

    await writeAccount(signedIn())

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(requests.joins).toEqual(['R'])
  })
})

describe('다시 고르기', () => {
  it('R을 보는 중 S의 짝 탭 8이 활성 탭이 되거나 같은 계정이 로그아웃 뒤 다시 로그인해도 R 그대로다 — #53', async () => {
    chrome.addTab(8, { windowId: 1 })
    await seedPairs({ byTab: { '8': 'S' } })
    const requests = await watching('R')

    chrome.tabsUpdate(8, { active: true })
    await settle()
    await writeAccount(SIGNED_OUT)
    await settle()
    await writeAccount(signedIn())
    await settle()

    expect(log.filter((call) => call.startsWith('show'))).toEqual([])
    expect(requests.joins).toEqual(['R'])
    expect(store().rooms[0]?.roomId).toBe('R')
  })

  it('R을 보는 중 다른 탭 8이 S를 넘겨받아도 R 그대로다 — #54', async () => {
    const requests = await watching('R')

    await seedPairs({
      handoffs: { '8': { roomId: 'S', at: 5000, needsTab: false } },
    })
    await settle()

    expect(log).toEqual([])
    expect(requests.joins).toEqual(['R'])
    expect(store().rooms.map((room) => room.roomId)).toEqual(['R'])
  })

  it('R을 보는 중 같은 R로 at만 바뀌면 패널 다시 열기로 보고 show R·join R 1건이다 — #55', async () => {
    await seedPairs({ handoffs: handoff('R', 1000) })
    const requests = await watching('R')

    await seedPairs({ handoffs: handoff('R', 5000) })

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(log).toEqual([
      'setEntryResult:null',
      'show:R',
      'markPicked',
      'join:R',
      'setSnapshot:R',
    ])
    expect(requests.joins).toEqual(['R', 'R'])
  })

  it('넘김 기록에서 needsTab만 바뀌고 at이 그대로면 고르지 않는다 — #56', async () => {
    await seedPairs({ handoffs: handoff('R', 1000, true) })
    const requests = await watching('R')

    await seedPairs({ handoffs: handoff('R', 1000, false) })
    await settle()

    expect(log).toEqual([])
    expect(requests.joins).toEqual(['R'])
  })

  it('다른 계정이 로그인하면 한 번 다시 고른다 — #57', async () => {
    const requests = await watching('R', signedIn('A'))

    await writeAccount(signedIn('B'))

    await vi.waitFor(() => expect(requests.joins).toEqual(['R', 'R']))
    await settle()
    expect(log.filter((call) => call === 'setEntryResult:null')).toHaveLength(1)
    expect(requests.participations).toBe(2)
  })

  it('입장 진행 중 같은 R을 다시 넘겨받으면 늦게 온 앞 응답을 버리고 뒤 응답만 반영한다 — #63', async () => {
    let releaseFirst: () => void = () => {}
    const heldFirst = new Promise<void>((resolve) => (releaseFirst = resolve))
    let joins = 0
    mockRooms({
      join: async (roomId) => {
        const order = ++joins
        if (order === 1) await heldFirst
        return entry(roomId, { title: `응답 ${order}` })
      },
    })
    await writeAccount(signedIn())
    startPanel()
    await settle()
    await seedPairs({ handoffs: handoff('R', 2000) })
    await vi.waitFor(() => expect(log).toContain('join:R'))

    await seedPairs({ handoffs: handoff('R', 3000) })
    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    releaseFirst()
    await settle()

    expect(log.filter((call) => call.startsWith('setSnapshot'))).toEqual([
      'setSnapshot:R',
    ])
    expect(store().rooms[0]?.snapshot?.title).toBe('응답 2')
  })

  it('고르기 결과가 entry-ended일 때 새 넘김이 오면 결과 지우기가 show보다 먼저 1회다 — #77', async () => {
    mockRooms()
    await writeAccount(signedIn())
    startPanel()
    await vi.waitFor(() => expect(log).toContain('markPicked'))
    act(() => store().setEntryResult('entry-ended'))
    log.length = 0

    await seedPairs({ handoffs: handoff('S', 3000) })

    await vi.waitFor(() => expect(log).toContain('show:S'))
    expect(log.slice(0, 2)).toEqual(['setEntryResult:null', 'show:S'])
    expect(log.filter((call) => call === 'setEntryResult:null')).toHaveLength(1)
  })
})

describe('입장 결과', () => {
  /** 넘김으로 R을 고르고 입장 응답을 기다린다. */
  async function handOffR(join: Responder) {
    const requests = mockRooms({ join })
    await writeAccount(signedIn())
    startPanel()
    await settle()
    log.length = 0
    await seedPairs({ handoffs: handoff('R', 2000) })
    await vi.waitFor(() => expect(log).toContain('join:R'))
    await settle()
    return requests
  }

  it('403 kicked면 closeRoom R·kicked만 부르고 결과·markClosed·room/forget은 없다 — #58', async () => {
    const sendMessage = vi.spyOn(fakeBrowser.runtime, 'sendMessage')

    await handOffR(problem(403, 'kicked'))

    expect(closeRoom).toHaveBeenCalledTimes(1)
    expect(closeRoom).toHaveBeenCalledWith('R', 'kicked')
    expect(
      log.filter((call) => call.startsWith('setEntryResult:entry')),
    ).toEqual([])
    expect(log.filter((call) => call.startsWith('markClosed'))).toEqual([])
    expect(sendMessage).not.toHaveBeenCalledWith(
      expect.objectContaining({ type: 'room/forget' }),
    )
  })

  it.each([
    { status: 409, type: 'room-ended' },
    { status: 404, type: 'room-not-found' },
  ])(
    '$status $type면 closeRoom R·ended 뒤 entry-ended다 — #59',
    async ({ status, type }) => {
      await handOffR(problem(status, type))

      expect(log.slice(-2)).toEqual([
        'closeRoom:R:ended',
        'setEntryResult:entry-ended',
      ])
    },
  )

  it.each([
    { name: '500', join: problem(500, 'internal') },
    { name: '네트워크 오류', join: () => HttpResponse.error() },
    {
      name: '403 join-condition-failed',
      join: problem(403, 'join-condition-failed'),
    },
  ])(
    '$name이면 entry-error만 두고 R은 목록에 남는다 — #60',
    async ({ join }) => {
      await handOffR(join)

      expect(log.slice(-1)).toEqual(['setEntryResult:entry-error'])
      expect(closeRoom).not.toHaveBeenCalled()
      expect(store().rooms.map((room) => room.roomId)).toEqual(['R'])
    },
  )

  it('10초 안에 입장 응답이 없으면 취소하고 entry-error다 — #60', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    /** 가짜 시계를 1ms씩만 움직여 그 기록이 나올 때까지 흘린다. */
    async function until(call: string): Promise<void> {
      for (let i = 0; i < 100 && !log.includes(call); i++) {
        await vi.advanceTimersByTimeAsync(1)
      }
      expect(log).toContain(call)
    }
    mockRooms({ join: () => new Promise<Response>(() => {}) })
    await writeAccount(signedIn())
    startPanel()
    await until('markPicked')
    await seedPairs({ handoffs: handoff('R', 2000) })
    await until('join:R')

    await vi.advanceTimersByTimeAsync(9_800)
    expect(log).not.toContain('setEntryResult:entry-error')
    await vi.advanceTimersByTimeAsync(300)

    await until('setEntryResult:entry-error')
    expect(closeRoom).not.toHaveBeenCalled()
  })

  it('입장 오류 화면의 「다시 시도」를 누르면 결과를 지운 뒤 join 1건을 더 보낸다 — #60', async () => {
    const user = userEvent.setup()
    const requests = await handOffR(problem(500, 'internal'))
    render(<PanelBody />)
    log.length = 0

    await user.click(
      buttonIn(await screen.findByRole('region', { name: '다시 시도' })),
    )

    await vi.waitFor(() => expect(requests.joins).toEqual(['R', 'R']))
    expect(log.slice(0, 1)).toEqual(['setEntryResult:null'])
  })

  it('200인데 viewerCount가 없으면 setSnapshot 없이 entry-error다 — #61', async () => {
    await handOffR(() =>
      HttpResponse.json({ roomId: 'R', title: '방 R', sync: null }),
    )

    expect(log.filter((call) => call.startsWith('setSnapshot'))).toEqual([])
    expect(log.slice(-1)).toEqual(['setEntryResult:entry-error'])
  })

  it('참여 목록이 503이면 entry-error이고 「다시 시도」로 다시 조회한다 — #62', async () => {
    await seedPairs({ byTab: paired('R') })
    const requests = mockRooms({ participations: problem(503, 'server-busy') })
    await writeAccount(signedIn())
    startPanel()
    await vi.waitFor(() => expect(log).toContain('setEntryResult:entry-error'))

    act(() => retryRoomPick())

    await vi.waitFor(() => expect(requests.participations).toBe(2))
  })

  it('입장 중 계정이 끊겨 AccountUnavailableError면 목록을 두고 결과를 쓰지 않는다 — #64', async () => {
    // 저장된 AT도 쿠키도 없다 — 입장의 토큰 받기가 로그아웃으로 판정한다.
    await fakeBrowser.storage.session.remove('auth')
    const requests = mockRooms()
    await writeAccount(signedIn())
    startPanel()
    await settle()

    await seedPairs({ handoffs: handoff('R', 2000) })
    await vi.waitFor(async () =>
      expect(
        (await fakeBrowser.storage.session.get('account')).account,
      ).toEqual(SIGNED_OUT),
    )
    await settle()

    expect(log).toContain('show:R')
    expect(requests.joins).toEqual([])
    expect(log.filter((call) => call.startsWith('remove'))).toEqual([])
    expect(
      log.filter((call) => call.startsWith('setEntryResult:entry')),
    ).toEqual([])
    expect(store().rooms.map((room) => room.roomId)).toEqual(['R'])
  })
})

describe('비회원', () => {
  const REJOIN = '웹에서 참여를 마치면 보던 방으로 이어져요'

  // 패널 시작(usePanelStartup)처럼 방 상태 모듈을 함께 띄운다 — 계정이 바뀌어 목록이 비면 방 상태 모듈이
  // 방을 떼며 짝을 지울 수 있어서, 짝 유지는 둘을 함께 띄워야 볼 수 있다. 걷기는 setup의 resetRoomRuntime.
  beforeEach(() => {
    startRoomModule(createFakeRealtime().connection)
  })

  it('비회원이면 회원처럼 참여 목록을 보고 이 탭의 짝 R에 빈 본문으로 들어간다', async () => {
    await seedPairs({ byTab: paired('R') })
    const requests = mockRooms({ participations: ['R'] })
    await writeAccount(guest())

    startPanel()

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(requests.participations).toBe(1)
    expect(requests.joins).toEqual(['R'])
    expect(requests.bodies).toEqual(['{}'])
  })

  it('비회원으로 넘겨받은 방은 참여 목록 없이 들어간다', async () => {
    const requests = mockRooms()
    startPanel()
    await settle()

    await seedPairs({ handoffs: handoff('R', 2000) })
    await writeAccount(guest())

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(requests.participations).toBe(0)
    expect(requests.joins).toEqual(['R'])
  })

  it.each([
    { name: '비회원 → 회원(웹 로그인)', from: guest(), to: signedIn() },
    { name: '회원 → 비회원(웹 로그아웃)', from: signedIn(), to: guest() },
  ])(
    '$name이고 새 신원의 참여 목록에 R이 없으면 짝을 두고 P00에서 다시 참여를 기다린다',
    async ({ from, to }) => {
      const requests = mockRooms({ participations: ['R'] })
      await watching('R', from, requests)
      const sendMessage = vi.spyOn(fakeBrowser.runtime, 'sendMessage')
      mockRooms({ participations: [] })

      await writeAccount(to)

      await vi.waitFor(() => expect(log).toContain('markPicked'))
      await settle()
      expect(store().rooms).toEqual([])
      expect(isWaitingRejoin()).toBe(true)
      expect(sendMessage).not.toHaveBeenCalledWith({
        type: 'room/forget',
        roomId: 'R',
      })
      expect((await readPairs()).byTab).toEqual(paired('R'))
    },
  )

  it('다시 참여를 기다리는 중 재발급이 잠깐 끊겼다(연결 실패) 같은 회원으로 돌아와도 짝을 잊지 않는다', async () => {
    await watching('R', guest())
    mockRooms({ participations: [] })
    await writeAccount(signedIn())
    await vi.waitFor(() => expect(isWaitingRejoin()).toBe(true))
    const sendMessage = vi.spyOn(fakeBrowser.runtime, 'sendMessage')
    log.length = 0

    await writeAccount(UNREACHABLE)
    await writeAccount(signedIn())

    await vi.waitFor(() => expect(log).toContain('markPicked'))
    await settle()
    expect(isWaitingRejoin()).toBe(true)
    expect(sendMessage).not.toHaveBeenCalledWith({
      type: 'room/forget',
      roomId: 'R',
    })
    expect((await readPairs()).byTab).toEqual(paired('R'))
  })

  it('같은 사람의 비회원 → 회원(웹 로그인)이면 소개 화면 대신 「로그인했어요」 대기 화면이고 마지막으로 본 방 제목을 따로 한 줄로 굵게 넣는다', async () => {
    await watching('R', guest())
    mockRooms({ participations: [] })

    await writeAccount(signedIn())
    await vi.waitFor(() =>
      expect(getRejoinWait()).toEqual({
        reason: 'login',
        roomId: 'R',
        title: '방 R',
        played: false,
      }),
    )
    render(<PanelBody />)

    const wait = await screen.findByRole('region', { name: '로그인했어요' })
    expect(
      within(wait).getByRole('heading', { name: '로그인했어요' }),
    ).toBeInTheDocument()
    // 제목은 따로 한 줄(굵게), 문장은 조사 없이 「이 방으로」.
    expect(wait).toHaveTextContent(
      '로그인했어요방 R열린 YRIS 탭에서 「참여하기」를 누르면 이 방으로 돌아와요',
    )
    expect(within(wait).getByText('방 R')).toHaveClass('font-bold')
    expect(
      within(wait).getByRole('button', { name: 'YRIS 탭으로 가기' }),
    ).toBeInTheDocument()
    // 처음 온 사람용 소개(1·2·3 단계 · 「YRIS에서 방 고르기」)는 없다.
    expect(screen.queryByText('애니, 같이 보면서 이야기해요')).toBeNull()
    expect(
      screen.queryByRole('button', { name: 'YRIS에서 방 고르기' }),
    ).toBeNull()
    expect(screen.queryByText(REJOIN)).toBeNull()
  })

  it('바뀌기 전에 이 탭에서 영상을 찾았으면 기다림에 그것을 남긴다(재생 화면을 떠나면 짝을 지우는 판정)', async () => {
    await watching('R', guest())
    mockRooms({ participations: [] })
    vi.mocked(hasPlayed).mockImplementationOnce((roomId) => roomId === 'R')

    await writeAccount(signedIn())

    await vi.waitFor(() =>
      expect(getRejoinWait()).toMatchObject({ roomId: 'R', played: true }),
    )
  })

  describe('참여 목록을 확인하는 동안', () => {
    /** 참여 목록 응답을 붙잡아 둔다 — 돌려준 함수를 부르면 `items`로 답한다. */
    function holdParticipations(items: string[]): () => void {
      let release: () => void = () => {}
      const gate = new Promise<void>((resolve) => (release = resolve))
      server.use(
        http.get('*/v1/participations', async () => {
          await gate
          return HttpResponse.json({
            items: items.map((roomId) => ({
              roomId,
              title: roomId,
              viewerCount: 1,
            })),
          })
        }),
      )
      return () => release()
    }

    /** 기다림의 이유가 바뀐 차례(같은 값이 이어지면 한 번). */
    function recordReasons(): (string | null | undefined)[] {
      const reasons: (string | null | undefined)[] = []
      const off = subscribeRejoinWait(() => {
        const reason = getRejoinWait()?.reason
        if (reasons.at(-1) !== reason) reasons.push(reason)
      })
      onTestFinished(off)
      return reasons
    }

    it('웹 로그인 직후 참여 목록 응답 전에는 소개 화면 대신 로딩이고, 응답 뒤 대기 화면이 된다', async () => {
      await watching('R', guest())
      const release = holdParticipations([])

      await writeAccount(signedIn())
      render(<IntroSlot />)

      // 바뀌는 순간 기다림이 걸린다 — 이유는 아직 없다(확인 중).
      expect(getRejoinWait()).toEqual({
        reason: null,
        roomId: 'R',
        title: '방 R',
        played: false,
      })
      expect(screen.getByText('불러오는 중')).toBeInTheDocument()
      expect(screen.queryByText('애니, 같이 보면서 이야기해요')).toBeNull()
      expect(
        screen.queryByRole('button', { name: 'YRIS에서 방 고르기' }),
      ).toBeNull()

      release()

      expect(
        await screen.findByRole('region', { name: '로그인했어요' }),
      ).toBeInTheDocument()
      expect(getRejoinWait()?.reason).toBe('login')
    })

    it('새 회원도 R의 참여자면 대기 화면 없이(확인 중 → 걷힘) R로 돌아간다', async () => {
      await watching('R', guest())
      const release = holdParticipations(['R'])
      const reasons = recordReasons()

      await writeAccount(signedIn())
      release()

      await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
      expect(reasons).toEqual([null, undefined])
      expect(getRejoinWait()).toBeNull()
    })

    it.each([
      {
        name: '웹 로그인',
        from: guest(),
        to: signedIn(),
        reason: 'login',
      },
      {
        name: '웹 로그아웃',
        from: signedIn(),
        to: guest(),
        reason: 'logout',
      },
    ])(
      '$name 뒤 확인 중에 계정이 잠깐 연결 실패로 흔들려도 제목을 잇고 이유는 고르는 때의 계정이다',
      async ({ from, to, reason }) => {
        await watching('R', from)
        const release = holdParticipations([])

        await writeAccount(to)
        await writeAccount(UNREACHABLE)
        await writeAccount(to)
        release()

        await vi.waitFor(() =>
          expect(getRejoinWait()).toEqual({
            reason,
            roomId: 'R',
            title: '방 R',
            played: false,
          }),
        )
        expect((await readPairs()).byTab).toEqual(paired('R'))
      },
    )
  })

  it('회원 → 비회원(웹 로그아웃)이면 대기 화면이 아니라 소개 화면에 안내 한 줄을 더한다', async () => {
    await watching('R', signedIn())
    mockRooms({ participations: [] })

    await writeAccount(guest())
    await vi.waitFor(() =>
      expect(getRejoinWait()).toMatchObject({ reason: 'logout', roomId: 'R' }),
    )
    render(<PanelBody />)

    expect(await screen.findByText(REJOIN)).toHaveAttribute('role', 'status')
    expect(screen.getByText('애니, 같이 보면서 이야기해요')).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: '로그인했어요' })).toBeNull()
  })

  it('회원 A → 회원 B는 대기 화면이 아니다', async () => {
    await watching('R', signedIn('A'))
    mockRooms({ participations: [] })

    await writeAccount(signedIn('B'))
    await vi.waitFor(async () => expect((await readPairs()).byTab).toEqual({}))
    render(<PanelBody />)

    expect(
      await screen.findByText('애니, 같이 보면서 이야기해요'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: '로그인했어요' })).toBeNull()
  })

  it('보통 P00(짝 없음)에는 안내 한 줄이 없다', async () => {
    mockRooms({ participations: [] })
    await writeAccount(guest())
    startPanel()
    render(<PanelBody />)

    expect(
      await screen.findByText('애니, 같이 보면서 이야기해요'),
    ).toBeInTheDocument()
    expect(screen.queryByText(REJOIN)).toBeNull()
  })

  it('다시 참여를 기다리다 웹에서 다시 참여해 R을 넘겨받으면 같은 탭에서 R에 들어가고 안내를 걷는다', async () => {
    await watching('R', guest())
    const requests = mockRooms({ participations: [] })
    await writeAccount(signedIn())
    await vi.waitFor(() => expect(isWaitingRejoin()).toBe(true))

    await seedPairs({ handoffs: handoff('R', 5000) })

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(requests.joins).toEqual(['R'])
    expect(getRejoinWait()).toBeNull()
  })

  it('대기 화면에서 웹이 클릭 없이(활성화 없음) R을 넘기면 새 탭 없이 이 탭의 패널이 R로 돌아간다', async () => {
    await watching('R', guest())
    const requests = mockRooms({ participations: [] })
    await writeAccount(signedIn())
    await vi.waitFor(() =>
      expect(getRejoinWait()).toMatchObject({ reason: 'login' }),
    )
    // 방 화면(P01)은 실시간 연결이 필요해 P00 자리만 그린다 — 대기 화면이 걷히는지 본다.
    render(<IntroSlot />)
    await screen.findByRole('region', { name: '로그인했어요' })
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const tabsBefore = chrome.allTabs().map((tab) => tab.id)

    // 공개방 자동 참여 — 웹이 로그인에서 돌아와 스스로 보낸 open-room이라 처리기 밖(활성화 없음)이다.
    await roomPairs.handOff({ roomId: 'R', ottUrl: EPISODE_URL, windowId: 1 })

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(requests.joins).toEqual(['R'])
    expect(getRejoinWait()).toBeNull()
    expect(screen.queryByRole('region', { name: '로그인했어요' })).toBeNull()
    // 예비 탭은 닫히고 짝 탭 7이 그대로 R의 탭이다. 패널 열기는 거절돼 경고만 남는다.
    expect(chrome.allTabs().map((tab) => tab.id)).toEqual(tabsBefore)
    expect((await readPairs()).byTab).toEqual(paired('R'))
    expect(chrome.activeTab(1)).toBe(PANEL_TAB)
    expect(warn).toHaveBeenCalledWith(
      '[yris] 패널을 열지 못했다',
      expect.anything(),
    )
  })

  describe('「로그인」으로 연 웹 탭 닫기', () => {
    /**
     * 비회원으로 R을 보다가 띠의 「로그인」으로 웹 로그인 탭을 열고 웹에서 로그인해 대기 화면이 됐다. 새 회원은
     * 아직 R의 참여자가 아니다. 그 로그인 탭 번호를 돌려준다.
     */
    async function loginFromBand(join?: Parameters<typeof mockRooms>[0]) {
      await watching('R', guest())
      const before = new Set(chrome.allTabs().map((tab) => tab.id))
      openWebRoomLogin('R')
      await settle()
      const loginTabId = chrome
        .allTabs()
        .map((tab) => tab.id)
        .find((id) => !before.has(id))
      if (loginTabId === undefined) throw new Error('로그인 탭이 없다')
      mockRooms({ participations: [], ...join })
      await writeAccount(signedIn())
      await vi.waitFor(() =>
        expect(getRejoinWait()).toMatchObject({ reason: 'login' }),
      )
      return loginTabId
    }

    function handOffFrom(fromTabId: number) {
      return roomPairs.handOff({
        roomId: 'R',
        ottUrl: EPISODE_URL,
        windowId: 1,
        fromTabId,
      })
    }

    it('그 탭에서 온 넘김으로 R에 들어가면 패널이 들어간 뒤 그 탭만 닫고 넷플릭스 탭을 앞에 둔다', async () => {
      const loginTabId = await loginFromBand()
      // 확장이 열지 않은 웹 탭 — 어떤 경우에도 닫지 않는다.
      chrome.addTab(5, { windowId: 1 })
      // 그 탭을 닫는 순간 패널이 이미 방에 들어가 있었는지 본다(넘김의 예비 탭 닫기와 가린다).
      const close = chrome.tabsRemove.getMockImplementation()
      let snapshotAtClose: unknown = 'not-closed'
      chrome.tabsRemove.mockImplementation(async (tabId: number) => {
        if (tabId === loginTabId)
          snapshotAtClose = store().rooms[0]?.snapshot ?? null
        return close?.(tabId)
      })

      await handOffFrom(loginTabId)

      await vi.waitFor(() => expect(chrome.tab(loginTabId)).toBeUndefined())
      expect(snapshotAtClose).toMatchObject({ roomId: 'R' })
      expect(chrome.allTabs().map((tab) => tab.id)).toEqual([PANEL_TAB, 5])
      expect(chrome.activeTab(1)).toBe(PANEL_TAB)
    })

    it('입장이 실패하면(안내를 봐야 한다) 그 탭을 닫지 않는다', async () => {
      const loginTabId = await loginFromBand({
        join: problem(500, 'internal'),
      })

      await handOffFrom(loginTabId)

      await vi.waitFor(() =>
        expect(log).toContain('setEntryResult:entry-error'),
      )
      await settle()
      expect(chrome.tab(loginTabId)).toBeDefined()
    })

    it('다른 탭에서 온 넘김이면 그 탭을 닫지 않는다', async () => {
      const loginTabId = await loginFromBand()
      chrome.addTab(5, { windowId: 1 })

      await handOffFrom(5)

      await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
      await settle()
      expect(chrome.tab(loginTabId)).toBeDefined()
      expect(chrome.tab(5)).toBeDefined()
    })

    it('사용자가 그 탭을 이미 닫았으면 아무 일도 하지 않는다', async () => {
      const loginTabId = await loginFromBand()
      await chrome.tabsRemove(loginTabId)

      await handOffFrom(loginTabId)

      await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
      await settle()
      expect(chrome.allTabs().map((tab) => tab.id)).toEqual([PANEL_TAB])
      expect(chrome.activeTab(1)).toBe(PANEL_TAB)
    })
  })

  it('비회원 → 회원이고 회원도 R의 참여자면 그대로 R에 다시 들어간다', async () => {
    await watching('R', guest())

    await writeAccount(signedIn())

    await vi.waitFor(() => expect(log).toContain('setSnapshot:R'))
    expect(getRejoinWait()).toBeNull()
  })

  it('회원 A → 비회원 → 회원 B면 회원 번호가 바뀌어 B의 참여 목록에 없는 R의 짝을 잊고 안내도 없다', async () => {
    await watching('R', signedIn('A'))
    mockRooms({ participations: [] })
    await writeAccount(guest())
    await vi.waitFor(() => expect(isWaitingRejoin()).toBe(true))
    expect((await readPairs()).byTab).toEqual(paired('R'))

    await writeAccount(signedIn('B'))

    await vi.waitFor(async () => expect((await readPairs()).byTab).toEqual({}))
    await settle()
    expect(getRejoinWait()).toBeNull()
  })

  it('회원 A → 회원 B는 지금처럼 참여 목록에 없는 R을 짝에서 잊는다', async () => {
    await watching('R', signedIn('A'))
    mockRooms({ participations: [] })
    const sendMessage = vi.spyOn(fakeBrowser.runtime, 'sendMessage')

    await writeAccount(signedIn('B'))

    await vi.waitFor(() =>
      expect(sendMessage).toHaveBeenCalledWith({
        type: 'room/forget',
        roomId: 'R',
      }),
    )
    expect(getRejoinWait()).toBeNull()
  })
})

/** 영역 안의 버튼 하나. */
function buttonIn(region: HTMLElement): HTMLElement {
  const button = region.querySelector('button')
  if (!button) throw new Error('버튼이 없다')
  return button
}
