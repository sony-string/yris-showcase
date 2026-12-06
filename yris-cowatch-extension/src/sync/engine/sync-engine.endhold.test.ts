import { describe, expect, it } from 'vitest'
import { END_HOLD_MS } from '@/sync/engine/sync-engine'
import {
  DURATION_MS,
  GET_TITLE,
  PAUSE,
  PLAY,
  V,
  alignedEngine,
  causes,
  feed,
  onEpisode,
  openTab,
  report,
  reports,
  seek,
  snapshot,
  startEngine,
  state,
  tabCmds,
  title,
  videoOf,
} from '@/sync/engine/test-fixtures'

// SPEC-FDH-233-sync-engine §2 「회차 끝 대기」 · 케이스 176~182. 마지막 회차가 아니면 내 영상이 끝 1초
// 전에 닿을 때 멈추고 「다음 화로」까지 붙잡는다. 내 `durationMs` 1,485,000 → 선 1,484,000.

const LINE = DURATION_MS - END_HOLD_MS
const FINAL = { ...onEpisode(12), finalEpisode: true }
/** 6화 길이(케이스 181) — 선 1,439,000, 「다음 화」 지점 1,296,000. */
const SIX_DURATION_MS = 1_440_000
const onSix = (positionMs: number) =>
  report(positionMs, {
    videoId: videoOf(6),
    durationMs: SIX_DURATION_MS,
  })

/** 방 5화 PLAYING 1,478,000(t=0)에 맞춘 참가자 — 기준 = 1,478,000 + t(방장 영상이 더 김). */
function participantNearEnd() {
  return alignedEngine(state({ positionMs: 1_478_000 }))
}

/** 케이스 176 — t=4,000(기준 1,482,000)에 선에 닿아 멈추고 t=4,250 멈춘 보고를 보낸 참가자. */
function heldParticipant() {
  const started = participantNearEnd()
  const { engine } = started
  engine.onPlayer(report(LINE), 4_000)
  engine.onPlayer(report(LINE, { paused: true }), 4_250)
  return started
}

/** 방 5화 PLAYING 1,480,000에서 t=0에 `newhost`(seq 1)를 보내고 보고 중인 방장. */
function hostNearEnd() {
  return alignedEngine(state({ positionMs: 1_480_000 }), { host: true })
}

/** 케이스 179 — t=4,000에 선에 닿아 멈추고 t=4,250 멈춘 보고(`pause` SEND)를 보낸 방장. */
function heldHost() {
  const started = hostNearEnd()
  const { engine } = started
  engine.onPlayer(report(LINE), 4_000)
  engine.onPlayer(report(LINE, { paused: true }), 4_250)
  return started
}

describe('createSyncEngine — 회차 끝 대기', () => {
  it('기준 1,482,000에 참가자 보고 1,484,000 재생 중이면 player/pause 1회, 멈춘 보고엔 명령 0, waitingNext 참·syncNeeded 거짓 — #176', () => {
    const { engine } = participantNearEnd()

    const before = feed(engine, 250, 3_750, (t) => ({
      positionMs: 1_480_000 + t,
    }))
    const beforeView = engine.view(3_750).me
    const atLine = engine.onPlayer(report(LINE), 4_000)
    const after = engine.onPlayer(report(LINE, { paused: true }), 4_250)
    const view = engine.view(4_250).me

    expect(before).toStrictEqual([])
    expect(beforeView.waitingNext).toBe(false)
    expect(atLine).toStrictEqual([PAUSE])
    expect(after).toStrictEqual([])
    expect(view.waitingNext).toBe(true)
    expect(view.syncNeeded).toBe(false)
    expect(view.diffMs).toBeNull()
  })

  it('176 뒤 넷플릭스에서 재생해 보고 1,484,250 재생 중이면 player/pause 다시 1회, play·seek 0 — #177', () => {
    const { engine } = heldParticipant()

    const played = engine.onPlayer(report(1_484_250), 6_000)
    const paused = engine.onPlayer(report(1_484_250, { paused: true }), 6_250)

    expect(played).toStrictEqual([PAUSE])
    expect(paused).toStrictEqual([])
    expect(engine.view(6_250).me.waitingNext).toBe(true)
  })

  it('176 뒤 방 play 방송이 와도 player/play 0 — 붙잡힌 채 둔다 — #177', () => {
    const { engine } = heldParticipant()

    const cmds = engine.applyState(
      state({ syncVersion: V + 1, positionMs: 1_482_500, cause: 'play' }),
      'broadcast',
      4_500,
    )

    expect(cmds).toStrictEqual([])
    expect(engine.view(4_500).me.waitingNext).toBe(true)
  })

  it('방 PAUSED 1,484,500에 붙잡힌 채 1,400,000으로 뒤로 가면 명령 0·waitingNext 거짓, 다시 1,484,000에 닿으면 seek 없이 player/pause 1회 — #178', () => {
    // 방장도 끝 대기로 1,484,500에서 멈춘 방.
    const { engine } = alignedEngine(
      state({ status: 'PAUSED', positionMs: 1_484_500 }),
    )
    const held = engine.onPlayer(report(LINE, { paused: true }), 500)
    const heldView = engine.view(500).me.waitingNext

    const back = [
      ...engine.onPlayer(report(1_400_000, { paused: true }), 1_000),
      ...engine.onPlayer(report(1_400_000), 1_250),
      ...engine.onPlayer(report(1_483_750), 85_000),
    ]
    const released = engine.view(85_000).me.waitingNext
    const again = engine.onPlayer(report(LINE), 85_250)
    const againView = engine.view(85_250).me.waitingNext
    // 방 위치 P(1,484,500)를 넘은 재생 보고도 멈춘 위치 규칙(seek P)보다 끝 대기가 먼저다.
    engine.onPlayer(report(LINE, { paused: true }), 85_500)
    const pastP = engine.onPlayer(report(1_484_600), 86_000)

    expect(held).toStrictEqual([])
    expect(heldView).toBe(true)
    expect(back).toStrictEqual([])
    expect(released).toBe(false)
    expect(again).toStrictEqual([PAUSE])
    expect(againView).toBe(true)
    expect(pastP).toStrictEqual([PAUSE])
  })

  it('보고 중 방장 탭 보고 1,484,000 재생 중이면 player/pause 1회, 멈춘 보고에 SEND status PAUSED·cause pause 1회, canNext 참 그대로 — #179', () => {
    const { engine } = hostNearEnd()

    const atLine = engine.onPlayer(report(LINE), 4_000)
    const paused = engine.onPlayer(report(LINE, { paused: true }), 4_250)
    const host = engine.view(4_250).host

    expect(tabCmds(atLine)).toStrictEqual([PAUSE])
    expect(reports(atLine)).toStrictEqual([])
    expect(tabCmds(paused)).toStrictEqual([])
    expect(reports(paused)).toMatchObject([
      {
        seq: 2,
        status: 'PAUSED',
        cause: 'pause',
        cowatchEpisodeId: 525,
        positionMs: LINE,
      },
    ])
    expect(host?.phase).toBe('reporting')
    expect(host?.canNext).toBe(true)
    expect(host?.nextAtMs).toBe(1_336_500)
  })

  it('179 뒤 방장이 재생하면 player/pause 다시 1회, 되돌린 재생은 보고하지 않아 play 0, 다음 tick은 PAUSED — #179', () => {
    const { engine } = heldHost()

    const played = engine.onPlayer(report(LINE), 6_000)
    const paused = engine.onPlayer(report(1_484_250, { paused: true }), 6_250)
    const ticked = engine.tick(9_250)

    expect(tabCmds(played)).toStrictEqual([PAUSE])
    expect(reports([...played, ...paused])).toStrictEqual([])
    expect(reports(ticked)).toMatchObject([
      { seq: 3, cause: 'tick', status: 'PAUSED' },
    ])
    expect(engine.view(9_250).host?.canNext).toBe(true)
  })

  it('종료 회차 12화는 참가자·방장 모두 player/pause 0으로 끝까지 재생하고, 방장은 끝에 SEND ENDED·pause 1회 — #180', () => {
    const participant = alignedEngine(
      state({ ...FINAL, positionMs: 1_480_000 }),
    ).engine
    const host = alignedEngine(state({ ...FINAL, positionMs: 1_480_000 }), {
      host: true,
    }).engine
    const playing = (t: number) => ({
      positionMs: 1_480_000 + t,
      videoId: videoOf(12),
    })
    const ended = report(DURATION_MS, {
      videoId: videoOf(12),
      paused: true,
      ended: true,
    })

    const toEnd = [
      ...feed(participant, 3_750, 5_000, playing),
      ...participant.onPlayer(ended, 5_000),
    ]
    const hostToEnd = feed(host, 3_750, 4_750, playing)
    const hostEnded = host.onPlayer(ended, 5_000)

    expect(tabCmds(toEnd)).toStrictEqual([])
    expect(tabCmds([...hostToEnd, ...hostEnded])).toStrictEqual([])
    expect(reports(hostToEnd)).toStrictEqual([])
    expect(reports(hostEnded)).toMatchObject([
      { status: 'ENDED', cause: 'pause', cowatchEpisodeId: 532 },
    ])
    expect(host.view(5_000).host?.canNext).toBe(false)
  })

  it('179 뒤 「다음 화로」 → 6화 열림·episode 보고 → 6화 방송 뒤 6화 보고 1,300,000 재생 중에 player/pause 0, canNext는 6화 길이로(1,296,000부터) 참 — #181', () => {
    const { engine } = heldHost()

    const asked = engine.act({ a: 'nextEpisode' }, 5_000)
    const opened = engine.onTitle(title(), 5_100)
    const landed = engine.onPlayer(onSix(0), 6_000)
    const broadcast = engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      6_000,
    )
    const watching = [
      ...engine.onPlayer(onSix(250), 6_250),
      ...engine.onPlayer(onSix(1_300_000), 6_500),
    ]
    const host = engine.view(6_500).host
    // 새 회차의 선(1,439,000)에서는 다시 붙잡는다.
    const atSixLine = engine.onPlayer(onSix(1_439_000), 145_500)

    expect(asked).toStrictEqual([GET_TITLE])
    expect(opened).toStrictEqual([openTab(6)])
    expect(tabCmds(landed)).toStrictEqual([])
    expect(causes(landed)).toStrictEqual(['episode'])
    expect(broadcast).toStrictEqual([])
    expect(tabCmds(watching)).toStrictEqual([])
    expect(host?.nextAtMs).toBe(1_296_000)
    expect(host?.canNext).toBe(true)
    expect(tabCmds(atSixLine)).toStrictEqual([PAUSE])
  })

  it('176 뒤 같은 episode 방송이면 6화를 열고 풀린다 — 6화 보고 0 재생에 player/pause 0, waitingNext 거짓 — #181', () => {
    const { engine } = heldParticipant()

    const opened = engine.applyState(
      state({
        ...onEpisode(6),
        syncVersion: V + 1,
        positionMs: 0,
        cause: 'episode',
      }),
      'broadcast',
      6_000,
    )
    const releasedOnOpen = engine.view(6_000).me.waitingNext
    const landed = engine.onPlayer(onSix(0), 7_000)
    const beforeLine = engine.onPlayer(onSix(1_438_999), 1_444_999)
    const atSixLine = engine.onPlayer(onSix(1_439_000), 1_445_000)

    expect(opened).toStrictEqual([openTab(6)])
    expect(releasedOnOpen).toBe(false)
    expect(landed).toStrictEqual([])
    expect(engine.view(7_000).me.waitingNext).toBe(false)
    expect(beforeLine).toStrictEqual([])
    expect(atSixLine).toStrictEqual([PAUSE])
  })

  it('durationMs 0·첫 탭 보고 전·광고 중 1,484,500·지금 방 아닌 B의 1,484,000이면 넷 다 player/pause 0, waitingNext 거짓 — #182', () => {
    const zero = participantNearEnd().engine
    const finding = startEngine().engine
    finding.onSnapshot(snapshot(state({ positionMs: LINE + 500 })), 0)
    finding.applyState(state({ positionMs: LINE + 500 }), 'rest', 0)
    const adParticipant = participantNearEnd().engine
    const adHost = hostNearEnd().engine
    const hidden = alignedEngine(state({ positionMs: 1_480_000 }), {
      current: false,
    }).engine
    const hiddenHost = alignedEngine(state({ positionMs: 1_480_000 }), {
      host: true,
      current: false,
    }).engine

    const cmds = [
      ...zero.onPlayer(report(1_484_500, { durationMs: 0 }), 4_500),
      ...finding.tick(4_500),
      ...adParticipant.onPlayer(report(1_484_500, { adPlaying: true }), 4_500),
      ...adHost.onPlayer(report(1_484_500, { adPlaying: true }), 4_500),
      ...hidden.onPlayer(report(LINE), 4_000),
      ...hiddenHost.onPlayer(report(LINE), 4_000),
    ]

    expect(tabCmds(cmds)).toStrictEqual([])
    expect(finding.view(4_500).me.video).toBe('finding')
    for (const engine of [zero, finding, adParticipant]) {
      expect(engine.view(4_500).me.waitingNext).toBe(false)
    }
    expect(hidden.view(4_000).me.waitingNext).toBe(false)
  })

  it('전체 칸이 빈 동안(종료 회차인지 모름)은 선 안 재생 보고에도 붙잡지 않는다 — 끝 대기 종료 회차 모름', () => {
    const { engine } = startEngine()
    engine.onSnapshot(snapshot(state({ positionMs: 1_480_000 })), 0)
    engine.onPlayer(report(1_480_000), 0)

    const cmds = engine.onPlayer(report(1_484_500), 4_500)

    expect(engine.view(4_500).room).toBeNull()
    expect(tabCmds(cmds)).toStrictEqual([])
    expect(engine.view(4_500).me.waitingNext).toBe(false)
  })
})

describe('createSyncEngine — 회차 끝 대기와 다른 규칙의 순서', () => {
  it('5초 넘게 앞서 선에 닿으면 앞섬 되돌림이 먼저 — seek(기준)만, pause 0, waitingNext 거짓 — 끝 대기 순서', () => {
    const { engine } = alignedEngine(state({ positionMs: 1_470_000 }))

    const cmds = engine.onPlayer(report(LINE + 200), 4_000)

    expect(cmds).toStrictEqual([seek(1_474_000)])
    expect(engine.view(4_000).me.aheadCorrectedAtMs).toBe(4_000)
    expect(engine.view(4_000).me.waitingNext).toBe(false)
  })

  it('방장이 선 안(PAUSED 1,484,500)에서 멈춘 방에 들어오면 전체 맞춤이 seek 1,484,000·pause로 끝나고 alignedAtMs 없음 — 끝 대기 순서', () => {
    const { engine } = startEngine()
    const room = state({ status: 'PAUSED', positionMs: 1_484_500 })
    engine.onSnapshot(snapshot(room), 0)
    engine.applyState(room, 'rest', 0)

    const cmds = engine.onPlayer(report(600_000), 500)

    expect(cmds).toStrictEqual([seek(LINE), PAUSE])
    expect(engine.view(500).me.waitingNext).toBe(true)
    expect(engine.view(500).me.alignedAtMs).toBeNull()
  })

  it('방이 흐르는데 기준이 내 영상 끝을 넘었으면(내 회차가 더 짧음) 끝 너머로 seek하지 않고 선으로 가서 멈춘다 — play 0 — 끝 대기 순서', () => {
    const { engine } = startEngine()
    const room = state({ positionMs: 1_490_000 })
    engine.onSnapshot(snapshot(room), 0)
    engine.applyState(room, 'rest', 0)

    const cmds = engine.onPlayer(report(1_470_000), 500)

    expect(cmds).toStrictEqual([seek(LINE), PAUSE])
    expect(engine.view(500).me.waitingNext).toBe(true)
  })

  it('176 뒤 방장 seek 방송(1,400,000)이 오면 끝 대기를 풀고 seek·play로 따라간다 — 끝 대기 순서', () => {
    const { engine } = heldParticipant()

    const cmds = engine.applyState(
      state({ syncVersion: V + 1, positionMs: 1_400_000, cause: 'seek' }),
      'broadcast',
      5_000,
    )

    expect(cmds).toStrictEqual([seek(1_400_000), PLAY])
    expect(engine.view(5_000).me.waitingNext).toBe(false)
  })

  it('176 뒤 방장이 되면 멈춘 채 첫 보고 맞춤에 도착해 newhost PAUSED 1회, 재생 명령 0 — 끝 대기 순서', () => {
    const { engine, roomFacts } = heldParticipant()

    const became = engine.onRoom({ ...roomFacts, amHost: true }, 5_000)
    const first = engine.onPlayer(report(LINE, { paused: true }), 5_250)

    expect(tabCmds([...became, ...first])).toStrictEqual([])
    expect(reports(first)).toMatchObject([
      { seq: 1, cause: 'newhost', status: 'PAUSED' },
    ])
  })
})
