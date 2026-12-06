import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { z } from 'zod'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { playerChannel, startPlayerChannel } from '@/lib/player-channel'
import { onPanelConnect, type TabChannel } from '@/lib/tab-channel'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { flushMicrotasks, inTab, openTab, reloadTab } from '@/test/fake-chrome'
import { createSyncEngine } from '@/sync/engine/sync-engine'
import { receiveTabMessage } from '@/sync/engine/receive'
import type { Cmd } from '@/sync/engine/types'
import {
  causes,
  facts,
  locks,
  report,
  reports,
  snapshot,
  state,
} from '@/sync/engine/test-fixtures'

// 확정 전제(FDH-270 6c17a37·d25813f): 골격은 방마다 못 찾음을 기억한다 — 통로가 끊기거나 짝 탭이
// 없을 때, 그리고 이어진 탭이 직접 player/lost를 보낼 때 켜고, 탭의 player/ready·player/state로만
// 푼다(다시 이어지기만 해서는 풀지 않음). 늦게 구독해도 못 찾음이면 그 구독자에게만 player/lost 1회.
// 골격 통로를 그대로 쓰고, 엔진을 만든 뒤 같은 동기 흐름에서 구독하는 결선 순서를 흉내 낸다.

type Message = { type: string }
const anyMessage = z.looseObject({ type: z.string() })
const store = () => useOpenRoomsStore.getState()

/** 백그라운드 `room/tab` 처리기(ext-handoff 몫)가 답할 방 A의 짝 탭. 없으면 null. */
let pairedTab: number | null = null
/** 결선이 엔진에 넘기는 단조 시각. */
let clock = 0
let stop: () => void

beforeEach(() => {
  pairedTab = null
  clock = 0
  fakeBrowser.runtime.onMessage.addListener(
    (message: { type?: string }, _sender, sendResponse) => {
      if (message.type !== 'room/tab') return undefined
      sendResponse(pairedTab === null ? null : { tabId: pairedTab })
      return true
    },
  )
  stop = startPlayerChannel()
})

afterEach(() => stop())

/** 방 A를 못 찾음 상태로 만든다 — 먼저 붙은 구독자가 player/lost를 받을 때까지. */
async function roomLost(): Promise<void> {
  const early = vi.fn()
  playerChannel.onMessage('A', early)
  store().show('A')
  await vi.waitFor(() =>
    expect(early).toHaveBeenCalledWith({ type: 'player/lost' }),
  )
}

/** 넷플릭스 탭 스크립트(ext-player 몫) — 패널과 이어진 통로를 모은다. */
function startTabScript(
  tabId: number,
  channels: TabChannel<Message, Message>[] = [],
): TabChannel<Message, Message>[] {
  inTab(tabId, () =>
    onPanelConnect<Message, Message>(anyMessage, (channel) => {
      channels.push(channel)
    }),
  )
  return channels
}

/** 방 A를 탭 7과 짝짓고 통로가 이어질 때까지 기다린다. 탭 쪽 통로 목록을 준다. */
async function roomOnTab7(): Promise<TabChannel<Message, Message>[]> {
  pairedTab = 7
  openTab(7)
  const channels = startTabScript(7)
  store().show('A')
  await vi.waitFor(() => expect(channels).toHaveLength(1))
  await flushMicrotasks()
  return channels
}

/** 탭 쪽 통로로 보내고 패널이 받을 때까지 기다린다. */
async function tabSends(
  channel: TabChannel<Message, Message> | undefined,
  ...messages: Message[]
): Promise<void> {
  for (const message of messages) channel?.send(message)
  await flushMicrotasks()
}

/** 결선 순서 — 엔진을 먼저 만들고 같은 동기 흐름에서 그 방 탭 메시지·탭 준비를 구독한다. */
function wireEngine(host: boolean) {
  const cmds: Cmd[] = []
  const created = createSyncEngine({
    facts: facts({ amHost: host }),
    current: true,
    now: clock,
  })
  cmds.push(...created.cmds)
  const offMessage = playerChannel.onMessage('A', (message) => {
    cmds.push(...receiveTabMessage(created.engine, message, clock))
  })
  const offReady = playerChannel.onReady('A', () => {
    cmds.push(...created.engine.onPlayer({ type: 'ready' }, clock))
  })
  created.engine.onSnapshot(snapshot(state()), clock)
  return {
    engine: created.engine,
    cmds,
    off: () => {
      offMessage()
      offReady()
    },
  }
}

const READY: Message = { type: 'player/ready' }
const LOST: Message = { type: 'player/lost' }

describe('playerChannel', () => {
  it('못 찾음이 된 뒤 만든 엔진도 구독 직후 마이크로태스크로 lost 1회를 받아 10,000ms를 기다리지 않고 none이 된다 — 늦은 구독', async () => {
    await roomLost()

    const { engine } = wireEngine(false)
    const beforeMicrotask = engine.view(0).me.video
    await flushMicrotasks()

    expect(beforeMicrotask).toBe('finding')
    expect(engine.view(0).me.video).toBe('none')
  })

  it('방장 엔진은 그 lost 1회로 곧바로 none·첫 보고 맞춤 중이고 보고하지 않는다 — 늦은 구독', async () => {
    await roomLost()

    const { engine, cmds } = wireEngine(true)
    await flushMicrotasks()

    expect(engine.view(0).me.video).toBe('none')
    expect(engine.view(0).host?.phase).toBe('aligning')
    expect(reports([...cmds, ...engine.tick(10_000)])).toStrictEqual([])
  })

  it('구독을 마이크로태스크 전에 풀면 lost가 오지 않아 엔진은 finding으로 남는다 — 늦은 구독', async () => {
    await roomLost()

    const { engine, off } = wireEngine(false)
    off()
    await flushMicrotasks()

    expect(engine.view(0).me.video).toBe('finding')
  })

  it('이어진 탭이 넷플릭스 홈이라 lost를 보낸 뒤 만든 방장 엔진도 lost 1회로 곧바로 none·보고 없음 — 탭이 보낸 lost', async () => {
    const [tab] = await roomOnTab7()
    await tabSends(tab, READY, LOST)

    const { engine, cmds } = wireEngine(true)
    await flushMicrotasks()

    expect(engine.view(0).me.video).toBe('none')
    expect(engine.view(0).host?.phase).toBe('aligning')
    expect(reports(cmds)).toStrictEqual([])
  })

  it('그 탭이 player/ready를 보내면 엔진도 못 찾음을 풀어 finding·잠금 끔 다시 보냄, 이어 기준 위치 player/state면 match·newhost — 탭이 보낸 lost', async () => {
    const [tab] = await roomOnTab7()
    await tabSends(tab, READY, LOST)
    const { engine, cmds } = wireEngine(true)
    await flushMicrotasks()
    cmds.length = 0

    clock = 1_000
    await tabSends(tab, READY)
    const afterReady = engine.view(1_000).me.video
    const readyCmds = [...cmds]
    await tabSends(tab, report(724_000))

    expect(afterReady).toBe('finding')
    expect(locks(readyCmds)).toStrictEqual([false])
    expect(engine.view(1_000).me.video).toBe('match')
    expect(causes(cmds)).toStrictEqual(['newhost'])
  })

  it('탭이 보낸 lost 뒤 통로가 다시 이어지기만 해서는 엔진도 골격도 못 찾음을 풀지 않고, 새 탭의 ready로 푼다 — 탭이 보낸 lost', async () => {
    const channels = await roomOnTab7()
    const { engine } = wireEngine(true)
    await tabSends(channels[0], READY, report(724_000))
    clock = 1_000
    await tabSends(channels[0], LOST)

    reloadTab(7, () => startTabScript(7, channels))
    await vi.waitFor(() => expect(channels).toHaveLength(2))
    await flushMicrotasks()
    const afterRelink = engine.view(1_000).me.video
    const late = vi.fn()
    playerChannel.onMessage('A', late)
    await flushMicrotasks()

    clock = 1_500
    await tabSends(channels[1], READY)

    expect(afterRelink).toBe('none')
    expect(late.mock.calls).toEqual([[{ type: 'player/lost' }]])
    expect(engine.view(1_500).me.video).toBe('finding')
  })

  it('보고 중 방장 탭이 lost를 거듭 보내면 보고를 멈추고(tick 포함) 그동안 SEND 0 — 탭이 보낸 lost', async () => {
    const [tab] = await roomOnTab7()
    const { engine, cmds } = wireEngine(true)
    await tabSends(tab, READY, report(724_000))
    for (const at of [1_000, 1_500, 2_000]) {
      clock = at
      await tabSends(tab, LOST)
    }

    const later = [...engine.tick(5_000), ...engine.tick(10_000)]

    expect(causes(cmds)).toStrictEqual(['newhost'])
    expect(reports(later)).toStrictEqual([])
    expect(engine.view(10_000).host?.phase).toBe('aligning')
  })
})
