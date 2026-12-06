import { describe, expect, it, vi } from 'vitest'
import { z } from 'zod'
import { connectTab, onPanelConnect, type TabChannel } from '@/lib/tab-channel'
import {
  closeTab,
  connectForeignPort,
  flushMicrotasks,
  inTab,
  navigateTab,
  openTab,
  reloadTab,
} from '@/test/fake-chrome'

const messageSchema = z.strictObject({ type: z.string(), n: z.number() })
type Message = z.infer<typeof messageSchema>
type Channel = TabChannel<Message, Message>

/** 그 탭의 탭 스크립트를 띄운다 — 이어지는 통로를 모은다. */
function startTabScript(tabId: number): Channel[] {
  const channels: Channel[] = []
  inTab(tabId, () =>
    onPanelConnect<Message, Message>(messageSchema, (channel) =>
      channels.push(channel),
    ),
  )
  return channels
}

function watch(channel: Channel) {
  const connects = vi.fn()
  const disconnects = vi.fn()
  const messages = vi.fn()
  channel.onConnect(connects)
  channel.onDisconnect(disconnects)
  channel.onMessage(messages)
  return { connects, disconnects, messages }
}

describe('connectTab · onPanelConnect', () => {
  it('탭 쪽과 패널 쪽이 이어지면 양쪽 메시지가 오가고 onConnect가 1회 불린다 — #57', async () => {
    openTab(7)
    const tabChannels = startTabScript(7)
    const tabMessages = vi.fn()

    const panel = connectTab<Message, Message>(7, messageSchema)
    const seen = watch(panel)
    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalledTimes(1))
    tabChannels[0]?.onMessage(tabMessages)

    panel.send({ type: 'player/play', n: 1 })
    tabChannels[0]?.send({ type: 'player/state', n: 2 })
    await flushMicrotasks()

    expect(tabMessages).toHaveBeenCalledWith({ type: 'player/play', n: 1 })
    expect(seen.messages).toHaveBeenCalledWith({ type: 'player/state', n: 2 })
    expect(seen.connects).toHaveBeenCalledTimes(1)
  })

  it('스키마에 맞지 않는 메시지는 버리고 onMessage를 부르지 않으며 기록만 남긴다 — #58', async () => {
    openTab(7)
    const tabChannels = startTabScript(7)
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const panel = connectTab<Message, Message>(7, messageSchema)
    const seen = watch(panel)
    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalled())

    tabChannels[0]?.send({ type: 'player/state', n: 'x' } as unknown as Message)
    await flushMicrotasks()

    expect(seen.messages).not.toHaveBeenCalled()
    expect(warn).toHaveBeenCalled()
  })

  it('받는 스크립트가 없는 탭이면 no-receiver, 그 탭을 새로 읽고 나면 다시 이어 onConnect — #59', async () => {
    openTab(7)
    const panel = connectTab<Message, Message>(7, messageSchema)
    const seen = watch(panel)
    await vi.waitFor(() =>
      expect(seen.disconnects).toHaveBeenCalledWith('no-receiver'),
    )

    reloadTab(7, () => startTabScript(7))

    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalledTimes(1))
  })

  it('탭이 닫히면 tab-closed이고 다시 잇지 않는다 — #60', async () => {
    openTab(7)
    startTabScript(7)
    const panel = connectTab<Message, Message>(7, messageSchema)
    const seen = watch(panel)
    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalled())

    closeTab(7)

    await vi.waitFor(() =>
      expect(seen.disconnects).toHaveBeenCalledWith('tab-closed'),
    )
    openTab(7)
    reloadTab(7, () => startTabScript(7))
    await flushMicrotasks()
    expect(seen.disconnects).toHaveBeenCalledTimes(1)
    expect(seen.connects).toHaveBeenCalledTimes(1)
  })

  it('같은 넷플릭스 주소를 새로 읽으면 disconnected 뒤 다시 잇고 onConnect — #61', async () => {
    openTab(7)
    startTabScript(7)
    const panel = connectTab<Message, Message>(7, messageSchema)
    const seen = watch(panel)
    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalledTimes(1))

    reloadTab(7, () => startTabScript(7))

    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalledTimes(2))
    expect(seen.disconnects.mock.calls).toEqual([['disconnected']])
  })

  it('다른 사이트로 가면 left-ott, 넷플릭스로 돌아오면 다시 잇고 onConnect — #62', async () => {
    openTab(7)
    startTabScript(7)
    const panel = connectTab<Message, Message>(7, messageSchema)
    const seen = watch(panel)
    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalledTimes(1))

    navigateTab(7, 'https://example.com/')
    await vi.waitFor(() =>
      expect(seen.disconnects).toHaveBeenCalledWith('left-ott'),
    )

    navigateTab(7, 'https://www.netflix.com/watch/81726716', () =>
      startTabScript(7),
    )
    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalledTimes(2))
    expect(seen.disconnects).toHaveBeenCalledTimes(1)
  })

  it('TVING 탭이 다른 사이트로 가면 left-ott, TVING 재생 화면으로 돌아오면 다시 잇고 onConnect — FDH-409 #22', async () => {
    openTab(7, 'https://www.tving.com/player/E003278306')
    startTabScript(7)
    const panel = connectTab<Message, Message>(7, messageSchema)
    const seen = watch(panel)
    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalledTimes(1))

    navigateTab(7, 'https://example.com/')
    await vi.waitFor(() =>
      expect(seen.disconnects).toHaveBeenCalledWith('left-ott'),
    )

    navigateTab(7, 'https://www.tving.com/player/E003278306', () =>
      startTabScript(7),
    )
    await vi.waitFor(() => expect(seen.connects).toHaveBeenCalledTimes(2))
    expect(seen.disconnects.mock.calls).toEqual([['left-ott']])
  })

  it('다른 확장이나 다른 이름의 포트는 탭 쪽이 받지 않는다 — #63', async () => {
    openTab(7)
    const tabChannels = startTabScript(7)

    connectForeignPort(7, { name: 'other-port' })
    connectForeignPort(7, { name: 'yris-player', extensionId: 'other-ext' })
    await flushMicrotasks()

    expect(tabChannels).toHaveLength(0)
  })

  it('창 둘의 패널이 같은 탭에 이으면 처리기가 2회 불리고, 한쪽을 닫아도 남은 통로로 계속 오간다 — #79', async () => {
    openTab(7)
    const tabChannels = startTabScript(7)
    const first = connectTab<Message, Message>(7, messageSchema)
    const second = connectTab<Message, Message>(7, messageSchema)
    const secondSeen = watch(second)
    await vi.waitFor(() => expect(tabChannels).toHaveLength(2))
    await vi.waitFor(() => expect(secondSeen.connects).toHaveBeenCalled())
    const tabDisconnects = vi.fn()
    tabChannels[0]?.onDisconnect(tabDisconnects)

    first.close()
    await flushMicrotasks()
    tabChannels[1]?.send({ type: 'player/state', n: 3 })
    await flushMicrotasks()

    expect(tabDisconnects).toHaveBeenCalledWith('disconnected')
    expect(secondSeen.messages).toHaveBeenCalledWith({
      type: 'player/state',
      n: 3,
    })
  })
})
