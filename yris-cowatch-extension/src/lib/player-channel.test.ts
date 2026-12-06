import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { z } from 'zod'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { playerChannel, startPlayerChannel } from '@/lib/player-channel'
import { onPanelConnect, type TabChannel } from '@/lib/tab-channel'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  closeTab,
  flushMicrotasks,
  inTab,
  navigateTab,
  openTab,
  reloadTab,
} from '@/test/fake-chrome'

type Message = { type: string }
const anyMessage = z.looseObject({ type: z.string() })
const store = () => useOpenRoomsStore.getState()

/** 백그라운드의 `room/tab`·`room/open-tab` 처리기(ext-handoff 몫)를 흉내 낸다. */
const pairs = new Map<string, number | null>()
const openTabRequests: unknown[] = []

/** 탭 스크립트 — 이어진 통로와 받은 메시지를 모은다. */
interface FakeTabScript {
  channels: TabChannel<Message, Message>[]
  received: Message[]
  disconnects: number
}

function startTabScript(tabId: number, script?: FakeTabScript): FakeTabScript {
  const state = script ?? { channels: [], received: [], disconnects: 0 }
  inTab(tabId, () =>
    onPanelConnect<Message, Message>(anyMessage, (channel) => {
      state.channels.push(channel)
      channel.onMessage((message) => state.received.push(message))
      channel.onDisconnect(() => state.disconnects++)
    }),
  )
  return state
}

function pairTab(roomId: string, tabId: number | null, withScript = true) {
  pairs.set(roomId, tabId)
  if (tabId === null) return undefined
  openTab(tabId)
  return withScript ? startTabScript(tabId) : undefined
}

let stop: () => void

beforeEach(() => {
  pairs.clear()
  openTabRequests.length = 0
  fakeBrowser.runtime.onMessage.addListener(
    (message: { type?: string; roomId?: string }, _sender, sendResponse) => {
      if (message.type === 'room/tab') {
        const tabId = pairs.get(message.roomId ?? '') ?? null
        sendResponse(tabId === null ? null : { tabId })
        return true
      }
      if (message.type === 'room/open-tab') openTabRequests.push(message)
      return undefined
    },
  )
  stop = startPlayerChannel()
})

afterEach(() => stop())

async function connected(script: FakeTabScript | undefined, count = 1) {
  await vi.waitFor(() => expect(script?.channels).toHaveLength(count))
  await flushMicrotasks()
}

describe('playerChannel', () => {
  it('연 방 [A, B]가 탭 7·9에 하나씩 이어지고 A에 보낸 명령은 탭 7만 받는다 — #83', async () => {
    const tab7 = pairTab('A', 7)
    const tab9 = pairTab('B', 9)
    store().show('B')
    store().show('A')
    await connected(tab7)
    await connected(tab9)

    playerChannel.send('A', { type: 'player/play' })
    await flushMicrotasks()

    expect(tab7?.received).toEqual([{ type: 'player/play' }])
    expect(tab9?.received).toEqual([])
  })

  it.each([
    ['tab-closed', (tabId: number) => closeTab(tabId)],
    ['left-ott', (tabId: number) => navigateTab(tabId, 'https://example.com/')],
  ])(
    'A 통로가 %s로 끊기면 A onMessage에 player/lost 1회, B는 0회 — #84',
    async (_reason, cut) => {
      const tab7 = pairTab('A', 7)
      const tab9 = pairTab('B', 9)
      store().show('B')
      store().show('A')
      await connected(tab7)
      await connected(tab9)
      const onA = vi.fn()
      const onB = vi.fn()
      playerChannel.onMessage('A', onA)
      playerChannel.onMessage('B', onB)

      cut(7)

      await vi.waitFor(() =>
        expect(onA).toHaveBeenCalledWith({ type: 'player/lost' }),
      )
      await flushMicrotasks()
      expect(onA).toHaveBeenCalledTimes(1)
      expect(onB).not.toHaveBeenCalled()
    },
  )

  it('A 탭에 받는 스크립트가 없으면(no-receiver) A onMessage에 player/lost 1회 — #84', async () => {
    pairTab('A', 7, false)
    const onA = vi.fn()
    playerChannel.onMessage('A', onA)

    store().show('A')

    await vi.waitFor(() =>
      expect(onA).toHaveBeenCalledWith({ type: 'player/lost' }),
    )
    await flushMicrotasks()
    expect(onA).toHaveBeenCalledTimes(1)
  })

  it('A 탭을 새로 읽으면 player/lost 없이 읽기 뒤 다시 잇는다 — #85', async () => {
    const tab7 = pairTab('A', 7)
    store().show('A')
    await connected(tab7)
    const onA = vi.fn()
    playerChannel.onMessage('A', onA)

    reloadTab(7, () => startTabScript(7, tab7))

    await connected(tab7, 2)
    expect(onA).not.toHaveBeenCalled()
  })

  it('짝 탭이 없으면 player/lost 1회, 뒤이어 rooms.byTab에 탭 11이 생기면 그 탭과 잇는다 — #86', async () => {
    pairTab('A', null)
    const onA = vi.fn()
    playerChannel.onMessage('A', onA)
    store().show('A')
    await vi.waitFor(() =>
      expect(onA).toHaveBeenCalledWith({ type: 'player/lost' }),
    )

    const tab11 = pairTab('A', 11)
    await fakeBrowser.storage.session.set({ 'rooms.byTab': { 11: 'A' } })

    await connected(tab11)
    expect(onA).toHaveBeenCalledTimes(1)
  })

  it('탭이 player/ready 뒤 player/state를 보내면 onReady 1회·onMessage는 상태 1회만 — #87', async () => {
    const tab7 = pairTab('A', 7)
    store().show('A')
    const onReady = vi.fn()
    const onMessage = vi.fn()
    playerChannel.onReady('A', onReady)
    playerChannel.onMessage('A', onMessage)
    await connected(tab7)

    tab7?.channels[0]?.send({ type: 'player/ready' })
    tab7?.channels[0]?.send({ type: 'player/state' })
    await flushMicrotasks()

    expect(onReady).toHaveBeenCalledTimes(1)
    expect(onMessage.mock.calls).toEqual([[{ type: 'player/state' }]])
  })

  it('짝 탭이 없는 방에 보내면 버리고 예외가 없다 — #88', async () => {
    pairTab('A', null)
    store().show('A')
    await flushMicrotasks()

    expect(() => playerChannel.send('A', { type: 'player/play' })).not.toThrow()
    expect(() =>
      playerChannel.send('unknown', { type: 'player/play' }),
    ).not.toThrow()
  })

  it('openTab(A, 회차 주소)는 room/open-tab을 1회 보낸다 — #89', async () => {
    const url = 'https://www.netflix.com/watch/81726716'

    playerChannel.openTab('A', url)
    await flushMicrotasks()

    expect(openTabRequests).toEqual([
      { type: 'room/open-tab', roomId: 'A', url },
    ])
  })

  it('강퇴 표시 뒤에도 통로를 두고, 목록에서 빠지면 닫고 구독을 지운다 — #90', async () => {
    const tab7 = pairTab('A', 7)
    store().show('A')
    await connected(tab7)
    const onA = vi.fn()
    playerChannel.onMessage('A', onA)

    store().markClosed('A', 'kicked')
    await flushMicrotasks()
    expect(tab7?.disconnects).toBe(0)

    store().remove('A')
    await vi.waitFor(() => expect(tab7?.disconnects).toBe(1))

    // 같은 방이 다시 들어와도 지운 구독자는 부르지 않는다.
    pairTab('A', null)
    store().show('A')
    await flushMicrotasks()
    expect(onA).not.toHaveBeenCalled()
  })

  it('여섯째 방으로 밀려난 방 1의 통로는 remove 없이 닫힌다 — #73', async () => {
    const tab1 = pairTab('1', 1)
    store().show('1')
    await connected(tab1)

    for (const id of ['2', '3', '4', '5', '6']) {
      pairTab(id, null)
      store().show(id)
    }

    await vi.waitFor(() => expect(tab1?.disconnects).toBe(1))
    expect(store().rooms.map((room) => room.roomId)).not.toContain('1')
  })

  it('못 찾음이 나간 뒤 구독하면 그 구독자만 player/lost를 1회 받고, 이미 받던 구독자는 다시 받지 않는다 — #93', async () => {
    pairTab('A', null)
    const early = vi.fn()
    playerChannel.onMessage('A', early)
    store().show('A')
    await vi.waitFor(() =>
      expect(early).toHaveBeenCalledWith({ type: 'player/lost' }),
    )

    const late = vi.fn()
    playerChannel.onMessage('A', late)
    await flushMicrotasks()

    expect(late.mock.calls).toEqual([[{ type: 'player/lost' }]])
    expect(early).toHaveBeenCalledTimes(1)
  })

  it('찾음(이어짐) 상태에서 구독하면 player/lost를 받지 않는다 — #94', async () => {
    const tab7 = pairTab('A', 7)
    store().show('A')
    await connected(tab7)

    const late = vi.fn()
    playerChannel.onMessage('A', late)
    await flushMicrotasks()

    expect(late).not.toHaveBeenCalled()
  })

  it('이어진 탭이 player/lost를 보낸 뒤 구독하면 1회 받고, ready·state 뒤 구독하면 받지 않는다 — #95', async () => {
    const tab7 = pairTab('A', 7)
    store().show('A')
    await connected(tab7)
    const tab = tab7?.channels[0]

    // 넷플릭스 홈 화면 — 탭은 이어져 있지만 영상이 없다.
    tab?.send({ type: 'player/ready' })
    tab?.send({ type: 'player/lost' })
    await flushMicrotasks()
    const lateAfterLost = vi.fn()
    playerChannel.onMessage('A', lateAfterLost)
    await flushMicrotasks()
    expect(lateAfterLost.mock.calls).toEqual([[{ type: 'player/lost' }]])

    tab?.send({ type: 'player/state' })
    await flushMicrotasks()
    const lateAfterState = vi.fn()
    playerChannel.onMessage('A', lateAfterState)
    await flushMicrotasks()
    expect(lateAfterState).not.toHaveBeenCalled()

    tab?.send({ type: 'player/lost' })
    tab?.send({ type: 'player/ready' })
    await flushMicrotasks()
    const lateAfterReady = vi.fn()
    playerChannel.onMessage('A', lateAfterReady)
    await flushMicrotasks()
    expect(lateAfterReady).not.toHaveBeenCalled()
  })

  it('탭이 player/lost를 보낸 뒤 통로가 끊겨도 기존 구독자는 lost를 한 번만 받는다 — #96', async () => {
    const tab7 = pairTab('A', 7)
    store().show('A')
    await connected(tab7)
    const onA = vi.fn()
    playerChannel.onMessage('A', onA)

    tab7?.channels[0]?.send({ type: 'player/lost' })
    await flushMicrotasks()
    closeTab(7)
    // 패널 쪽 끊김 처리(탭 확인 → tab-closed)가 끝날 때까지 기다린다.
    await new Promise((resolve) => setTimeout(resolve, 20))

    expect(onA.mock.calls).toEqual([[{ type: 'player/lost' }]])
  })
  it('짝 탭 없음으로 못 찾음이 된 방이 새 탭과 이어지기만 하면 늦은 구독자는 player/lost 1회, 탭이 player/ready를 보낸 뒤 구독하면 0회 — #97', async () => {
    pairTab('A', null)
    const early = vi.fn()
    playerChannel.onMessage('A', early)
    store().show('A')
    await vi.waitFor(() =>
      expect(early).toHaveBeenCalledWith({ type: 'player/lost' }),
    )

    // 탭 11과 통로만 다시 이어진다 — 탭은 아직 아무것도 보내지 않았다.
    const tab11 = pairTab('A', 11)
    await fakeBrowser.storage.session.set({ 'rooms.byTab': { 11: 'A' } })
    await connected(tab11)

    const late = vi.fn()
    playerChannel.onMessage('A', late)
    await flushMicrotasks()
    expect(late.mock.calls).toEqual([[{ type: 'player/lost' }]])

    tab11?.channels[0]?.send({ type: 'player/ready' })
    await flushMicrotasks()
    const afterReady = vi.fn()
    playerChannel.onMessage('A', afterReady)
    await flushMicrotasks()

    expect(afterReady).not.toHaveBeenCalled()
    expect(early).toHaveBeenCalledTimes(1)
    expect(late).toHaveBeenCalledTimes(1)
  })
})
