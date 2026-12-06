import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { PlaybackLine } from '@/lib/cowatch/chat/playback-notice'
import { createChatStore } from '@/lib/cowatch/chat/chat-store'
import type { StatusView } from '@/lib/cowatch/realtime/types'
import { startPlaybackNoticeFeed } from './sync-feed'

/** 웹 채팅 화면의 방장 재생 조작 줄 결선(SPEC-FDH-376 §2 · §4 케이스 13·14·21). */

let version = 1

const broadcast = (over: Record<string, unknown> = {}) => ({
  type: 'sync.state',
  payload: {
    episode: { cowatchEpisodeId: 525, season: 1, episode: 5 },
    status: 'PLAYING',
    playing: true,
    positionMs: 60_000,
    referenceAt: '2026-10-28T12:00:00.000Z',
    syncVersion: version,
    changeVersion: (version += 1),
    reportSeq: 1,
    reportIntervalMs: 5000,
    hostReporting: true,
    hostGraceMs: 60000,
    completed: false,
    finalEpisode: false,
    ott: null,
    cause: 'tick',
    skip: null,
    ...over,
  },
})

function fakeConnection() {
  const sync = new Set<(body: unknown) => void>()
  const status = new Set<(view: StatusView) => void>()
  return {
    connection: {
      onMessage: (
        _roomId: string,
        _domain: string,
        cb: (b: unknown) => void,
      ) => {
        sync.add(cb)
        return () => void sync.delete(cb)
      },
      subscribeStatus: (cb: (view: StatusView) => void) => {
        status.add(cb)
        return () => void status.delete(cb)
      },
    },
    send: (body: unknown) => sync.forEach((cb) => cb(body)),
    lose: () =>
      status.forEach((cb) =>
        cb({
          status: 'reconnecting',
          stopReason: null,
          since: 0,
          userId: null,
        }),
      ),
  }
}

let lines: PlaybackLine[]

beforeEach(() => {
  vi.useFakeTimers()
  lines = []
})

afterEach(() => {
  vi.useRealTimers()
})

describe('startPlaybackNoticeFeed', () => {
  it('방송의 skip을 받아 오프닝 줄 · 첫 방송은 기준', () => {
    const fake = fakeConnection()
    startPlaybackNoticeFeed(fake.connection as never, 'R', (l) => lines.push(l))
    fake.send(broadcast({ cause: 'seek' }))
    fake.send(broadcast({ cause: 'seek', skip: 'intro' }))
    expect(lines).toEqual([{ line: 'skipped-intro' }])
  })

  it('연결이 끊기면 기다리던 줄을 버리고 다음 방송을 기준으로 삼는다', () => {
    const fake = fakeConnection()
    startPlaybackNoticeFeed(fake.connection as never, 'R', (l) => lines.push(l))
    fake.send(broadcast())
    fake.send(broadcast({ cause: 'pause', status: 'PAUSED', playing: false }))
    fake.lose()
    fake.send(broadcast({ cause: 'seek' }))
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([])
  })

  it('걷으면 더 받지 않는다', () => {
    const fake = fakeConnection()
    const off = startPlaybackNoticeFeed(fake.connection as never, 'R', (l) =>
      lines.push(l),
    )
    fake.send(broadcast())
    off()
    fake.send(broadcast({ cause: 'seek', skip: 'recap' }))
    expect(lines).toEqual([])
  })
})

describe('chat-store pushPlayback', () => {
  const notices = (store: ReturnType<typeof createChatStore>) =>
    store
      .snapshot()
      .rows.flatMap((row) =>
        row.kind === 'notice' ? [{ key: row.key, notice: row.notice }] : [],
      )

  it('재생 줄은 알림 행으로, 회차 줄은 넣지 않는다', () => {
    const store = createChatStore({ myUserId: 'me', newRequestId: () => 'r' })
    store.pushPlayback({ line: 'seeked', positionMs: 724_000, seekId: 1 })
    store.pushPlayback({ line: 'paused' })
    store.pushPlayback({ line: 'episode-changed' })
    expect(notices(store).map((n) => n.notice)).toEqual([
      { type: 'playback', line: 'seeked', positionMs: 724_000 },
      { type: 'playback', line: 'paused' },
    ])
  })

  it('같은 seekId 이동은 새 줄 없이 그 줄의 시각만 바꾼다(자리·키 그대로)', () => {
    const store = createChatStore({ myUserId: 'me', newRequestId: () => 'r' })
    store.pushPlayback({ line: 'seeked', positionMs: 240_000, seekId: 1 })
    const [first] = notices(store)
    store.pushPlayback({ line: 'paused' })
    store.pushPlayback({ line: 'seeked', positionMs: 724_000, seekId: 1 })
    store.pushPlayback({ line: 'seeked', positionMs: 60_000, seekId: 2 })
    const rows = notices(store)
    expect(rows.map((n) => n.notice)).toEqual([
      { type: 'playback', line: 'seeked', positionMs: 724_000 },
      { type: 'playback', line: 'paused' },
      { type: 'playback', line: 'seeked', positionMs: 60_000 },
    ])
    expect(rows[0]?.key).toBe(first?.key)
  })
})
