import { describe, expect, it } from 'vitest'
import type { Cmd } from '@/sync/engine/types'
import {
  LOST,
  READY,
  V,
  alignedEngine,
  causes,
  onEpisode,
  reports,
  openTab,
  report,
  seek,
  snapshot,
  startEngine,
  state,
  tabCmds,
  videoOf,
} from '@/sync/engine/test-fixtures'

// SPEC-FDH-233-sync-engine §2 「다른 회차·영상 없음·링크 없음」·「판단하는 방」·「방 종료·강퇴」.

const EP4 = { videoId: videoOf(4) }

describe('createSyncEngine', () => {
  it('보고가 "81234566"이면 other-episode, diffMs null, 명령 0 — #102', () => {
    const { engine } = alignedEngine(state())

    const cmds = engine.onPlayer(report(30_000, EP4), 1_000)

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_000).me.video).toBe('other-episode')
    expect(engine.view(1_000).me.diffMs).toBeNull()
  })

  it('다른 회차에서 「방 회차로 이동」하면 5화 주소를 열고, 방 영상 보고가 오면 전체 맞춤 — #103', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(report(30_000, EP4), 1_000)

    const opened = engine.act({ a: 'openRoomEpisode' }, 1_000)
    const landed = engine.onPlayer(report(0), 4_000)

    expect(opened).toStrictEqual([openTab(5)])
    expect(landed).toStrictEqual([seek(728_000)])
    expect(engine.view(4_000).me.video).toBe('match')
    expect(engine.view(4_000).me.alignedAtMs).toBe(0)
  })

  it('player/lost 뒤 「다시 찾기」는 me.video none 그대로 5화 주소를 같은 길로 연다 — #104', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(LOST, 1_000)
    const lostVideo = engine.view(1_000).me.video

    const cmds = engine.act({ a: 'openRoomEpisode' }, 2_000)

    expect(lostVideo).toBe('none')
    expect(cmds).toStrictEqual([openTab(5)])
    expect(engine.view(2_000).me.video).toBe('none')
  })

  it('영상 없음인 동안은 탐색·멈춤·재생 방송이 와도 판정·적용 명령 0 — #105', () => {
    const { engine } = alignedEngine(state())
    engine.onPlayer(LOST, 1_000)

    const cmds = [
      ...engine.applyState(
        state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
        'broadcast',
        1_500,
      ),
      ...engine.applyState(
        state({
          syncVersion: V + 2,
          status: 'PAUSED',
          positionMs: 871_000,
          cause: 'pause',
        }),
        'broadcast',
        2_500,
      ),
      ...engine.applyState(
        state({ syncVersion: V + 3, positionMs: 871_000, cause: 'play' }),
        'broadcast',
        3_500,
      ),
      ...engine.tick(4_000),
    ]

    expect(cmds).toStrictEqual([])
    expect(engine.view(4_000).me.video).toBe('none')
  })

  it('링크 없는 회차는 ott MISSING이든 ott null이든 room.link missing, 전체 맞춤과 「방 회차로 이동」 명령 0 — #106', () => {
    const missing = {
      provider: 'NETFLIX',
      videoId: null,
      url: null,
      urlStatus: 'MISSING',
    }
    for (const ott of [missing, null]) {
      const { engine } = alignedEngine(state())
      const cmds: Cmd[] = [
        ...engine.applyState(
          state({
            ...onEpisode(6),
            ott,
            syncVersion: V + 1,
            status: 'PAUSED',
            positionMs: 0,
            cause: 'episode',
          }),
          'broadcast',
          1_000,
        ),
        ...engine.act({ a: 'openRoomEpisode' }, 1_500),
      ]

      expect(engine.view(1_500).room?.link).toBe('missing')
      expect(cmds).toStrictEqual([])
    }
  })

  it('ott.url이 null이면 videoId·urlStatus OK여도 링크 없음 — 맞춤·「방 회차로 이동」 명령 0 — 링크 없음', () => {
    const { engine } = alignedEngine(state())
    const noUrl = {
      provider: 'NETFLIX',
      videoId: videoOf(6),
      url: null,
      urlStatus: 'OK',
    }

    const cmds = [
      ...engine.applyState(
        state({
          ...onEpisode(6),
          ott: noUrl,
          syncVersion: V + 1,
          status: 'PAUSED',
          positionMs: 0,
          cause: 'episode',
        }),
        'broadcast',
        1_000,
      ),
      ...engine.act({ a: 'openRoomEpisode' }, 1_500),
    ]

    expect(engine.view(1_500).room?.link).toBe('missing')
    expect(cmds).toStrictEqual([])
  })

  it('회차를 연 뒤 닿기 전에 방이 또 다른 회차가 되면 기다리지 않고 그 회차를 연다 — 새 회차의 opening 지움', () => {
    const { engine } = alignedEngine(state())
    const next = (n: number, version: number) =>
      state({
        ...onEpisode(n),
        syncVersion: version,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      })

    const toSix = engine.applyState(next(6, V + 1), 'broadcast', 1_000)
    const toSeven = engine.applyState(next(7, V + 2), 'broadcast', 2_000)

    expect(toSix).toStrictEqual([openTab(6)])
    expect(toSeven).toStrictEqual([openTab(7)])
    expect(engine.view(2_000).me.video).toBe('finding')
  })

  it('엔진이 생긴 뒤 10,000ms 안에 탭 메시지가 없으면 none(방장은 보고하지 않음), 탭이 붙었으면 finding — 탭 없음', () => {
    const silent = startEngine({ host: true, now: 1_000 })
    silent.engine.onSnapshot(snapshot(state()), 1_000)
    const heard = startEngine({ now: 1_000 }).engine
    heard.onSnapshot(snapshot(state()), 1_000)
    heard.onPlayer(READY, 1_500)

    const beforeSilent = silent.engine.tick(10_999)
    const videoBefore = silent.engine.view(10_999).me.video
    const atSilent = silent.engine.tick(11_000)

    expect(videoBefore).toBe('finding')
    expect(reports([...beforeSilent, ...atSilent])).toStrictEqual([])
    expect(silent.engine.view(11_000).me.video).toBe('none')
    expect(silent.engine.view(11_000).host?.phase).toBe('aligning')
    expect(heard.view(11_000).me.video).toBe('finding')
  })

  it('6화 주소를 연 뒤 9,000ms 동안 5화 보고가 와도 finding, 10,000ms가 넘으면 other-episode — #107', () => {
    const { engine } = alignedEngine(state())
    engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      1_000,
    )

    for (let t = 1_250; t <= 10_000; t += 250) {
      engine.onPlayer(report(724_000), t)
    }
    const during = engine.view(10_000).me.video
    engine.onPlayer(report(724_000), 11_000)

    expect(during).toBe('finding')
    expect(engine.view(11_000).me.video).toBe('other-episode')
  })

  it('연 방 목록의 B가 지금 방이 아니면 seek 방송에 상태만 고치고 명령 0 — #108', () => {
    const { engine } = alignedEngine(state(), { current: false })

    const cmds = engine.applyState(
      state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
      'broadcast',
      1_000,
    )

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_000).room?.referenceMs).toBe(870_000)
  })

  it('참가자인 B가 지금 방이 되면 탭 보고에 전체 맞춤, 방장인 B면 맞춤 뒤 newhost — #109', () => {
    const participant = alignedEngine(state(), { current: false }).engine
    participant.onPlayer(report(700_000), 1_000)
    const host = alignedEngine(state(), { host: true, current: false }).engine
    host.onPlayer(report(700_000), 1_000)

    const shownParticipant = participant.setCurrent(true, 1_000)
    const shownHost = host.setCurrent(true, 1_000)
    const arrived = host.onPlayer(report(725_250), 1_250)

    expect(tabCmds(shownParticipant)).toStrictEqual([seek(725_000)])
    expect(participant.view(1_000).me.alignedAtMs).toBe(1_000)
    expect(tabCmds(shownHost)).toStrictEqual([seek(725_000)])
    expect(causes(arrived)).toStrictEqual(['newhost'])
  })

  it('보고 중 방장(tick 예약)·참가자에게 방 종료가 오면 탭 명령 0, SEND 0, closed ended, 이후 명령·보고 0 — #110', () => {
    for (const host of [true, false]) {
      const { engine, roomFacts } = alignedEngine(state(), { host })

      const onClose = engine.onRoom({ ...roomFacts, closed: 'ended' }, 1_500)
      const later = [
        ...engine.onPlayer(report(900_000), 1_750),
        ...engine.onPlayer(READY, 2_000),
        ...engine.onPlayer(LOST, 2_250),
        ...engine.applyState(
          state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
          'broadcast',
          2_500,
        ),
        ...engine.act({ a: 'resync' }, 2_750),
        ...engine.act({ a: 'nextEpisode' }, 2_750),
        ...engine.setCurrent(false, 3_000),
        ...engine.tick(9_000),
      ]

      expect(onClose).toStrictEqual([])
      expect(later).toStrictEqual([])
      expect(engine.view(9_000).closed).toBe('ended')
    }
  })

  it('보이지 않는 방에 강퇴가 와도 110과 같고 closed kicked — #111', () => {
    const { engine, roomFacts } = alignedEngine(state(), {
      host: true,
      current: false,
    })

    const onClose = engine.onRoom({ ...roomFacts, closed: 'kicked' }, 1_000)
    const later = [
      ...engine.onPlayer(READY, 1_250),
      ...engine.setCurrent(true, 1_500),
      ...engine.onPlayer(report(900_000), 1_750),
      ...engine.tick(9_000),
    ]

    expect(onClose).toStrictEqual([])
    expect(later).toStrictEqual([])
    expect(engine.view(9_000).closed).toBe('kicked')
  })
})
