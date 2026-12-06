import { describe, expect, it } from 'vitest'
import { createSyncEngine } from '@/sync/engine/sync-engine'
import type { Cmd, SyncEngine } from '@/sync/engine/types'
import {
  AT_12_04,
  GET_SYNC,
  LOST,
  PAUSE,
  PLAY,
  READY,
  V,
  alignedEngine,
  causes,
  facts,
  feed,
  lock,
  locks,
  onEpisode,
  openTab,
  report,
  reports,
  seek,
  snapshot,
  startEngine,
  state,
  tabCmds,
  videoOf,
} from '@/sync/engine/test-fixtures'

// SPEC-FDH-233-sync-engine §2 「방장 보고」·「첫 보고 맞춤」·「넷플릭스 잠금」 · §3.3 보고 본문 · §5 「방장 보고 판정」.

/** 방 상태 없이 만든 엔진 — 결선 `factsOf(null)`처럼 방 상태 칸을 모두 비운 사본으로 t=0에 생긴다. */
function startBeforeRoomState() {
  const { engine, cmds } = createSyncEngine({
    facts: facts({
      connection: null,
      amHost: false,
      hostDisplay: null,
      hostVersion: 0,
    }),
    current: true,
    now: 0,
  })
  return { engine, created: cmds }
}

/** 방 5화 PLAYING 12:04에서 t=0에 `newhost`(seq 1)를 보내고 보고 중인 방장. */
function reportingHost(room = state()) {
  return alignedEngine(room, { host: true })
}

/** n을 먼저 받은 뒤(조회 응답) t=0 첫 보고로 `newhost`를 보낸 방장. `n`이 없으면 받은 적 없음. */
function hostWithInterval(n: number | null) {
  const started = startEngine({ host: true })
  const { engine } = started
  if (n === null) {
    engine.onSnapshot(snapshot(state(), 'watch', 0), 0)
  } else {
    engine.applyState(state({ reportIntervalMs: n }), 'rest', 0)
  }
  const first = engine.onPlayer(report(AT_12_04), 0)
  expect(causes(first)).toStrictEqual(['newhost'])
  return started
}

/** `from`~`to` 250ms마다 재생 중 보고(기준대로 흐름)를 넣고 보낸 보고를 시각과 함께 모은다. */
function playOn(engine: SyncEngine, from: number, to: number, base = AT_12_04) {
  const sent: { at: number; cmds: Cmd[] }[] = []
  for (let t = from; t <= to; t += 250) {
    const cmds = engine.onPlayer(report(base + t), t)
    if (reports(cmds).length > 0) sent.push({ at: t, cmds })
  }
  return sent
}

describe('createSyncEngine — 방장 보고', () => {
  it('보고 중 방장(t=0 newhost)에 250ms마다 같은 재생 보고가 오면 t=5,000·10,000에 tick 1회씩(seq 2·3), 그 사이 SEND 0 — #67', () => {
    const { engine } = reportingHost()

    const sent = playOn(engine, 250, 10_000)

    expect(sent.map(({ at }) => at)).toStrictEqual([5_000, 10_000])
    expect(sent.flatMap(({ cmds }) => reports(cmds))).toMatchObject([
      { seq: 2, cause: 'tick' },
      { seq: 3, cause: 'tick' },
    ])
  })

  it('보고 중 player/lost면 SEND 0(tick 포함)·phase aligning·me.video none·탭 명령 0, 맞는 영상 보고가 오면 맞춤 뒤 newhost — #68', () => {
    const { engine } = reportingHost()

    const lost = [
      ...engine.onPlayer(LOST, 1_000),
      ...engine.tick(5_000),
      ...engine.tick(10_000),
    ]
    const view = engine.view(10_000)
    const back = engine.onPlayer(report(734_000), 10_000)

    expect(lost).toStrictEqual([])
    expect(view.host?.phase).toBe('aligning')
    expect(view.me.video).toBe('none')
    expect(tabCmds(back)).toStrictEqual([])
    expect(reports(back)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('보고 중 방장에게 재연결 맞춤 상태가 오면 aligning, 기준 ±1,000 안 재생 보고에 newhost 1회(seq 1) — #69', () => {
    const { engine, roomFacts } = reportingHost()
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_000)
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 2_000)

    const onState = engine.onSnapshot(
      snapshot(state(), 'resubscribed', 2_000),
      2_000,
    )
    const phase = engine.view(2_000).host?.phase
    const onReport = engine.onPlayer(report(726_100), 2_100)

    expect(reports(onState)).toStrictEqual([])
    expect(phase).toBe('aligning')
    expect(reports(onReport)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('보고 중 방장의 방이 지금 방이 아니었다가 다시 지금 방이 되면 aligning, 그 뒤 보고에 newhost 1회(seq 1) — #69', () => {
    const { engine } = reportingHost()
    engine.setCurrent(false, 1_000)

    const shown = engine.setCurrent(true, 2_000)
    const phase = engine.view(2_000).host?.phase
    const onReport = engine.onPlayer(report(726_000), 2_000)

    expect(reports(shown)).toStrictEqual([])
    expect(phase).toBe('aligning')
    expect(reports(onReport)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('보고 중 방장의 탭이 다시 뜨면(onReady) aligning, 그 뒤 보고에 newhost 1회(seq 1) — #69', () => {
    const { engine } = reportingHost()

    const ready = engine.onPlayer(READY, 1_000)
    const phase = engine.view(1_000).host?.phase
    const onReport = engine.onPlayer(report(725_100), 1_100)

    expect(reports(ready)).toStrictEqual([])
    expect(phase).toBe('aligning')
    expect(reports(onReport)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('참가자는 영상 바뀜·재생·이동이 있어도 SEND 0 — #71', () => {
    const { engine } = alignedEngine(state())

    const cmds = [
      ...engine.onPlayer(report(724_250, { paused: true }), 250),
      ...engine.onPlayer(report(724_250), 500),
      ...engine.onPlayer(report(800_000), 750),
      ...engine.onPlayer(report(0, { videoId: videoOf(6) }), 1_000),
      ...engine.tick(10_000),
    ]

    expect(reports(cmds)).toStrictEqual([])
  })

  it('보낸 뒤 5,000ms 방송이 없어도 화면 변화 0이고 다시 보내지 않으며 다음 tick은 예정대로 — #72', () => {
    const { engine } = reportingHost()
    const before = engine.view(0)

    const sent = playOn(engine, 250, 5_000)

    expect(sent.map(({ at }) => at)).toStrictEqual([5_000])
    expect(causes(sent[0]?.cmds ?? [])).toStrictEqual(['tick'])
    expect(engine.view(4_999).host).toStrictEqual(before.host)
    expect(engine.view(4_999).notice).toBeNull()
  })

  it('끊긴 동안 넷플릭스에서 멈춰도 SEND 0, 재연결 맞춤 상태(방 PLAYING)에 seek(기준)·play → 도착 보고에 newhost 1회 — #73', () => {
    const { engine, roomFacts } = reportingHost()
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 1_000)

    const whileDown = [
      ...engine.onPlayer(report(725_500, { paused: true }), 1_500),
      ...engine.tick(6_000),
    ]
    engine.onRoom({ ...roomFacts, connection: 'ready' }, 8_000)
    const onState = engine.onSnapshot(
      snapshot(state(), 'resubscribed', 8_000),
      8_000,
    )
    const arrived = engine.onPlayer(report(732_100), 8_100)

    expect(reports(whileDown)).toStrictEqual([])
    expect(tabCmds(onState)).toStrictEqual([seek(732_000), PLAY])
    expect(reports(arrived)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('방장인 방 A가 지금 방이 아니게 되면 그동안 SEND 0·탭 명령 0, 다시 지금 방이 되면 맞춤 뒤 newhost — #74', () => {
    const { engine } = reportingHost()

    const hidden = [
      ...engine.setCurrent(false, 1_000),
      ...engine.onPlayer(report(30_000, { videoId: videoOf(4) }), 2_000),
      ...engine.tick(6_000),
    ]
    const shown = engine.setCurrent(true, 7_000)
    const landed = engine.onPlayer(report(0, { paused: true }), 8_000)
    const arrived = engine.onPlayer(report(732_100), 8_100)

    expect(hidden).toStrictEqual([])
    expect(shown).toStrictEqual([openTab(5)])
    expect(tabCmds(landed)).toStrictEqual([seek(732_000), PLAY])
    expect(reports(arrived)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('보고 중 방장 탭이 「다음 화」 없이 "81234569"를 보고하면 SEND 0·open-tab 0·other-episode·aligning — #77', () => {
    const { engine } = reportingHost()

    const cmds = engine.onPlayer(report(10_000, { videoId: videoOf(7) }), 1_000)

    expect(cmds).toStrictEqual([])
    expect(engine.view(1_000).me.video).toBe('other-episode')
    expect(engine.view(1_000).host?.phase).toBe('aligning')
  })

  it('77 뒤 탭 보고 "81234567" 700,000(기준 724,000)이면 seek 724,000 → 도착 보고에 newhost 1회 — #78', () => {
    const { engine } = reportingHost(state({ status: 'PAUSED' }))
    engine.onPlayer(report(10_000, { videoId: videoOf(7) }), 1_000)

    const back = engine.onPlayer(report(700_000, { paused: true }), 2_000)
    const arrived = engine.onPlayer(report(724_000, { paused: true }), 2_250)

    expect(back).toStrictEqual([seek(724_000)])
    expect(reports(arrived)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('방장·참가자 모두 방 상태를 가진 채 생기면 잠금 끔 1회, onReady마다 끔 1회, 켬은 0 — #79', () => {
    for (const host of [true, false]) {
      const { engine, created } = startEngine({ host })

      const firstReady = engine.onPlayer(READY, 1_000)
      const reloaded = engine.onPlayer(READY, 9_000)

      expect(created).toStrictEqual([lock(false)])
      expect(firstReady).toStrictEqual([lock(false)])
      expect(reloaded).toStrictEqual([lock(false)])
    }
  })

  it('방 PLAYING에서 방 상태를 받은 뒤 방장이 되면 role host·becameHostAtMs, 탭 명령 0, 다음 탭 보고에 newhost 1회, 잠금 켬 0 — #80', () => {
    const { engine, roomFacts } = alignedEngine(state())

    const became = engine.onRoom({ ...roomFacts, amHost: true }, 1_000)
    const next = engine.onPlayer(report(725_100), 1_100)

    expect(became).toStrictEqual([])
    expect(engine.view(1_000).role).toBe('host')
    expect(engine.view(1_000).host?.becameHostAtMs).toBe(1_000)
    expect(reports(next)).toMatchObject([{ seq: 1, cause: 'newhost' }])
    expect(locks([...became, ...next])).toStrictEqual([])
  })

  it('방 상태 없이 생긴 엔진이 참가자 방 상태를 받은 뒤 도중에 방장이 되면 잠금 끔 1회뿐, becameHostAtMs 기록 — #80', () => {
    const { engine, created } = startBeforeRoomState()

    const entered = [
      ...created,
      ...engine.onRoom(facts(), 0),
      ...engine.onSnapshot(snapshot(state()), 0),
      ...engine.onPlayer(report(AT_12_04), 0),
    ]
    const promoted = [
      ...engine.onRoom(facts({ amHost: true }), 1_000),
      ...engine.onPlayer(report(725_000), 1_000),
    ]

    expect(locks(entered)).toStrictEqual([false])
    expect(locks(promoted)).toStrictEqual([])
    expect(causes(promoted)).toStrictEqual(['newhost'])
    expect(engine.view(1_000).host?.becameHostAtMs).toBe(1_000)
  })

  it('보고 중(바뀜 묶음·tick 예약) 방장이 아니게 되면 그 뒤 SEND 0·맞춤 명령 0, host null, 실패 표시 없음 — #81', () => {
    const { engine, roomFacts } = reportingHost()
    engine.onPlayer(report(725_000, { paused: true }), 1_000)
    // 250ms 안의 바뀜 — 묶음으로 남는다.
    engine.onPlayer(report(725_000), 1_100)

    const demoted = engine.onRoom({ ...roomFacts, amHost: false }, 1_150)
    const after = [...engine.tick(1_250), ...engine.tick(6_000)]

    expect(demoted).toStrictEqual([])
    expect(reports(after)).toStrictEqual([])
    expect(engine.view(6_000).host).toBeNull()
    expect(engine.view(6_000).notice).toBeNull()
  })

  it('첫 보고 맞춤 중(seek 낸 뒤) 방장이 아니게 되면 2,000ms가 지나도 맞춤 명령·SEND 0 — #81', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(600_000), 500)
    const aligning = engine.onRoom({ ...roomFacts, amHost: true }, 1_000)

    const demoted = engine.onRoom({ ...roomFacts, amHost: false }, 1_500)
    const after = [
      ...engine.onPlayer(report(600_000), 3_500),
      ...engine.tick(4_000),
    ]

    expect(aligning).toStrictEqual([seek(725_000)])
    expect(demoted).toStrictEqual([])
    expect(reports(after)).toStrictEqual([])
    expect(engine.view(4_000).host).toBeNull()
  })

  it('방 상태 없이 생긴 엔진이 처음 받은 방 상태에서 방장이면 잠금 끔 1회·GET 1회, 맞춤 뒤 newhost 1회, becameHostAtMs null — playing 참·거짓 — #131', () => {
    for (const status of ['PLAYING', 'PAUSED'] as const) {
      const { engine, created } = startBeforeRoomState()

      const cmds = [
        ...created,
        ...engine.onPlayer(READY, 0),
        ...engine.onRoom(
          facts({ amHost: true, connection: 'subscribing' }),
          100,
        ),
        ...engine.onRoom(facts({ amHost: true }), 200),
        ...engine.onSnapshot(snapshot(state({ status }), 'watch', 200), 200),
        ...engine.onPlayer(
          report(AT_12_04, { paused: status !== 'PLAYING' }),
          300,
        ),
      ]

      expect(locks(cmds)).toStrictEqual([false])
      expect(cmds.filter((cmd) => cmd.to === 'rest')).toStrictEqual([GET_SYNC])
      expect(causes(cmds)).toStrictEqual(['newhost'])
      expect(engine.view(300).role).toBe('host')
      expect(engine.view(300).host?.becameHostAtMs).toBeNull()
    }
  })

  it('보고 중 방장은 자기 pause 보고의 메아리 v+1·seek 방송 v+2 870,000에 탭 명령 0, 기준만 고친다 — #142', () => {
    const { engine } = reportingHost()
    engine.onPlayer(report(725_000, { paused: true }), 1_000)

    const cmds = [
      ...engine.applyState(
        state({
          syncVersion: V + 1,
          status: 'PAUSED',
          positionMs: 725_000,
          cause: 'pause',
        }),
        'broadcast',
        1_100,
      ),
      ...engine.applyState(
        state({ syncVersion: V + 2, positionMs: 870_000, cause: 'seek' }),
        'broadcast',
        1_200,
      ),
    ]

    expect(tabCmds(cmds)).toStrictEqual([])
    expect(engine.view(1_200).room?.referenceMs).toBe(870_000)
  })

  it('보고 중 탭 멈춤·다시 재생·+60,000 이동은 n을 기다리지 않고 그 보고에 pause PAUSED·play PLAYING·seek를 1회씩, 탭 명령 0 — #143', () => {
    const { engine } = reportingHost()
    engine.onPlayer(report(725_000), 1_000)

    const paused = engine.onPlayer(report(726_000, { paused: true }), 2_000)
    const played = engine.onPlayer(report(726_000), 3_000)
    const moved = engine.onPlayer(report(787_000), 4_000)

    expect(reports(paused)).toMatchObject([
      { cause: 'pause', status: 'PAUSED' },
    ])
    expect(reports(played)).toMatchObject([
      { cause: 'play', status: 'PLAYING' },
    ])
    expect(reports(moved)).toMatchObject([{ cause: 'seek', status: 'PLAYING' }])
    expect(tabCmds([...paused, ...played, ...moved])).toStrictEqual([])
  })

  it('PREPARING 방에서 방장이 처음 재생하면 그 보고에 play PLAYING 1회 — #143', () => {
    const { engine } = reportingHost(
      state({ status: 'PREPARING', positionMs: 0 }),
    )

    const played = engine.onPlayer(report(0), 1_000)

    expect(reports(played)).toMatchObject([
      { cause: 'play', status: 'PLAYING', positionMs: 0 },
    ])
  })

  it('버퍼링이 900ms 만에 끝나면 SEND 0, 1,000ms를 넘게 이어지면 1,250ms 보고에 buffer BUFFERING·끝나면 play PLAYING 1회 — #144', () => {
    const short = reportingHost().engine
    const long = reportingHost().engine
    const stuck = report(725_000, { buffering: true })

    const shortCmds = [
      ...[1_000, 1_250, 1_500, 1_750].flatMap((t) => short.onPlayer(stuck, t)),
      ...short.onPlayer(report(725_150), 1_900),
    ]
    const at2000 = [1_000, 1_250, 1_500, 1_750, 2_000].flatMap((t) =>
      long.onPlayer(stuck, t),
    )
    const at2250 = long.onPlayer(stuck, 2_250)
    const ended = long.onPlayer(report(725_000), 3_500)

    expect(reports(shortCmds)).toStrictEqual([])
    expect(reports(at2000)).toStrictEqual([])
    expect(reports(at2250)).toMatchObject([
      { cause: 'buffer', status: 'BUFFERING' },
    ])
    expect(reports(ended)).toMatchObject([{ cause: 'play', status: 'PLAYING' }])
  })

  it('seeking·buffering 참 2,000ms 뒤 seeking 거짓·+60,000·buffering 거짓이면 buffer 0, seek 1회 — #145', () => {
    const { engine } = reportingHost()
    engine.onPlayer(report(725_000), 1_000)

    const seeking = [1_250, 1_500, 2_000, 2_500, 3_000].flatMap((t) =>
      engine.onPlayer(report(785_000, { seeking: true, buffering: true }), t),
    )
    const landed = engine.onPlayer(report(785_250), 3_250)

    expect(reports(seeking)).toStrictEqual([])
    expect(causes(landed)).toStrictEqual(['seek'])
  })

  it('광고(위치 0) 40,000ms 동안은 ad AD·positionMs 724,000, 광고 중 tick도 724,000, 끝나면 ad PLAYING 1회(seek 아님) — #146', () => {
    const { engine } = reportingHost()

    const started = engine.onPlayer(report(0, { adPlaying: true }), 250)
    const during: Cmd[] = []
    for (let t = 1_250; t <= 40_250; t += 1_000) {
      during.push(...engine.onPlayer(report(0, { adPlaying: true }), t))
    }
    const ended = engine.onPlayer(report(AT_12_04), 40_500)

    expect(reports(started)).toMatchObject([
      { cause: 'ad', status: 'AD', positionMs: 724_000 },
    ])
    expect(reports(during).length).toBeGreaterThan(0)
    expect(
      reports(during).every(
        (body) => body.cause === 'tick' && body.positionMs === 724_000,
      ),
    ).toBe(true)
    expect(reports(ended)).toMatchObject([{ cause: 'ad', status: 'PLAYING' }])
  })

  it('t=1,000 pause를 보낸 뒤 1,100 재생·1,200 +30,000이면 1,250에 마지막 탭 값으로 seek 1회 — #147', () => {
    const { engine } = reportingHost()
    const pause = engine.onPlayer(report(725_000, { paused: true }), 1_000)

    const batched = [
      ...engine.onPlayer(report(725_000), 1_100),
      ...engine.onPlayer(report(755_100), 1_200),
    ]
    const flushed = engine.tick(1_250)

    expect(causes(pause)).toStrictEqual(['pause'])
    expect(reports(batched)).toStrictEqual([])
    expect(reports(flushed)).toMatchObject([
      { cause: 'seek', status: 'PLAYING', positionMs: 755_150 },
    ])
  })

  it('t=0 PLAYING을 보낸 뒤 100 멈춤·200 재생이면 250에 보고 0, 다음 tick은 예정대로 t=5,000 — #174', () => {
    const { engine } = reportingHost()

    const flipped = [
      ...engine.onPlayer(report(724_100, { paused: true }), 100),
      ...engine.onPlayer(report(724_100), 200),
      ...engine.tick(250),
      ...engine.tick(4_999),
    ]
    const tick = engine.tick(5_000)

    expect(reports(flipped)).toStrictEqual([])
    expect(reports(tick)).toMatchObject([
      { seq: 2, cause: 'tick', status: 'PLAYING' },
    ])
  })

  it('t=1,000 pause를 보낸 뒤 1,100 재생·1,200 멈춤이면 1,250에 보고 0 — #174', () => {
    const { engine } = reportingHost()
    const pause = engine.onPlayer(report(725_000, { paused: true }), 1_000)

    const flipped = [
      ...engine.onPlayer(report(725_000), 1_100),
      ...engine.onPlayer(report(725_100, { paused: true }), 1_200),
      ...engine.tick(1_250),
      ...engine.tick(5_999),
    ]

    expect(causes(pause)).toStrictEqual(['pause'])
    expect(reports(flipped)).toStrictEqual([])
    expect(causes(engine.tick(6_000))).toStrictEqual(['tick'])
  })

  it('t=0 PLAYING을 보낸 뒤 100 멈춤·200 재생 +30,000이면 250에 seek PLAYING 1회, 100 멈춤·200 광고면 ad AD 1회(seek 아님) — #174', () => {
    const seekHost = reportingHost().engine
    const adHost = reportingHost().engine

    const moved = [
      ...seekHost.onPlayer(report(724_100, { paused: true }), 100),
      ...seekHost.onPlayer(report(754_100), 200),
      ...seekHost.tick(250),
    ]
    const ad = [
      ...adHost.onPlayer(report(724_100, { paused: true }), 100),
      ...adHost.onPlayer(report(0, { adPlaying: true }), 200),
      ...adHost.tick(250),
    ]

    expect(reports(moved)).toMatchObject([
      { cause: 'seek', status: 'PLAYING', positionMs: 754_150 },
    ])
    expect(reports(ad)).toMatchObject([
      { cause: 'ad', status: 'AD', positionMs: 724_100 },
    ])
  })

  it('1초 동안 탐색 바 끌기로 위치가 20번 뛰어도 SEND 4회 이하, 보고 간격 250ms 이상 — #147', () => {
    const { engine } = reportingHost()
    const sentAt: number[] = []

    for (let i = 0; i < 20; i += 1) {
      const t = 2_000 + i * 50
      const cmds = [
        ...engine.onPlayer(report(800_000 + i * 20_000), t),
        ...(t % 250 === 0 ? engine.tick(t) : []),
      ]
      if (reports(cmds).length > 0) sentAt.push(t)
    }

    expect(sentAt.length).toBeLessThanOrEqual(4)
    expect(
      sentAt.every((at, i) => i === 0 || at - (sentAt[i - 1] ?? 0) >= 250),
    ).toBe(true)
  })

  it('t=0 newhost 뒤 t=3,000 pause를 보내면 다음 tick은 t=8,000(5,000 아님) — #148', () => {
    const { engine } = reportingHost()
    engine.onPlayer(report(727_000, { paused: true }), 3_000)

    const ticks = [5_000, 7_999, 8_000].map((t) => ({
      t,
      sent: causes(engine.tick(t)),
    }))

    expect(ticks).toStrictEqual([
      { t: 5_000, sent: [] },
      { t: 7_999, sent: [] },
      { t: 8_000, sent: ['tick'] },
    ])
  })

  it('n 30,000에 보고한 뒤 t=1,000 방송 n 2,000이면 다음 tick t=3,000 — #149', () => {
    const { engine } = hostWithInterval(30_000)
    engine.applyState(
      state({
        syncVersion: V + 1,
        positionMs: 725_000,
        cause: 'interval',
        reportIntervalMs: 2_000,
      }),
      'broadcast',
      1_000,
    )

    expect(causes(engine.tick(2_999))).toStrictEqual([])
    expect(causes(engine.tick(3_000))).toStrictEqual(['tick'])
  })

  it('n 2,000에 보고한 뒤 t=1,000 방송 n 30,000이면 t=2,000(원래 예정)에 tick, 그 뒤 30,000마다 — #149', () => {
    const { engine } = hostWithInterval(2_000)
    engine.applyState(
      state({
        syncVersion: V + 1,
        positionMs: 725_000,
        cause: 'interval',
        reportIntervalMs: 30_000,
      }),
      'broadcast',
      1_000,
    )

    expect(causes(engine.tick(2_000))).toStrictEqual(['tick'])
    expect(causes(engine.tick(31_999))).toStrictEqual([])
    expect(causes(engine.tick(32_000))).toStrictEqual(['tick'])
  })

  it('reportIntervalMs 100은 1,000, 600,000은 60,000, 받은 적 없으면 5,000으로 센다 — #150', () => {
    const cases = [
      { n: 100, first: 1_000 },
      { n: 600_000, first: 60_000 },
      { n: null, first: 5_000 },
    ]

    for (const { n, first } of cases) {
      const { engine } = hostWithInterval(n)
      expect(causes(engine.tick(first - 1))).toStrictEqual([])
      expect(causes(engine.tick(first))).toStrictEqual(['tick'])
    }
  })

  it('방장 버전 3에서 newhost·tick·pause는 seq 1·2·3, hostVersion 3 → 방장이 바뀌었다 다시 방장(버전 5)이면 맞춤 뒤 newhost seq 1·hostVersion 5 — #151', () => {
    const { engine, roomFacts, created } = reportingHost()
    const tick = engine.tick(5_000)
    const pause = engine.onPlayer(report(729_000, { paused: true }), 5_250)

    engine.onRoom({ ...roomFacts, amHost: false, hostVersion: 4 }, 6_000)
    const back = [
      ...engine.onRoom({ ...roomFacts, amHost: true, hostVersion: 5 }, 7_000),
      ...engine.onPlayer(report(729_000, { paused: true }), 7_000),
    ]
    // 방 PLAYING인데 탭이 멈춰 있어 맞춤이 재생을 낸다 → 기준에 도착한 재생 보고에 newhost.
    const arrived = engine.onPlayer(report(731_100), 7_100)

    expect(
      reports([...created, ...tick, ...pause]).map(
        ({ seq, hostVersion, cause }) => ({ seq, hostVersion, cause }),
      ),
    ).toStrictEqual([
      { seq: 1, hostVersion: 3, cause: 'newhost' },
      { seq: 2, hostVersion: 3, cause: 'tick' },
      { seq: 3, hostVersion: 3, cause: 'pause' },
    ])
    expect(tabCmds(back)).toStrictEqual([seek(731_000), PLAY])
    expect(reports(arrived)).toMatchObject([
      { seq: 1, hostVersion: 5, cause: 'newhost' },
    ])
  })

  it('host-changed로 방장이 됐는데 탭이 3화 600,000이면 5화를 열고 → 5화 600,000 보고에 seek 기준 → 기준 ±1,000 보고에 newhost 1회(seq 1), 그 전 SEND 0 — #152', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(600_000, { videoId: videoOf(3) }), 500)

    const became = engine.onRoom(
      { ...roomFacts, amHost: true, hostVersion: 4 },
      1_000,
    )
    const landed = engine.onPlayer(report(600_000), 3_000)
    const arrived = engine.onPlayer(report(727_100), 3_100)

    expect(became).toStrictEqual([openTab(5)])
    expect(landed).toStrictEqual([seek(727_000)])
    expect(reports(arrived)).toMatchObject([
      { seq: 1, hostVersion: 4, cause: 'newhost' },
    ])
  })

  it('보고 중 끊긴 방장이 40초 뒤 resubscribed(amHost 참·hostVersion 그대로)로 돌아오면 탭 690,000에 seek 764,000 → 도착 보고에 newhost(seq 1·hostVersion 3) — #153', () => {
    const { engine, roomFacts } = reportingHost()
    engine.onRoom({ ...roomFacts, connection: 'reconnecting' }, 0)

    engine.onPlayer(report(690_000), 40_000)
    engine.onRoom(roomFacts, 40_000)
    const onState = engine.onSnapshot(
      snapshot(state({ positionMs: 764_000 }), 'resubscribed', 40_000),
      40_000,
    )
    const arrived = engine.onPlayer(report(764_100), 40_100)

    expect(tabCmds(onState)).toStrictEqual([seek(764_000)])
    expect(reports(arrived)).toMatchObject([
      { seq: 1, hostVersion: 3, cause: 'newhost' },
    ])
  })

  it('방 만든 방장 — 방 5화 0 PREPARING에 탭 720,000 재생이면 seek 0·pause → 0 근처 멈춤 보고에 newhost PAUSED 1회 — #154', () => {
    const { engine } = startEngine({ host: true })
    engine.onSnapshot(
      snapshot(state({ status: 'PREPARING', positionMs: 0 }), 'watch', 0),
      0,
    )

    const aligning = engine.onPlayer(report(720_000), 100)
    const arrived = engine.onPlayer(report(200, { paused: true }), 300)

    expect(aligning).toStrictEqual([seek(0), PAUSE])
    expect(reports(arrived)).toMatchObject([
      { seq: 1, cause: 'newhost', status: 'PAUSED' },
    ])
  })

  it('152에서 seek 뒤 탭 보고가 2,000ms 동안 600,000이면 2,000ms에 seek 다시 1회, SEND 0 — #155', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(600_000, { videoId: videoOf(3) }), 500)
    engine.onRoom({ ...roomFacts, amHost: true, hostVersion: 4 }, 1_000)
    engine.onPlayer(report(600_000), 3_000)

    const stuck = [3_250, 3_500, 4_000, 4_500, 4_750].flatMap((t) =>
      engine.onPlayer(report(600_000), t),
    )
    const retried = engine.onPlayer(report(600_000), 5_000)

    expect(stuck).toStrictEqual([])
    expect(retried).toStrictEqual([seek(729_000)])
  })

  it('맞춤 중 광고 보고가 오는 동안은 세지 않아 다시 보내지 않고, 광고 끝 뒤 도착 보고에 newhost — #155', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(600_000, { videoId: videoOf(3) }), 500)
    engine.onRoom({ ...roomFacts, amHost: true, hostVersion: 4 }, 1_000)
    engine.onPlayer(report(600_000), 3_000)

    const ads = [3_500, 4_500, 5_500, 6_500, 7_500].flatMap((t) =>
      engine.onPlayer(report(0, { adPlaying: true }), t),
    )
    const arrived = engine.onPlayer(report(731_100), 8_000)

    expect(ads).toStrictEqual([])
    expect(reports(arrived)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('152에서 seek 뒤 탭이 "81234569"로 바뀌면 2,000ms가 지나도 seek·재생 명령·open-tab·SEND 0, 방 영상이 돌아오면 3단계부터 맞춤 뒤 newhost — #175', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(600_000, { videoId: videoOf(3) }), 500)
    engine.onRoom({ ...roomFacts, amHost: true, hostVersion: 4 }, 1_000)
    engine.onPlayer(report(600_000), 3_000)

    const away = [
      ...[3_500, 5_000, 5_500, 7_500].flatMap((t) =>
        engine.onPlayer(report(10_000 + t, { videoId: videoOf(7) }), t),
      ),
      ...engine.tick(9_000),
    ]
    const awayView = engine.view(9_000)
    const back = engine.onPlayer(report(600_000), 9_500)
    const arrived = engine.onPlayer(report(733_600), 9_600)

    expect(away).toStrictEqual([])
    expect(awayView.me.video).toBe('other-episode')
    expect(awayView.host?.phase).toBe('aligning')
    expect(back).toStrictEqual([seek(733_500)])
    expect(reports(arrived)).toMatchObject([
      { seq: 1, hostVersion: 4, cause: 'newhost' },
    ])
  })

  it('방 만든 방장의 첫 탭 보고가 프리롤 광고면 pause만(seek 없음) → 광고 동안 명령 0 → 광고 끝 보고 500 재생에 2,000ms를 기다리지 않고 pause만 → 520 멈춤 보고에 newhost PAUSED 1회 — #186', () => {
    const { engine } = startEngine({ host: true })
    const room = state({ status: 'PREPARING', positionMs: 0 })
    engine.onSnapshot(snapshot(room, 'watch', 0), 0)
    engine.applyState(room, 'rest', 0)

    const first = engine.onPlayer(report(0, { adPlaying: true }), 100)
    const during = feed(engine, 350, 30_100, () => ({
      positionMs: 0,
      adPlaying: true,
    }))
    const adEnded = engine.onPlayer(report(500), 30_350)
    const arrived = engine.onPlayer(report(520, { paused: true }), 30_600)

    expect(first).toStrictEqual([PAUSE])
    expect(during).toStrictEqual([])
    expect(adEnded).toStrictEqual([PAUSE])
    expect(
      reports([...first, ...during, ...adEnded, ...arrived]),
    ).toMatchObject([{ seq: 1, cause: 'newhost', status: 'PAUSED' }])
  })

  it('152에서 seek 뒤 탭 보고가 계속 600,000 재생이면 2,000ms마다 seek 기준만 5회 다시 내고 그 뒤 명령·SEND 0, 기준 ±1,000 안 보고에 newhost 1회 — #187', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(report(600_000, { videoId: videoOf(3) }), 500)
    engine.onRoom({ ...roomFacts, amHost: true, hostVersion: 4 }, 1_000)
    const landed = engine.onPlayer(report(600_000), 3_000)

    const sent: { at: number; cmds: Cmd[] }[] = []
    for (let t = 3_250; t <= 30_000; t += 250) {
      const cmds = engine.onPlayer(report(600_000), t)
      if (cmds.length > 0) sent.push({ at: t, cmds })
    }
    const arrived = engine.onPlayer(report(AT_12_04 + 30_100), 30_100)

    expect(landed).toStrictEqual([seek(727_000)])
    expect(sent).toStrictEqual(
      [5_000, 7_000, 9_000, 11_000, 13_000].map((at) => ({
        at,
        cmds: [seek(AT_12_04 + at)],
      })),
    )
    expect(reports(arrived)).toMatchObject([
      { seq: 1, hostVersion: 4, cause: 'newhost' },
    ])
  })

  it('영상 없는 새 방장(me.video none)은 SEND 0·탭 명령 0·phase aligning, 탭 보고가 오면 맞춤부터 — #156', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.onPlayer(LOST, 500)

    const became = [
      ...engine.onRoom({ ...roomFacts, amHost: true, hostVersion: 4 }, 1_000),
      ...engine.tick(6_000),
    ]
    const phase = engine.view(6_000).host?.phase
    const back = engine.onPlayer(report(600_000, { paused: true }), 7_000)

    expect(became).toStrictEqual([])
    expect(phase).toBe('aligning')
    expect(back).toStrictEqual([seek(731_000), PLAY])
  })

  it('지금 방이 아닌 B에서 방장이 되면 그동안 SEND 0·탭 명령 0, B가 지금 방이 되면 맞춤 뒤 newhost — #157', () => {
    const { engine, roomFacts } = alignedEngine(state(), { current: false })

    const hidden = [
      ...engine.onRoom({ ...roomFacts, amHost: true, hostVersion: 4 }, 1_000),
      ...engine.onPlayer(report(725_000), 1_000),
      ...engine.tick(6_000),
    ]
    const phase = engine.view(6_000).host?.phase
    const shown = engine.setCurrent(true, 7_000)
    const arrived = engine.onPlayer(report(731_000), 7_000)

    expect(hidden).toStrictEqual([])
    expect(phase).toBe('idle')
    expect(shown).toStrictEqual([])
    expect(reports(arrived)).toMatchObject([{ seq: 1, cause: 'newhost' }])
  })

  it('보고 본문 — t=0 newhost 뒤 t=4,900 탭 보고 724,000 재생, t=5,000 tick 본문은 정해진 여덟 칸뿐 — #162', () => {
    const { engine } = reportingHost(state({ positionMs: 719_100 }))
    engine.onPlayer(report(724_000), 4_900)

    const cmds = engine.tick(5_000)

    expect(reports(cmds)).toStrictEqual([
      {
        type: 'report',
        seq: 2,
        hostVersion: 3,
        cowatchEpisodeId: 525,
        provider: 'NETFLIX',
        videoId: '81234567',
        netflixVideoId: '81234567',
        positionMs: 724_100,
        status: 'PLAYING',
        cause: 'tick',
      },
    ])
  })

  it('같은 방장의 엔진 둘(창 둘)은 따로 센다 — 하나가 seq 412까지 보낸 뒤 생긴 다른 하나는 맞춤 뒤 newhost seq 1 — #163', () => {
    const first = hostWithInterval(1_000).engine
    let last = 1
    for (let t = 1_000; t <= 411_000; t += 1_000) {
      const sent = reports(first.tick(t))
      last = sent[sent.length - 1]?.seq ?? last
    }

    const second = alignedEngine(state(), { host: true, at: 411_000 })

    expect(last).toBe(412)
    expect(reports(second.created)).toMatchObject([
      { seq: 1, cause: 'newhost' },
    ])
  })
})

describe('createSyncEngine — 방장 탭 못 찾음', () => {
  it('엔진이 생긴 직후 늦은 구독 player/lost 1회가 먼저 오면 기다리지 않고 none, SEND 0·phase aligning — 늦은 구독', () => {
    const { engine } = startEngine({ host: true })
    engine.onSnapshot(snapshot(state()), 0)
    expect(engine.view(0).me.video).toBe('finding')

    const cmds = [
      ...engine.onPlayer(LOST, 0),
      ...engine.tick(2_000),
      ...engine.tick(12_000),
    ]

    expect(engine.view(0).me.video).toBe('none')
    expect(engine.view(30_000).me.video).toBe('none')
    expect(reports(cmds)).toStrictEqual([])
    expect(engine.view(0).host?.phase).toBe('aligning')
  })

  it('못 찾음 중 lost를 거듭 받아도 탭 명령을 내지 않아 탭과 주고받기가 이어지지 않는다 — 늦은 구독', () => {
    const { engine } = startEngine({ host: true })
    engine.onSnapshot(snapshot(state()), 0)

    const cmds = [
      ...engine.onPlayer(LOST, 0),
      ...engine.onPlayer(LOST, 250),
      ...engine.applyState(
        state({ syncVersion: V + 1, positionMs: 870_000, cause: 'seek' }),
        'broadcast',
        500,
      ),
      ...engine.onPlayer(LOST, 500),
    ]

    expect(tabCmds(cmds)).toStrictEqual([])
    expect(engine.view(500).me.video).toBe('none')
  })

  it('못 찾음 뒤 탭이 다시 붙어 player/ready가 오면 잠금 끔 1회·finding, 첫 보고에 맞춤 뒤 newhost — 늦은 구독', () => {
    const { engine } = reportingHost()
    engine.onPlayer(LOST, 1_000)
    const lostVideo = engine.view(1_000).me.video

    const reattached = engine.onPlayer(READY, 1_500)
    const waiting = [...engine.tick(3_000), ...engine.tick(5_000)]
    const waitingVideo = engine.view(5_000).me.video
    const back = engine.onPlayer(report(729_250), 5_250)

    expect(lostVideo).toBe('none')
    expect(reattached).toStrictEqual([lock(false)])
    expect(waitingVideo).toBe('finding')
    expect(reports(waiting)).toStrictEqual([])
    expect(causes(back)).toStrictEqual(['newhost'])
    expect(engine.view(5_250).me.video).toBe('match')
  })

  it('방장이 다른 회차 탭을 연 뒤 방 회차 링크가 없으면 보고하지 않는다 — 링크 없음', () => {
    const { engine } = startEngine({ host: true })
    const noLink = state({ ott: null })
    engine.onSnapshot(snapshot(noLink), 0)
    engine.applyState(noLink, 'rest', 0)

    const cmds = [
      ...engine.onPlayer(report(30_000, { videoId: videoOf(4) }), 500),
      ...engine.tick(6_000),
    ]

    expect(cmds).toStrictEqual([])
    expect(engine.view(6_000).room?.link).toBe('missing')
  })

  it('6화로 회차가 바뀐 방송을 참가자로 받은 뒤 방장이 되면 6화를 연다 — 첫 보고 맞춤 1~4단계', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        status: 'PAUSED',
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      500,
    )
    engine.onPlayer(report(725_000), 11_000)

    const became = engine.onRoom({ ...roomFacts, amHost: true }, 12_000)

    expect(became).toStrictEqual([openTab(6)])
  })
})

describe('createSyncEngine — 건너뛰기 보고(SPEC-FDH-376 §4 케이스 4~6)', () => {
  const SKIP_INTRO = { type: 'player/skip-pressed', kind: 'intro' } as const

  it('4: 보고 중 방장이 오프닝 건너뛰기를 누른 뒤 1초에 이동하면 그 seek 보고에 skip intro, 다음 seek엔 없음', () => {
    const { engine } = reportingHost()
    engine.onPlayer(report(725_000), 1_000)

    expect(engine.onPlayer(SKIP_INTRO, 1_500)).toStrictEqual([])
    const skipped = engine.onPlayer(report(815_000), 2_500)
    const moved = engine.onPlayer(report(900_000), 3_500)

    expect(reports(skipped)).toMatchObject([{ cause: 'seek', skip: 'intro' }])
    expect(reports(moved)).toMatchObject([{ cause: 'seek' }])
    expect(reports(moved)[0]).not.toHaveProperty('skip')
  })

  it('5: 누른 뒤 3초가 넘어 나간 seek 보고엔 skip이 없다', () => {
    const { engine } = reportingHost()
    engine.onPlayer(report(725_000), 1_000)
    engine.onPlayer(SKIP_INTRO, 1_000)

    const moved = engine.onPlayer(report(816_250), 4_250)

    expect(reports(moved)).toMatchObject([{ cause: 'seek' }])
    expect(reports(moved)[0]).not.toHaveProperty('skip')
  })

  it('6: 참가자가 받은 skip-pressed는 버린다 — 보고 없음', () => {
    const { engine } = alignedEngine(state())

    const cmds = [
      ...engine.onPlayer(SKIP_INTRO, 250),
      ...engine.onPlayer(report(900_000), 500),
    ]

    expect(reports(cmds)).toStrictEqual([])
  })
})
