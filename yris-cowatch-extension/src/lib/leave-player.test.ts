import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { z } from 'zod'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { setRejoinWait } from '@/lib/handoff/rejoin-wait'
import { startLeavePlayer } from '@/lib/leave-player'
import { startPlayerChannel } from '@/lib/player-channel'
import { onPanelConnect, type TabChannel } from '@/lib/tab-channel'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  flushMicrotasks,
  inTab,
  navigateTab,
  openTab,
} from '@/test/fake-chrome'

type Message = { type: string }
const anyMessage = z.looseObject({ type: z.string() })
const PLAYER_STATE = {
  type: 'player/state',
  videoId: '81726716',
  positionMs: 0,
  durationMs: 1_440_000,
  playing: true,
  adPlaying: false,
}

const forgotten: unknown[] = []
const close = vi.fn()
const stops: (() => void)[] = []

/** 탭 7에 방 A 짝과 탭 스크립트를 두고, 패널(통로·나가기 판정)을 띄운다. */
async function openRoomOnTab7(
  url?: string,
): Promise<TabChannel<Message, Message>[]> {
  const channels: TabChannel<Message, Message>[] = []
  openTab(7, url)
  const script = () =>
    onPanelConnect<Message, Message>(anyMessage, (channel) =>
      channels.push(channel),
    )
  inTab(7, script)
  stops.push(startPlayerChannel(), startLeavePlayer(7, close))
  useOpenRoomsStore.getState().show('A')
  await vi.waitFor(() => expect(channels).toHaveLength(1))
  await flushMicrotasks()
  return channels
}

beforeEach(() => {
  forgotten.length = 0
  close.mockClear()
  fakeBrowser.runtime.onMessage.addListener(
    (message: { type?: string }, _sender, sendResponse) => {
      if (message.type === 'room/tab') {
        sendResponse({ tabId: 7 })
        return true
      }
      if (message.type === 'room/forget') forgotten.push(message)
      return undefined
    },
  )
})

afterEach(() => {
  for (const stop of stops.splice(0)) stop()
})

describe('startLeavePlayer', () => {
  it.each([
    ['넷플릭스 홈', 'https://www.netflix.com/browse'],
    ['작품 소개', 'https://www.netflix.com/title/81726714'],
    ['다른 사이트', 'https://example.com/'],
  ])(
    '영상을 찾은 탭이 재생 화면 밖(%s)으로 가면 방 짝을 지우고 패널을 닫는다',
    async (_, url) => {
      const channels = await openRoomOnTab7()
      channels[0]?.send(PLAYER_STATE)
      await flushMicrotasks()

      navigateTab(7, url)
      await flushMicrotasks()

      expect(close).toHaveBeenCalledTimes(1)
      await vi.waitFor(() =>
        expect(forgotten).toEqual([{ type: 'room/forget', roomId: 'A' }]),
      )
    },
  )

  it('다른 회차 재생 화면으로 가면 닫지 않는다', async () => {
    const channels = await openRoomOnTab7()
    channels[0]?.send(PLAYER_STATE)
    await flushMicrotasks()

    navigateTab(7, 'https://www.netflix.com/watch/81726717?trackId=1')
    await flushMicrotasks()

    expect(close).not.toHaveBeenCalled()
  })

  it('영상을 찾기 전(로그인 화면 등)에 재생 화면을 벗어나면 닫지 않는다', async () => {
    await openRoomOnTab7()

    navigateTab(7, 'https://www.netflix.com/login')
    await flushMicrotasks()

    expect(close).not.toHaveBeenCalled()
    expect(forgotten).toEqual([])
  })

  it('영상을 찾은 TVING 탭이 작품 소개로 가면 짝을 지우고 닫고, 다른 회차 재생 화면이면 그대로다 — FDH-409 #21', async () => {
    const channels = await openRoomOnTab7(
      'https://www.tving.com/player/E003278306',
    )
    const tvingState = { ...PLAYER_STATE, videoId: 'E003278306' }
    channels[0]?.send(tvingState)
    await flushMicrotasks()

    navigateTab(7, 'https://www.tving.com/player/E000000002')
    await flushMicrotasks()
    expect(close).not.toHaveBeenCalled()

    navigateTab(7, 'https://www.tving.com/contents/P001336142')
    await flushMicrotasks()
    expect(close).toHaveBeenCalledTimes(1)
    await vi.waitFor(() =>
      expect(forgotten).toEqual([{ type: 'room/forget', roomId: 'A' }]),
    )
  })

  it('영상을 찾은 TVING 영화 탭(/player/M…)은 재생 화면으로 보고 그대로, 영화 소개(/contents/M…)로 가면 짝을 지우고 닫는다 — FDH-409 #86', async () => {
    const channels = await openRoomOnTab7(
      'https://www.tving.com/player/M000369589',
    )
    const movieState = { ...PLAYER_STATE, videoId: 'M000369589' }
    channels[0]?.send(movieState)
    await flushMicrotasks()

    navigateTab(7, 'https://www.tving.com/player/M000369589?t=1')
    await flushMicrotasks()
    expect(close).not.toHaveBeenCalled()

    navigateTab(7, 'https://www.tving.com/contents/M000369589')
    await flushMicrotasks()
    expect(close).toHaveBeenCalledTimes(1)
    await vi.waitFor(() =>
      expect(forgotten).toEqual([{ type: 'room/forget', roomId: 'A' }]),
    )
  })

  describe('짝을 남기고 다시 참여를 기다리는 중(연 방 목록은 빔)', () => {
    /** 탭 7만 두고(연 방 없음) 나가기 판정을 띄운다. */
    function waitOnTab7(played: boolean): void {
      openTab(7)
      setRejoinWait({ reason: 'login', roomId: 'A', title: '방 A', played })
      stops.push(startLeavePlayer(7, close))
    }

    it('바뀌기 전에 영상을 찾았던 탭이 재생 화면 밖으로 가면 남긴 짝을 지우고 패널을 닫는다', async () => {
      waitOnTab7(true)

      navigateTab(7, 'https://www.netflix.com/browse')
      await flushMicrotasks()

      expect(close).toHaveBeenCalledTimes(1)
      await vi.waitFor(() =>
        expect(forgotten).toEqual([{ type: 'room/forget', roomId: 'A' }]),
      )
    })

    it('새 신원의 참여 목록을 확인하는 중(이유 없음)에도 영상을 찾았던 탭이 재생 화면을 떠나면 짝을 지우고 닫는다', async () => {
      openTab(7)
      setRejoinWait({ reason: null, roomId: 'A', title: '방 A', played: true })
      stops.push(startLeavePlayer(7, close))

      navigateTab(7, 'https://www.netflix.com/browse')
      await flushMicrotasks()

      expect(close).toHaveBeenCalledTimes(1)
      await vi.waitFor(() =>
        expect(forgotten).toEqual([{ type: 'room/forget', roomId: 'A' }]),
      )
    })

    it('재생 화면에 그대로 있으면(다른 회차 포함) 닫지 않는다', async () => {
      waitOnTab7(true)

      navigateTab(7, 'https://www.netflix.com/watch/81726717')
      await flushMicrotasks()

      expect(close).not.toHaveBeenCalled()
      expect(forgotten).toEqual([])
    })

    it('바뀌기 전에 영상을 찾기 전이었으면 재생 화면을 벗어나도 닫지 않는다', async () => {
      waitOnTab7(false)

      navigateTab(7, 'https://www.netflix.com/browse')
      await flushMicrotasks()

      expect(close).not.toHaveBeenCalled()
      expect(forgotten).toEqual([])
    })
  })
})
