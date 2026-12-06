import { describe, expect, it } from 'vitest'
import { pickBar } from '@/sync/bar/pick-bar'
import { LOCAL, barTexts } from '@/sync/bar/test-views'
import {
  PAUSE,
  READY,
  TVING_VIDEO,
  alignedEngine,
  alignedTvingEngine,
  feed,
  reports,
  report,
  seek,
  state,
  tabCmds,
  tvingReport,
  tvingState,
  tvingTitle,
  tvingUrlOf,
} from '@/sync/engine/test-fixtures'
import type { Cmd, SyncView } from '@/sync/engine/types'

/**
 * TVING 앱 안 회차 바뀜·되돌림(SPEC-FDH-409-extension §2.8 · §5.3 · §4 케이스 39~49). 작업 0 a 정식 실측 전,
 * PoC 11-02 근거로 「자동 넘김 없음」을 전제한다(§7 체크포인트). 방 R은 `test-fixtures.ts` 「TVING 방 고정값」.
 */

const EP2 = TVING_VIDEO[4128] ?? ''
const EP3 = TVING_VIDEO[4129] ?? ''
const opens = (cmds: Cmd[]) => cmds.filter((cmd) => cmd.to === 'open-tab')
const OPEN_EP1: Cmd = { to: 'open-tab', url: tvingUrlOf(4127) }
const OPEN_EP2: Cmd = { to: 'open-tab', url: tvingUrlOf(4128) }

/** 방 R 방장 — 1화 PLAYING `at`에서 입장 맞춤·작품 조회까지 마치고 보고 중. */
function hostAt(positionMs: number, overrides = {}) {
  return alignedTvingEngine(tvingState({ positionMs, ...overrides }), {
    host: true,
  }).engine
}

/** 방 R 참가자 — 1화 PLAYING 720,000에서 맞춤까지 마침. */
function participant() {
  return alignedTvingEngine(tvingState({ positionMs: 720_000 })).engine
}

function barOf(view: SyncView) {
  const model = pickBar(view, LOCAL)
  if (model === null) throw new Error('pickBar가 null을 돌려줬다')
  return barTexts(model, 'ko', view.provider)
}

describe('방장 앱 안 다음 화(§2.8)', () => {
  it('보고 중 1,420,000 재생에서 탭이 2화 0을 보고하면 open-tab 0, 다음 보고는 episode·videoId 2화·provider TVING — FDH-409 #39', () => {
    const engine = hostAt(1_420_000)

    const cmds = [
      ...engine.onPlayer(tvingReport(0, { videoId: EP2 }), 250),
      ...engine.tick(500),
    ]

    expect(opens(cmds)).toEqual([])
    expect(reports(cmds)).toEqual([
      expect.objectContaining({
        cause: 'episode',
        cowatchEpisodeId: 4127,
        provider: 'TVING',
        videoId: EP2,
      }),
    ])
    expect(reports(cmds)[0]).not.toHaveProperty('netflixVideoId')
  })

  it('첫 2화 보고가 1,420,000(이어보기 위치)이면 seek 0을 1회 내고, 0 ±1,000 보고가 온 뒤에야 episode 보고 — FDH-409 #40', () => {
    const engine = hostAt(1_420_000)

    const resumed = engine.onPlayer(
      tvingReport(1_420_000, { videoId: EP2 }),
      250,
    )
    expect(tabCmds(resumed)).toEqual([seek(0)])
    expect(reports(resumed)).toEqual([])
    expect(opens(resumed)).toEqual([])

    const landed = engine.onPlayer(tvingReport(300, { videoId: EP2 }), 750)

    expect(tabCmds(landed)).toEqual([])
    expect(reports(landed)).toEqual([
      expect.objectContaining({ cause: 'episode', videoId: EP2 }),
    ])
  })

  it('90% 지점 전(600,000)에 2화로 가면 1화 주소로 open-tab 1회, episode 보고 0 — FDH-409 #41', () => {
    const engine = hostAt(600_000)

    const cmds = [
      ...engine.onPlayer(tvingReport(0, { videoId: EP2 }), 250),
      ...feed(engine, 500, 5_000, () => ({ positionMs: 0, videoId: EP2 })),
    ]

    expect(opens(cmds)).toEqual([
      { to: 'open-tab', url: 'https://www.tving.com/player/E003278306' },
    ])
    expect(reports(cmds).map((body) => body.cause)).not.toContain('episode')
  })

  it('다음 화가 아닌 3화로 가면 1화 주소로 open-tab 1회 — FDH-409 #42', () => {
    const engine = hostAt(1_420_000)

    const cmds = [
      ...engine.onPlayer(tvingReport(0, { videoId: EP3 }), 250),
      ...feed(engine, 500, 5_000, () => ({ positionMs: 0, videoId: EP3 })),
    ]

    expect(opens(cmds)).toEqual([OPEN_EP1])
    expect(reports(cmds).map((body) => body.cause)).not.toContain('episode')
  })

  it('종료 회차면 1,420,000에서 2화로 가도 1화 주소로 open-tab 1회 — FDH-409 #43', () => {
    const engine = hostAt(1_420_000, { finalEpisode: true })

    const cmds = [
      ...engine.onPlayer(tvingReport(0, { videoId: EP2 }), 250),
      ...engine.tick(500),
    ]

    expect(opens(cmds)).toEqual([OPEN_EP1])
    expect(reports(cmds).map((body) => body.cause)).not.toContain('episode')
  })

  it('작품 조회가 실패(500)했으면 1,420,000에서 2화로 가도 1화로 open-tab 1회, 끝 대기 선은 탭 기준 1,445,445 — FDH-409 #48', () => {
    const failed = alignedTvingEngine(tvingState({ positionMs: 1_420_000 }), {
      host: true,
      title: null,
    }).engine
    const cmds = [
      ...failed.onPlayer(tvingReport(0, { videoId: EP2 }), 250),
      ...failed.tick(500),
    ]
    expect(opens(cmds)).toEqual([OPEN_EP1])

    const nearEnd = alignedTvingEngine(tvingState({ positionMs: 1_445_000 }), {
      host: true,
      title: null,
    }).engine
    expect(tabCmds(nearEnd.onPlayer(tvingReport(1_445_444), 444))).toEqual([])
    expect(tabCmds(nearEnd.onPlayer(tvingReport(1_445_445), 445))).toEqual([
      PAUSE,
    ])
  })
})

describe('참가자 되돌림(§2.8 · §5.3)', () => {
  it('탭이 3화를 보고하면 1화로 open-tab 1회, 10,001ms 뒤에도 3화면 더 없고, 첫 되돌림 60,000ms 뒤 다시 1회 — FDH-409 #44', () => {
    const engine = participant()

    const first = engine.onPlayer(tvingReport(0, { videoId: EP3 }), 1_000)
    expect(opens(first)).toEqual([OPEN_EP1])
    // 되돌리는 동안(10,000ms)은 찾는 중 — 다른 회차 카드·이동 버튼이 없다(SD-28).
    expect(engine.view(1_250).me.video).toBe('finding')
    expect(barOf(engine.view(1_250)).button).toBeNull()

    const quiet = feed(engine, 1_250, 60_999, () => ({
      positionMs: 0,
      videoId: EP3,
    }))
    expect(opens(quiet)).toEqual([])
    expect(engine.view(11_001).me.video).toBe('other-episode')

    const again = engine.onPlayer(tvingReport(0, { videoId: EP3 }), 61_000)
    expect(opens(again)).toEqual([OPEN_EP1])
  })

  it('끝 대기로 붙잡힌 채 탭이 2화로 가면 1화로 open-tab, 그 뒤 방 상태가 4128로 바뀌면 2화로 open-tab — FDH-409 #45', () => {
    const engine = alignedTvingEngine(
      tvingState({ positionMs: 1_444_000 }),
    ).engine
    expect(tabCmds(engine.onPlayer(tvingReport(1_445_000), 1_000))).toEqual([
      PAUSE,
    ])

    const toSecond = engine.onPlayer(
      tvingReport(0, { videoId: EP2, paused: false }),
      1_250,
    )
    expect(opens(toSecond)).toEqual([OPEN_EP1])

    // 1화로 다시 열린 탭이 붙어 1화를 보고한다.
    engine.onPlayer(READY, 2_000)
    engine.onPlayer(tvingReport(1_445_000, { paused: true }), 2_500)

    const roomMoved = engine.applyState(
      tvingState({
        episode: { cowatchEpisodeId: 4128, season: 1, episode: 2 },
        ott: {
          provider: 'TVING',
          videoId: EP2,
          url: tvingUrlOf(4128),
          urlStatus: 'OK',
        },
        positionMs: 0,
        syncVersion: 2_000_000_000_000,
        cause: 'episode',
      }),
      'broadcast',
      3_000,
    )
    expect(opens(roomMoved)).toEqual([OPEN_EP2])
  })

  it('방 링크가 없으면 되돌리지 않고 「이 회차는 TVING 링크가 없어 열 수 없어요」 — FDH-409 #46', () => {
    const missing = tvingState({
      ott: {
        provider: 'TVING',
        videoId: null,
        url: null,
        urlStatus: 'MISSING',
      },
    })
    const { engine, created } = alignedTvingEngine(missing, {
      report: { videoId: EP3 },
    })

    const cmds = [
      ...created,
      ...feed(engine, 250, 15_000, () => ({ positionMs: 0, videoId: EP3 })),
    ]

    expect(opens(cmds)).toEqual([])
    expect(barOf(engine.view(15_000)).body).toBe(
      '이 회차는 TVING 링크가 없어 열 수 없어요',
    )
  })

  it('패널이 숨은 채 3화면 열지 않고, 다시 보이면 1회 연다 — FDH-409 #47', () => {
    const engine = participant()
    engine.setPanelVisible(false, 500)

    const hidden = [
      ...engine.onPlayer(tvingReport(0, { videoId: EP3 }), 1_000),
      ...feed(engine, 1_250, 5_000, () => ({ positionMs: 0, videoId: EP3 })),
    ]
    expect(opens(hidden)).toEqual([])

    const shown = [
      ...engine.setPanelVisible(true, 5_100),
      ...feed(engine, 5_250, 8_000, () => ({ positionMs: 0, videoId: EP3 })),
    ]
    expect(opens(shown)).toEqual([OPEN_EP1])
  })

  it('입장 맞춤에서 다른 회차면 맞춤이 한 번만 연다(따로 되돌리지 않음)', () => {
    const { engine, created } = alignedTvingEngine(
      tvingState({ positionMs: 720_000 }),
      { report: { videoId: EP3 } },
    )

    const cmds = [...created, ...engine.tick(250), ...engine.tick(500)]

    expect(opens(cmds)).toEqual([OPEN_EP1])
  })

  it('방장이 받아들인 앱 안 다음 화는 방 상태가 2화로 바뀐 뒤에도 되돌리지 않는다', () => {
    const engine = hostAt(1_420_000)
    const cmds = [
      ...engine.onPlayer(tvingReport(0, { videoId: EP2 }), 250),
      ...engine.applyState(
        tvingState({
          episode: { cowatchEpisodeId: 4128, season: 1, episode: 2 },
          ott: {
            provider: 'TVING',
            videoId: EP2,
            url: tvingUrlOf(4128),
            urlStatus: 'OK',
          },
          positionMs: 0,
          syncVersion: 2_000_000_000_000,
          cause: 'episode',
        }),
        'broadcast',
        1_000,
      ),
      ...feed(engine, 1_250, 12_000, (t) => ({
        positionMs: t - 1_000,
        videoId: EP2,
      })),
    ]

    expect(opens(cmds)).toEqual([])
    expect(engine.view(12_000).host?.phase).toBe('reporting')
  })
})

describe('넷플릭스 방(SC-1)', () => {
  it('방 N 참가자 탭이 다른 영상(81234568)이어도 엔진은 open-tab을 내지 않는다(탭 쪽 tab/revert 그대로) — FDH-409 #49', () => {
    const { engine } = alignedEngine(state())

    const cmds = [
      ...engine.onPlayer(report(30_000, { videoId: '81234568' }), 1_000),
      ...feed(engine, 1_250, 70_000, () => ({
        positionMs: 30_000,
        videoId: '81234568',
      })),
    ]

    expect(opens(cmds)).toEqual([])
    expect(engine.view(70_000).me.video).toBe('other-episode')
  })
})

describe('구간 칸이 없는 TVING 링크(어드민 수집 11-04 — openingSec·recapSec 늘 null)', () => {
  it('앱 안 다음 화·되돌림은 구간 칸에 기대지 않는다', () => {
    const { engine } = alignedTvingEngine(
      tvingState({ positionMs: 1_420_000 }),
      { host: true, title: tvingTitle({ openingSec: null, recapSec: null }) },
    )

    const cmds = [
      ...engine.onPlayer(tvingReport(0, { videoId: EP2 }), 250),
      ...engine.tick(500),
    ]

    expect(opens(cmds)).toEqual([])
    expect(reports(cmds)).toEqual([
      expect.objectContaining({ cause: 'episode', videoId: EP2 }),
    ])
  })
})
