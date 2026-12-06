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
  state,
  tabCmds,
  title,
  videoOf,
} from '@/sync/engine/test-fixtures'
import type { Cmd } from '@/sync/engine/types'

// 통합 결정 2 · SPEC-FDH-233-sync-engine 케이스 183~185 — 뒤에 둔 방의 회차 열기를 패널이 다시 보일
// 때까지 미룬다. 패널이 숨은 동안(`setPanelVisible(false)`) 방 회차가 바뀌어도 `open-tab`(짝 탭을 앞으로
// 가져옴)을 내지 않고, 다시 보이면 마지막 방 회차를 한 번 연 뒤 그 회차 보고로 맞춘다.

const LINE = DURATION_MS - END_HOLD_MS

/** n화로 넘어간 방송 — `cause` episode, 0에서 멈춤(케이스 26과 같은 모양). */
function toEpisode(n: number, syncVersion: number) {
  return state({
    ...onEpisode(n),
    syncVersion,
    status: 'PAUSED',
    positionMs: 0,
    cause: 'episode',
  })
}

const onEp = (n: number) => ({ videoId: videoOf(n) })

describe('createSyncEngine — 뒤에 둔 방의 회차 열기', () => {
  it('패널이 숨은 동안 6화 episode 방송이 오면 open-tab 0(10,000ms 넘게 지나도), 다시 보이면 6화 open-tab 1회 뒤 6화 보고에 seek 0·pause — #183', () => {
    const { engine } = alignedEngine(state())

    const hidden = [
      ...engine.setPanelVisible(false, 500),
      ...engine.applyState(toEpisode(6, V + 1), 'broadcast', 1_000),
      ...engine.onPlayer(report(725_000), 1_250),
      ...engine.tick(1_500),
      ...engine.tick(12_000),
    ]
    const videoWhileHidden = engine.view(12_000).me.video
    const shown = engine.setPanelVisible(true, 13_000)
    const videoOnShow = engine.view(13_000).me.video
    const afterShow = engine.tick(13_250)
    const landed = engine.onPlayer(report(1_200, onEp(6)), 15_000)

    expect(hidden).toStrictEqual([])
    expect(videoWhileHidden).toBe('other-episode')
    expect(shown).toStrictEqual([openTab(6)])
    expect(videoOnShow).toBe('finding')
    expect(afterShow).toStrictEqual([])
    expect(landed).toStrictEqual([seek(0), PAUSE])
    expect(engine.view(15_000).me.video).toBe('match')
  })

  it('숨은 동안 회차가 6화 → 7화로 두 번 바뀌면 보일 때 마지막 7화만 open-tab 1회, 그 뒤 tick에 다시 열지 않는다 — #184', () => {
    const { engine } = alignedEngine(state())

    const hidden = [
      ...engine.setPanelVisible(false, 500),
      ...engine.applyState(toEpisode(6, V + 1), 'broadcast', 1_000),
      ...engine.applyState(toEpisode(7, V + 2), 'broadcast', 2_000),
      ...engine.tick(5_000),
    ]
    const shown = engine.setPanelVisible(true, 6_000)
    const afterShow = [
      ...engine.tick(6_250),
      ...engine.onPlayer(report(725_000), 6_500),
      ...engine.tick(17_000),
    ]

    expect(hidden).toStrictEqual([])
    expect(shown).toStrictEqual([openTab(7)])
    expect(afterShow).toStrictEqual([])
  })

  it('숨은 동안 6화로 갔다가 탭이 보던 5화로 돌아오면 그 자리 맞춤(멈춤)만 하고, 보일 때 open-tab 0 — #184', () => {
    const { engine } = alignedEngine(state())

    const toSix = [
      ...engine.setPanelVisible(false, 500),
      ...engine.applyState(toEpisode(6, V + 1), 'broadcast', 1_000),
    ]
    // 5화 726,000에서 멈춘 방 — 탭(724,000 + 2,000 = 726,000)은 seek 없이 멈춘다.
    const backToFive = engine.applyState(
      state({
        syncVersion: V + 2,
        status: 'PAUSED',
        positionMs: 726_000,
        cause: 'episode',
      }),
      'broadcast',
      2_000,
    )
    const shown = engine.setPanelVisible(true, 6_000)

    expect(toSix).toStrictEqual([])
    expect(backToFive).toStrictEqual([PAUSE])
    expect(shown).toStrictEqual([])
  })

  it('숨은 동안 회차 끝 대기 중 6화로 넘어가고 seek 방송이 와도 5화 탭에 seek·재생·멈춤 0, 보이면 6화 open-tab만 낸 뒤 6화 보고에 seek 45,000·play — #185', () => {
    // 케이스 176 — 5화 PLAYING 1,478,000(t=0)에 맞춘 참가자가 t=4,000에 선에 닿아 멈췄다.
    const { engine } = alignedEngine(state({ positionMs: 1_478_000 }))
    engine.onPlayer(report(LINE), 4_000)
    engine.onPlayer(report(LINE, { paused: true }), 4_250)
    const heldBefore = engine.view(4_250).me.waitingNext

    const hidden = [
      ...engine.setPanelVisible(false, 5_000),
      // 방장이 「다음 화로」 — 6화 0부터 재생.
      ...engine.applyState(
        state({
          ...onEpisode(6),
          syncVersion: V + 1,
          positionMs: 0,
          cause: 'episode',
        }),
        'broadcast',
        6_000,
      ),
      // 방장이 6화 30,000으로 옮김 — 맞춤이 필요하지만 탭은 아직 5화다.
      ...engine.applyState(
        state({
          ...onEpisode(6),
          syncVersion: V + 2,
          positionMs: 30_000,
          cause: 'seek',
        }),
        'broadcast',
        7_000,
      ),
      ...engine.onPlayer(report(LINE, { paused: true }), 7_250),
      ...engine.tick(20_000),
    ]
    const waitingWhileHidden = engine.view(20_000).me.waitingNext
    const shown = engine.setPanelVisible(true, 20_000)
    // 기준 = 30,000 + (22,000 − 7,000) = 45,000.
    const landed = engine.onPlayer(
      report(0, { ...onEp(6), paused: true }),
      22_000,
    )

    expect(heldBefore).toBe(true)
    expect(hidden).toStrictEqual([])
    expect(waitingWhileHidden).toBe(false)
    expect(shown).toStrictEqual([openTab(6)])
    expect([...shown, ...landed]).toStrictEqual([
      openTab(6),
      seek(45_000),
      PLAY,
    ])
  })

  it('숨은 동안 새 방장이 되었는데 탭이 옛 회차면 open-tab·SEND 0, 보이면 6화를 열고 6화 도착 보고에 newhost — #183 방장 첫 보고 맞춤', () => {
    const { engine, roomFacts } = alignedEngine(state())
    engine.setPanelVisible(false, 200)
    engine.applyState(toEpisode(6, V + 1), 'broadcast', 500)
    engine.onPlayer(report(725_000), 11_000)

    const became = [
      ...engine.onRoom({ ...roomFacts, amHost: true }, 12_000),
      ...engine.tick(15_000),
    ]
    const phaseWhileHidden = engine.view(15_000).host?.phase
    const shown = engine.setPanelVisible(true, 16_000)
    const landed = engine.onPlayer(
      report(0, { ...onEp(6), paused: true }),
      17_000,
    )

    expect(became).toStrictEqual([])
    expect(phaseWhileHidden).toBe('aligning')
    expect(shown).toStrictEqual([openTab(6)])
    expect(tabCmds(landed)).toStrictEqual([])
    expect(causes(landed)).toStrictEqual(['newhost'])
  })

  it('패널이 숨어도 보고 중 방장의 n초 tick 보고는 이어진다 — 통합 결정 1', () => {
    const { engine } = alignedEngine(state(), { host: true })

    const cmds: Cmd[] = [
      ...engine.setPanelVisible(false, 100),
      ...feed(engine, 250, 5_000, (t) => ({ positionMs: 724_000 + t })),
    ]

    expect(tabCmds(cmds)).toStrictEqual([])
    expect(reports(cmds)).toMatchObject([{ seq: 2, cause: 'tick' }])
  })

  it('사람이 누른 열기는 패널이 숨어도 바로 낸다 — 「방 회차로 이동」 open-tab, 「다음 화로」 작품 조회 응답의 open-tab — 통합 결정 2', () => {
    const participant = alignedEngine(state()).engine
    participant.onPlayer(report(30_000, onEp(4)), 1_000)
    participant.setPanelVisible(false, 1_500)
    const host = alignedEngine(state({ positionMs: 1_480_000 }), {
      host: true,
    }).engine

    const moved = participant.act({ a: 'openRoomEpisode' }, 2_000)
    const asked = host.act({ a: 'nextEpisode' }, 1_000)
    host.setPanelVisible(false, 1_050)
    const opened = host.onTitle(title(), 1_100)

    expect(moved).toStrictEqual([openTab(5)])
    expect(asked).toStrictEqual([GET_TITLE])
    expect(opened).toStrictEqual([openTab(6)])
  })
})
