import { describe, expect, it } from 'vitest'
import { receiveSyncResponse } from '@/sync/engine/receive'
import {
  GET_TITLE,
  LOST,
  READY,
  V,
  alignedEngine,
  causes,
  lock,
  onEpisode,
  report,
  reports,
  seek,
  snapshot,
  startEngine,
  state,
  tabCmds,
  title,
  urlOf,
  videoOf,
} from '@/sync/engine/test-fixtures'

// SPEC-FDH-233-sync-engine §2 「「다음 화 대기중」」·「「다음 화」」 · §3.2 중립 칸 · 종료 회차 끝 보고.
// 회차 끝 대기(선 = 내 durationMs − 1,000)의 멈춤·풀림은 sync-engine.endhold.test.ts.

/** 5화 1,400,000에서 보고 중인 방장(90% 1,336,500을 넘김). */
function hostNearEnd() {
  return alignedEngine(state({ positionMs: 1_400_000 }), { host: true })
}

/** 탭이 막은 넷플릭스 「다음 화」 버튼 누름(SD-38). */
const NEXT_PRESSED = { type: 'player/next-pressed' } as const

/** 6화 "81234568" 탭 보고. */
function sixth(
  positionMs: number,
  overrides: Parameters<typeof report>[1] = {},
) {
  return report(positionMs, { videoId: videoOf(6), ...overrides })
}

/** 5화 보고 중 방장이 「다음 화」로 6화를 열었고(t=1,100) 탭이 다시 떠(t=2,500) 첫 6화 보고를 기다린다. */
function openedSixth() {
  const { engine } = hostNearEnd()
  engine.act({ a: 'nextEpisode' }, 1_000)
  engine.onTitle(title(), 1_100)
  engine.onPlayer(LOST, 1_500)
  engine.onPlayer(READY, 2_500)
  return engine
}

describe('createSyncEngine', () => {
  it('PREPARING 0에 중립 칸 넷이 있어도 없어도 채택하고 room.status PREPARING, 화면 모델에 네 칸이 없다 — #54', () => {
    const withNeutral = startEngine().engine
    const without = startEngine().engine
    const preparing = state({ status: 'PREPARING', positionMs: 0 })

    receiveSyncResponse(
      withNeutral,
      {
        ...preparing,
        autoPlayInMs: 10_000,
        autoPlayArmed: true,
        runtimeMs: 1_560_000,
        requestId: 'r1',
      },
      0,
    )
    receiveSyncResponse(without, preparing, 0)

    for (const engine of [withNeutral, without]) {
      const room = engine.view(0).room
      expect(room?.status).toBe('PREPARING')
      expect(Object.keys(room ?? {}).sort()).toStrictEqual([
        'completed',
        'episode',
        'finalEpisode',
        'link',
        'referenceMs',
        'status',
      ])
    }
  })

  it('보고 중 방장 내 위치 1,336,499면 canNext 거짓, 1,336,500이면 참, nextAtMs 1,336,500 — #59', () => {
    const { engine } = alignedEngine(
      state({ status: 'PAUSED', positionMs: 1_336_499 }),
      { host: true },
    )
    const before = engine.view(0).host

    engine.onPlayer(report(1_336_500, { paused: true }), 250)

    expect(before?.phase).toBe('reporting')
    expect(before?.nextAtMs).toBe(1_336_500)
    expect(before?.canNext).toBe(false)
    expect(engine.view(250).host?.canNext).toBe(true)
  })

  it('참가자는 기준 1,400,000이어도 host가 없다 — #60', () => {
    const { engine } = alignedEngine(state({ positionMs: 1_400_000 }))

    expect(engine.view(0).host).toBeNull()
  })

  it('종료 회차 12화 532에서는 위치 1,400,000이어도 canNext 거짓·nextAtMs null이고 nextEpisode()는 Cmd 0 — #61', () => {
    const final = { ...onEpisode(12), finalEpisode: true }
    const { engine } = alignedEngine(
      state({ ...final, positionMs: 1_400_000 }),
      { host: true },
    )

    const cmds = engine.act({ a: 'nextEpisode' }, 100)

    expect(engine.view(100).host?.canNext).toBe(false)
    expect(engine.view(100).host?.nextAtMs).toBeNull()
    expect(cmds).toStrictEqual([])
  })

  it('finalNearEnd: 방장·참가자 모두 종료 회차 89%면 거짓·90%면 참, 종료 회차가 아니면 거짓, 완료 뒤·다른 영상이면 거짓 — #188', () => {
    const final = { ...onEpisode(12), finalEpisode: true }
    const AT_89 = 1_321_650
    const AT_90 = 1_336_500

    for (const host of [true, false]) {
      const nearEnd = (room: Parameters<typeof state>[0]) =>
        alignedEngine(state({ status: 'PAUSED', ...room }), { host }).engine
      const below = nearEnd({ ...final, positionMs: AT_89 })
      const at = nearEnd({ ...final, positionMs: AT_90 })
      const notFinal = nearEnd({ positionMs: 1_400_000 })
      const completed = nearEnd({ ...final, positionMs: 1_400_000 })
      const otherVideo = nearEnd({ ...final, positionMs: 1_400_000 })
      const beforeEvents = completed.view(0).finalNearEnd

      completed.applyState(
        state({
          ...final,
          status: 'PAUSED',
          syncVersion: V + 1,
          positionMs: 1_400_000,
          completed: true,
          cause: 'pause',
        }),
        'broadcast',
        1_000,
      )
      otherVideo.onPlayer(
        report(1_400_000, { videoId: videoOf(5), paused: true }),
        1_000,
      )

      expect({
        host,
        below: below.view(0).finalNearEnd,
        at: at.view(0).finalNearEnd,
        notFinal: notFinal.view(0).finalNearEnd,
        beforeEvents,
        completed: completed.view(1_000).finalNearEnd,
        otherVideo: otherVideo.view(1_000).finalNearEnd,
      }).toStrictEqual({
        host,
        below: false,
        at: true,
        notFinal: false,
        beforeEvents: true,
        completed: false,
        otherVideo: false,
      })
      expect(otherVideo.view(1_000).me.video).toBe('other-episode')
      expect(at.view(0).me.positionMs).toBe(AT_90)
    }
  })

  it('방장이 첫 탭 보고 전(finding)이면 길이를 몰라 canNext 거짓·nextAtMs null — #62', () => {
    const { engine } = startEngine({ host: true })
    engine.onSnapshot(snapshot(state({ positionMs: 1_400_000 })), 0)
    engine.applyState(state({ positionMs: 1_400_000 }), 'rest', 0)

    const view = engine.view(0)

    expect(view.me.video).toBe('finding')
    expect(view.host?.canNext).toBe(false)
    expect(view.host?.nextAtMs).toBeNull()
  })

  it('방 PLAYING 기준 1,490,000에 보고 1,484,000 멈춤(붙잡힘)·1,485,000 ended(늦게 멈춤)면 둘 다 waitingNext 참, syncNeeded 거짓, diffMs null, 명령 0 — #63', () => {
    const { engine } = alignedEngine(state({ positionMs: 1_480_000 }))
    const late = alignedEngine(state({ positionMs: 1_480_000 })).engine
    // 선 바로 앞에서는 5초 넘게 뒤라 「동기화」가 켜져 있다.
    engine.onPlayer(report(1_483_999), 9_000)
    const beforeEnd = engine.view(9_000).me

    const cmds = [
      ...engine.onPlayer(report(1_484_000, { paused: true }), 10_000),
      ...late.onPlayer(
        report(1_485_000, { paused: true, ended: true }),
        10_000,
      ),
    ]

    expect(beforeEnd.syncNeeded).toBe(true)
    expect(beforeEnd.diffMs).toBe(-5_001)
    expect(beforeEnd.waitingNext).toBe(false)
    expect(cmds).toStrictEqual([])
    for (const { me } of [engine.view(10_000), late.view(10_000)]) {
      expect(me.waitingNext).toBe(true)
      expect(me.syncNeeded).toBe(false)
      expect(me.diffMs).toBeNull()
    }
  })

  it('다음 화 대기중에 전체 맞춤 원인이 와도 영상 끝 너머로 seek하지 않는다 — 맞춤의 대기중 가드', () => {
    const { engine } = alignedEngine(state({ positionMs: 1_480_000 }))
    engine.onPlayer(report(1_485_000, { paused: true, ended: true }), 10_000)

    const cmds = engine.applyState(
      state({ syncVersion: V + 1, positionMs: 1_500_000, cause: 'seek' }),
      'broadcast',
      10_000,
    )

    expect(cmds).toStrictEqual([])
    expect(engine.view(10_000).me.waitingNext).toBe(true)
  })

  it('참가자는 자기 영상 길이로 선을 잡아 1,480,000이면 1,479,000에서 다음 화 대기중, 1,485,000이면 아님 — #65', () => {
    const short = alignedEngine(state({ positionMs: 1_470_000 })).engine
    const long = alignedEngine(state({ positionMs: 1_470_000 })).engine

    short.onPlayer(
      report(1_479_000, { paused: true, durationMs: 1_480_000 }),
      9_000,
    )
    long.onPlayer(report(1_479_000, { paused: true }), 9_000)

    expect(short.view(9_000).me.waitingNext).toBe(true)
    expect(long.view(9_000).me.waitingNext).toBe(false)
  })

  it('보고 중 방장, 종료 회차 12화 탭 보고 1,485,000 멈춤 ended면 SEND report status ENDED·cause pause 1회, canNext 거짓 — #134', () => {
    const final = { ...onEpisode(12), finalEpisode: true }
    const { engine } = alignedEngine(
      state({ ...final, positionMs: 1_484_000 }),
      { host: true },
    )

    const cmds = engine.onPlayer(
      report(1_485_000, {
        videoId: videoOf(12),
        paused: true,
        ended: true,
      }),
      1_000,
    )

    expect(reports(cmds)).toMatchObject([
      { status: 'ENDED', cause: 'pause', cowatchEpisodeId: 532 },
    ])
    expect(engine.view(1_000).host?.canNext).toBe(false)
  })

  it('canNext 참에 nextEpisode()면 작품 77 조회 → 6화 netflixUrl을 열고, 탭이 6화를 보고하면 episode(525·"81234568") 1회, 6화 방송 뒤 맞춤·newhost 없이 tick을 이어 간다 — #158', () => {
    const { engine } = hostNearEnd()

    const asked = engine.act({ a: 'nextEpisode' }, 1_000)
    const opened = engine.onTitle(title(), 1_100)
    const moving = [
      ...engine.onPlayer(LOST, 1_500),
      ...engine.onPlayer(READY, 2_500),
    ]
    const landed = engine.onPlayer(report(0, { videoId: videoOf(6) }), 3_000)
    const waiting = [
      ...engine.onPlayer(report(250, { videoId: videoOf(6) }), 3_250),
      ...engine.tick(3_400),
    ]
    const broadcast = engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        positionMs: 300,
        cause: 'episode',
      }),
      'broadcast',
      3_500,
    )
    const after = [
      ...engine.onPlayer(report(4_750, { videoId: videoOf(6) }), 7_750),
      ...engine.onPlayer(report(5_000, { videoId: videoOf(6) }), 8_000),
    ]

    expect(asked).toStrictEqual([GET_TITLE])
    expect(opened).toStrictEqual([{ to: 'open-tab', url: urlOf(6) }])
    expect(tabCmds(moving)).toStrictEqual([lock(false)])
    expect(reports(moving)).toStrictEqual([])
    expect(reports(landed)).toStrictEqual([
      {
        type: 'report',
        seq: 2,
        hostVersion: 3,
        cowatchEpisodeId: 525,
        provider: 'NETFLIX',
        videoId: videoOf(6),
        netflixVideoId: videoOf(6),
        positionMs: 0,
        status: 'PLAYING',
        cause: 'episode',
      },
    ])
    expect(waiting).toStrictEqual([])
    expect(broadcast).toStrictEqual([])
    expect(engine.view(3_500).host?.phase).toBe('reporting')
    expect(reports(after)).toMatchObject([
      { seq: 3, cause: 'tick', cowatchEpisodeId: 526 },
    ])
  })

  it('6화가 이어보기 740,000에서 열리면 player/seek 0만 내고 SEND 0, 300 보고에 episode(300·PLAYING) 1회 — #192', () => {
    const engine = openedSixth()

    const resumed = engine.onPlayer(sixth(740_000), 3_000)
    const landed = engine.onPlayer(sixth(300), 3_250)

    expect(tabCmds(resumed)).toStrictEqual([seek(0)])
    expect(reports(resumed)).toStrictEqual([])
    expect(tabCmds(landed)).toStrictEqual([])
    expect(reports(landed)).toStrictEqual([
      {
        type: 'report',
        seq: 2,
        hostVersion: 3,
        cowatchEpisodeId: 525,
        provider: 'NETFLIX',
        videoId: videoOf(6),
        netflixVideoId: videoOf(6),
        positionMs: 300,
        status: 'PLAYING',
        cause: 'episode',
      },
    ])
  })

  it('연 회차 첫 보고가 1,000이면 이동 없이 episode(1,000) 바로, 1,001이면 player/seek 0·SEND 0 — #193', () => {
    const atEdge = openedSixth().onPlayer(sixth(1_000), 3_000)
    const past = openedSixth().onPlayer(sixth(1_001), 3_000)

    expect(tabCmds(atEdge)).toStrictEqual([])
    expect(reports(atEdge)).toMatchObject([
      { positionMs: 1_000, cause: 'episode' },
    ])
    expect(tabCmds(past)).toStrictEqual([seek(0)])
    expect(reports(past)).toStrictEqual([])
  })

  it('6화가 이어보기 740,000에서 멈춘 채 열리면 player/seek 0만(재생 상태 명령 0) → 0 멈춤 보고에 episode(0·PAUSED) 1회 — #194', () => {
    const engine = openedSixth()

    const resumed = engine.onPlayer(sixth(740_000, { paused: true }), 3_000)
    const landed = engine.onPlayer(sixth(0, { paused: true }), 3_250)

    expect(tabCmds(resumed)).toStrictEqual([seek(0)])
    expect(reports(resumed)).toStrictEqual([])
    expect(tabCmds(landed)).toStrictEqual([])
    expect(reports(landed)).toMatchObject([
      { positionMs: 0, status: 'PAUSED', cause: 'episode' },
    ])
  })

  it('6화 첫 보고가 프리롤 광고면 episode(0·AD) 1회, 6화 방송 뒤 광고 끝 보고 740,000에 player/seek 0·n이 지나도 SEND 0, 200 보고부터 평소 보고 — #195', () => {
    const engine = openedSixth()

    const ad = engine.onPlayer(sixth(0, { adPlaying: true }), 3_000)
    const broadcast = engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'AD',
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      3_100,
    )
    const adEnd = engine.onPlayer(sixth(740_000), 20_000)
    const waiting = [
      ...engine.onPlayer(sixth(740_250), 20_250),
      // n(5,000ms)이 지난 틱 — 도착 전이라 tick도 내지 않고 seek 0만 다시 낸다.
      ...engine.tick(30_000),
    ]
    const landed = engine.onPlayer(sixth(200), 30_250)
    const all = [...ad, ...broadcast, ...adEnd, ...waiting, ...landed]

    expect(reports(ad)).toMatchObject([
      { positionMs: 0, status: 'AD', cause: 'episode' },
    ])
    expect(broadcast).toStrictEqual([])
    expect(tabCmds(adEnd)).toStrictEqual([seek(0)])
    expect(reports(adEnd)).toStrictEqual([])
    expect(tabCmds(waiting)).toStrictEqual([seek(0)])
    expect(reports(waiting)).toStrictEqual([])
    expect(tabCmds(landed)).toStrictEqual([])
    // 광고에서 본편이 된 status 바뀜이라 cause는 ad(§5 「방장 보고 판정」).
    expect(reports(landed)).toMatchObject([
      {
        cowatchEpisodeId: 526,
        positionMs: 200,
        status: 'PLAYING',
        cause: 'ad',
      },
    ])
    expect(reports(all).map((body) => body.positionMs)).not.toContain(740_000)
  })

  it('이어보기 740,000에서 seek 0이 먹지 않으면 2,000ms마다 다시 5회(합 6회) 낸 뒤 2,000ms에 그때 위치로 episode 1회 — #196', () => {
    const engine = openedSixth()
    const seeksAt: number[] = []
    const sent: ReturnType<typeof reports> = []

    for (let at = 3_000; at <= 16_000; at += 1_000) {
      const cmds = engine.onPlayer(sixth(740_000 + (at - 3_000)), at)
      if (tabCmds(cmds).length > 0) {
        expect(tabCmds(cmds)).toStrictEqual([seek(0)])
        seeksAt.push(at)
      }
      sent.push(...reports(cmds))
    }

    expect(seeksAt).toStrictEqual([3_000, 5_000, 7_000, 9_000, 11_000, 13_000])
    expect(sent).toMatchObject([
      { positionMs: 752_000, status: 'PLAYING', cause: 'episode' },
    ])
  })

  it('6화 urlStatus가 MISSING이면 건너뛰고 7화 netflixUrl을 연다 — #159', () => {
    const { engine } = hostNearEnd()
    engine.act({ a: 'nextEpisode' }, 1_000)

    const opened = engine.onTitle(
      title({ 6: { urlStatus: 'MISSING', netflixUrl: null } }),
      1_100,
    )

    expect(opened).toStrictEqual([{ to: 'open-tab', url: urlOf(7) }])
  })

  it('작품 조회가 실패(onTitle null)하면 Cmd 0이고 canNext 그대로 — #160', () => {
    const { engine } = hostNearEnd()
    engine.act({ a: 'nextEpisode' }, 1_000)

    const cmds = engine.onTitle(null, 1_100)

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_100).host?.canNext).toBe(true)
  })

  it('연 탭이 10,000ms 안에 6화가 아니면 episode 0이고, 그 뒤 온 6화 보고는 다른 회차라 보고를 멈춘다 — #160', () => {
    const { engine } = hostNearEnd()
    engine.act({ a: 'nextEpisode' }, 1_000)
    engine.onTitle(title(), 1_000)

    const stayed = [
      ...engine.onPlayer(report(1_405_000), 5_000),
      ...engine.onPlayer(report(1_410_000), 10_000),
      ...engine.tick(11_000),
    ]
    const late = engine.onPlayer(report(0, { videoId: videoOf(6) }), 11_250)

    expect(causes(stayed)).not.toContain('episode')
    expect(reports(late)).toStrictEqual([])
    expect(engine.view(11_250).me.video).toBe('other-episode')
    expect(engine.view(11_250).host?.phase).toBe('aligning')
  })

  it('episode 보고 뒤 10,000ms 방송이 없으면 연 회차를 잊고 me.video other-episode, 그 뒤 SEND 0 — #160', () => {
    const { engine } = hostNearEnd()
    engine.act({ a: 'nextEpisode' }, 1_000)
    engine.onTitle(title(), 1_000)
    const sent = engine.onPlayer(report(0, { videoId: videoOf(6) }), 2_000)

    const after = [
      ...engine.onPlayer(report(9_750, { videoId: videoOf(6) }), 11_750),
      ...engine.onPlayer(report(10_000, { videoId: videoOf(6) }), 12_000),
      ...engine.tick(20_000),
    ]

    expect(causes(sent)).toStrictEqual(['episode'])
    expect(reports(after)).toStrictEqual([])
    expect(engine.view(12_000).me.video).toBe('other-episode')
  })

  it('6화를 연 뒤 탭이 7화 "81234569"를 보고하면 episode 0, SEND 0 — #161', () => {
    const { engine } = hostNearEnd()
    engine.act({ a: 'nextEpisode' }, 1_000)
    engine.onTitle(title(), 1_000)

    const cmds = [
      ...engine.onPlayer(report(0, { videoId: videoOf(7) }), 2_000),
      ...engine.onPlayer(report(250, { videoId: videoOf(7) }), 2_250),
      ...engine.tick(6_000),
    ]

    expect(reports(cmds)).toStrictEqual([])
  })

  it('보고 중 방장 canNext 참에 탭 player/next-pressed면 nextEpisode()와 같이 작품 77 조회 → 6화 netflixUrl 열기 → 6화 보고에 episode(525·"81234568") 1회 — #189', () => {
    const { engine } = hostNearEnd()

    const asked = engine.onPlayer(NEXT_PRESSED, 1_000)
    const opened = engine.onTitle(title(), 1_100)
    const landed = engine.onPlayer(report(0, { videoId: videoOf(6) }), 3_000)

    expect(asked).toStrictEqual([GET_TITLE])
    expect(opened).toStrictEqual([{ to: 'open-tab', url: urlOf(6) }])
    expect(reports(landed)).toMatchObject([
      {
        cowatchEpisodeId: 525,
        provider: 'NETFLIX',
        videoId: videoOf(6),
        netflixVideoId: videoOf(6),
        cause: 'episode',
      },
    ])
  })

  it('누를 수 없을 때(90% 전·종료 회차·참가자·첫 보고 맞춤 중)의 player/next-pressed는 Cmd 0, 화면 모델 그대로 — #190', () => {
    const final = { ...onEpisode(12), finalEpisode: true }
    const before90 = alignedEngine(
      state({ status: 'PAUSED', positionMs: 1_336_499 }),
      { host: true },
    ).engine
    const finalEpisode = alignedEngine(
      state({ ...final, positionMs: 1_400_000 }),
      { host: true },
    ).engine
    const participant = alignedEngine(state({ positionMs: 1_400_000 })).engine
    // 방 PLAYING인데 첫 탭 보고가 멈춤이라 도착이 아니다 — 맞춤 명령을 낸 뒤 2,000ms 안.
    const aligning = startEngine({ host: true }).engine
    const room = state({ positionMs: 1_400_000 })
    aligning.onSnapshot(snapshot(room), 0)
    aligning.applyState(room, 'rest', 0)
    aligning.onPlayer(report(1_400_000, { paused: true }), 0)

    for (const engine of [before90, finalEpisode, participant, aligning]) {
      const view = engine.view(500)
      const cmds = engine.onPlayer(NEXT_PRESSED, 500)

      expect(cmds).toStrictEqual([])
      expect(engine.view(500)).toStrictEqual(view)
    }
    expect(before90.view(500).host?.canNext).toBe(false)
    expect(aligning.view(500).host?.phase).toBe('aligning')
  })

  it('작품 조회 응답 전과 6화를 연 뒤에 거듭 온 player/next-pressed는 조회·열기를 더 내지 않는다 — #190', () => {
    const { engine } = hostNearEnd()

    const first = engine.onPlayer(NEXT_PRESSED, 1_000)
    const pending = engine.onPlayer(NEXT_PRESSED, 1_050)
    const opened = engine.onTitle(title(), 1_100)
    const afterOpen = engine.onPlayer(NEXT_PRESSED, 1_200)

    expect(first).toStrictEqual([GET_TITLE])
    expect(pending).toStrictEqual([])
    expect(opened).toStrictEqual([{ to: 'open-tab', url: urlOf(6) }])
    expect(afterOpen).toStrictEqual([])
    expect(engine.view(1_200).host?.canNext).toBe(false)
  })
})
