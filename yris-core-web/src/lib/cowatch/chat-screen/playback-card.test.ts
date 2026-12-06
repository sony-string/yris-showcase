import { describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import type { SyncPosition, SyncStateFull } from '@/lib/cowatch/sync/schemas'
import {
  cardLine,
  changedEpisodeText,
  ottHref,
  type CardFacts,
} from './playback-card'
import { createSyncFeed, type SyncFeedState } from './sync-feed'

/**
 * 재생 카드 상태 줄(SPEC-FDH-344-chat-web §3.3 · 케이스 12) — 위에서부터 첫 맞는 줄, 점 색, 버튼. 위치가 흐르는지는
 * 받은 상태의 `playing`을 따른다.
 */

const POSITION: SyncPosition = {
  episode: { cowatchEpisodeId: 4105, season: 1, episode: 5 },
  playing: true,
  positionMs: 734_000,
  referenceAt: '2026-10-25T12:30:00Z',
  syncVersion: 10,
  ott: {
    provider: 'NETFLIX',
    videoId: '81004131',
    url: 'https://www.netflix.com/watch/81004131',
    urlStatus: 'OK',
  },
}

function full(overrides: Partial<SyncStateFull> = {}): SyncStateFull {
  return {
    ...POSITION,
    status: 'PLAYING',
    completed: false,
    finalEpisode: false,
    changeVersion: null,
    reportSeq: 3,
    reportIntervalMs: 5_000,
    hostReporting: true,
    hostGraceMs: 60_000,
    cause: null,
    ...overrides,
  }
}

function feedOf(state: SyncStateFull): SyncFeedState {
  const feed = createSyncFeed()
  feed.accept({ kind: 'full', state }, 0)
  return feed.getState()
}

function facts(overrides: Partial<CardFacts> = {}): CardFacts {
  return {
    ended: false,
    connection: 'connected',
    highlighted: false,
    hostOnline: true,
    feed: feedOf(full()),
    ...overrides,
  }
}

describe('재생 카드 상태 줄', () => {
  it.each([
    [
      '방이 끝남',
      facts({ ended: true, connection: 'stopped', highlighted: true }),
      {
        row: 1,
        labelKey: 'cowatch.sync.status.ended',
        tone: 'idle',
        button: 'none',
        time: 'hidden',
      },
    ],
    [
      '연결 상태 멈춤',
      facts({ connection: 'stopped', highlighted: true }),
      {
        row: 2,
        labelKey: 'cowatch.sync.card.connectionLost.title',
        tone: 'idle',
        button: 'reconnect',
        time: 'frozen',
      },
    ],
    [
      '다시 연결 중',
      facts({ connection: 'reconnecting', hostOnline: false }),
      {
        row: 3,
        labelKey: 'cowatch.sync.card.reconnecting.title',
        tone: 'idle',
        button: 'waiting',
        time: 'frozen',
      },
    ],
    [
      '회차가 바뀐 뒤 강조 중',
      facts({ highlighted: true, hostOnline: false }),
      {
        row: 4,
        labelKey: 'cowatch.chat.card.episodeChanged',
        tone: 'ok',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '방장이 참여자 목록에 없음',
      facts({ hostOnline: false, feed: feedOf(full({ status: 'AD' })) }),
      {
        row: 5,
        labelKey: 'cowatch.sync.status.hostAway',
        tone: 'warn',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '새 방장의 보고를 기다림(방장 바뀜)',
      facts({
        feed: feedOf(
          full({ hostReporting: false, cause: 'host-changed', reportSeq: 4 }),
        ),
      }),
      {
        row: 6,
        labelKey: 'cowatch.sync.status.newHost',
        tone: 'warn',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '새 방장의 보고를 기다림(보고 번호 없이 다른 사유)',
      facts({
        feed: feedOf(
          full({ hostReporting: false, cause: 'rejoin', reportSeq: null }),
        ),
      }),
      {
        row: 6,
        labelKey: 'cowatch.sync.status.newHost',
        tone: 'warn',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '방장 신호 없음(침묵)',
      facts({
        feed: feedOf(
          full({ hostReporting: false, cause: 'silence', reportSeq: null }),
        ),
      }),
      {
        row: 7,
        labelKey: 'cowatch.sync.status.hostSilent',
        tone: 'warn',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '방장 신호 없음(보고 번호 있음)',
      facts({
        feed: feedOf(full({ hostReporting: false, cause: null, reportSeq: 4 })),
      }),
      {
        row: 7,
        labelKey: 'cowatch.sync.status.hostSilent',
        tone: 'warn',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '방장 광고 대기',
      facts({ feed: feedOf(full({ status: 'AD', playing: false })) }),
      {
        row: 8,
        labelKey: 'cowatch.sync.status.hostAd',
        tone: 'warn',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '방장 버퍼링 대기',
      facts({ feed: feedOf(full({ status: 'BUFFERING', playing: false })) }),
      {
        row: 8,
        labelKey: 'cowatch.sync.status.hostBuffering',
        tone: 'warn',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '준비중',
      facts({ feed: feedOf(full({ status: 'PREPARING', playing: false })) }),
      {
        row: 9,
        labelKey: 'cowatch.sync.status.preparing',
        tone: 'idle',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '재생 중',
      facts(),
      {
        row: 9,
        labelKey: 'cowatch.sync.status.playing',
        tone: 'ok',
        button: 'open',
        time: 'live',
      },
    ],
    [
      '중지',
      facts({ feed: feedOf(full({ status: 'PAUSED', playing: false })) }),
      {
        row: 9,
        labelKey: 'cowatch.sync.status.paused',
        tone: 'idle',
        button: 'open',
        time: 'live',
      },
    ],
  ] as const)('%s', (_label, given, expected) => {
    expect(cardLine(given)).toMatchObject(expected)
  })

  it('새 방장 표시와 신호 없음 표시가 둘 다 켜져 있으면 새 방장 줄이 먼저다', () => {
    const feed = createSyncFeed()
    feed.accept(
      {
        kind: 'full',
        state: full({
          hostReporting: false,
          cause: 'host-changed',
          reportSeq: 4,
        }),
      },
      0,
    )
    expect(feed.getState()).toMatchObject({
      awaitingNewHost: true,
      silenced: true,
    })
    expect(cardLine(facts({ feed: feed.getState() })).row).toBe(6)
  })

  it('방장 보고가 다시 오면 두 표시를 끈다', () => {
    const feed = createSyncFeed()
    feed.accept(
      { kind: 'full', state: full({ hostReporting: false, cause: 'silence' }) },
      0,
    )
    feed.accept({ kind: 'full', state: full({ syncVersion: 11 }) }, 1_000)
    expect(feed.getState()).toMatchObject({
      awaitingNewHost: false,
      silenced: false,
    })
    expect(cardLine(facts({ feed: feed.getState() })).row).toBe(9)
  })

  it('처음 연결하는 동안 받은 상태가 없으면 자리만 그린다(줄 0) · 받은 위치가 있으면 다시 연결 중이다', () => {
    const empty = createSyncFeed().getState()
    expect(cardLine(facts({ connection: 'connecting', feed: empty })).row).toBe(
      0,
    )
    expect(cardLine(facts({ connection: 'connected', feed: empty })).row).toBe(
      0,
    )
    expect(cardLine(facts({ connection: 'connecting' })).row).toBe(3)
  })
})

describe('방 재생 위치', () => {
  it.each([
    ['PLAYING', true, 735_000],
    ['PAUSED', false, 734_000],
    ['AD', false, 734_000],
    ['BUFFERING', false, 734_000],
  ] as const)(
    '%s는 받은 뒤 1초가 지나면 %s 흐른다',
    (status, playing, expected) => {
      const feed = createSyncFeed()
      feed.accept({ kind: 'full', state: full({ status, playing }) }, 5_000)
      expect(feed.referenceMs(6_000)).toBe(expected)
    },
  )

  it('방장 연결 끊김·신호 없음은 재생 중 그대로라 계속 흐른다', () => {
    const feed = createSyncFeed()
    feed.accept(
      { kind: 'full', state: full({ hostReporting: false, cause: 'silence' }) },
      5_000,
    )
    expect(feed.referenceMs(7_000)).toBe(736_000)
  })

  it('받은 시각보다 이른 시각으로 물어도 위치를 되감지 않는다', () => {
    const feed = createSyncFeed()
    feed.accept({ kind: 'full', state: full() }, 5_000)
    expect(feed.referenceMs(4_000)).toBe(734_000)
  })
})

describe('방 OTT 열기 주소', () => {
  it('넷플릭스 방은 t에 방 재생 위치의 초를 버림해 넣는다', () => {
    expect(
      ottHref(
        'https://www.netflix.com/watch/81004131',
        734_900,
        'PLAYING',
        'NETFLIX',
      ),
    ).toBe('https://www.netflix.com/watch/81004131?t=734')
  })

  it('준비중이면 t를 넣지 않는다', () => {
    expect(
      ottHref(
        'https://www.netflix.com/watch/81004131',
        0,
        'PREPARING',
        'NETFLIX',
      ),
    ).toBe('https://www.netflix.com/watch/81004131')
  })

  it('주소에 다른 쿼리가 있으면 그 뒤에 t를 붙인다', () => {
    expect(
      ottHref(
        'https://www.netflix.com/watch/81004131?trackId=14170286',
        734_000,
        'PLAYING',
        'NETFLIX',
      ),
    ).toBe('https://www.netflix.com/watch/81004131?trackId=14170286&t=734')
  })

  it('TVING 방의 재생 카드에서 열기를 누르면 시작 위치 없이 ott.url을 엶', () => {
    expect(
      ottHref(
        'https://www.tving.com/player/E003275101',
        61_000,
        'PLAYING',
        'TVING',
      ),
    ).toBe('https://www.tving.com/player/E003275101')
  })

  it('OTT를 모르는 방도 시작 위치 없이 주소를 그대로 연다', () => {
    expect(
      ottHref(
        'https://www.tving.com/player/E003275101',
        61_000,
        'PLAYING',
        null,
      ),
    ).toBe('https://www.tving.com/player/E003275101')
  })

  it('주소가 없거나 읽을 수 없으면 열 수 없다', () => {
    expect(ottHref(null, 734_000, 'PLAYING', 'NETFLIX')).toBeNull()
    expect(ottHref('not a url', 734_000, 'PLAYING', 'TVING')).toBeNull()
  })
})

describe('회차 바뀜 글자', () => {
  it('시즌이 같으면 「6화」, 바뀌면 「시즌 2 · 1화」다', async () => {
    await i18n.changeLanguage('ko')
    const t = i18n.t.bind(i18n)
    expect(
      changedEpisodeText(
        { season: 1, episode: 6 },
        { season: 1, episode: 5 },
        t,
      ),
    ).toBe('6화')
    expect(
      changedEpisodeText(
        { season: 2, episode: 1 },
        { season: 1, episode: 12 },
        t,
      ),
    ).toBe('시즌 2 · 1화')
  })
})

describe('회차 바뀜 알림', () => {
  it('화면을 연 뒤 처음 받은 상태로는 부르지 않고, 회차가 달라진 새 상태마다 부른다', () => {
    const feed = createSyncFeed()
    const changes: number[] = []
    feed.onEpisodeChange((next) => changes.push(next.cowatchEpisodeId))
    feed.accept({ kind: 'position', state: POSITION }, 0)
    feed.accept({ kind: 'full', state: full() }, 0)
    feed.accept(
      {
        kind: 'full',
        state: full({
          syncVersion: 11,
          episode: { cowatchEpisodeId: 4106, season: 1, episode: 6 },
        }),
      },
      1_000,
    )
    feed.accept({ kind: 'full', state: full({ syncVersion: 9 }) }, 2_000)
    expect(changes).toStrictEqual([4106])
  })
})
