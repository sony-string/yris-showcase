import { describe, expect, it } from 'vitest'
import { pickBar } from '@/sync/bar/pick-bar'
import { LOCAL, barTexts } from '@/sync/bar/test-views'
import {
  GET_SYNC,
  PAUSE,
  TVING_DURATION_MS,
  TVING_SNAPSHOT_BODY,
  TVING_TITLE_ID,
  alignedEngine,
  alignedTvingEngine,
  reports,
  seek,
  snapshot,
  startEngine,
  state,
  tabCmds,
  title,
  tvingReport,
  tvingState,
  tvingTitle,
  tvingUrlOf,
} from '@/sync/engine/test-fixtures'
import type { Cmd, SyncView } from '@/sync/engine/types'

/**
 * TVING 방 패널 판정(SPEC-FDH-409-extension §2.5~§2.7 · §2.9 · §4 케이스 10·28~38·50·50b·51~58·83·84).
 * 방 R은 `test-fixtures.ts` 「TVING 방 고정값」, 방 N은 넷플릭스 방(링크 1,560초, 탭 1,417,791ms). 방 R 링크
 * 오프닝 [0, 11]은 링크 대체 길 시험용 값이다(실제 TVING 링크 구간은 null, SD-36). 탭 보고는 따로 적지 않으면
 * 페이지 구간 키가 없다.
 */

const getTitle = (cowatchTitleId: number): Cmd => ({
  to: 'rest',
  op: 'get-title',
  cowatchTitleId,
})
const titleAsks = (cmds: Cmd[]) =>
  cmds.filter((cmd) => cmd.to === 'rest' && cmd.op === 'get-title')
const opens = (cmds: Cmd[]) => cmds.filter((cmd) => cmd.to === 'open-tab')

/** 화면 모델을 ko 싱크 바 글자로 펼친다. */
function barOf(view: SyncView) {
  const model = pickBar(view, LOCAL)
  if (model === null) throw new Error('pickBar가 null을 돌려줬다')
  return barTexts(model, 'ko', view.provider)
}

describe('방 OTT·조회 시점(§2.5)', () => {
  it.each([
    {
      name: '스냅샷 provider TVING',
      body: TVING_SNAPSHOT_BODY,
      sync: state(),
      expected: 'TVING',
    },
    {
      name: '스냅샷 키 없음 + ott.provider TVING',
      body: { anime: { cowatchTitleId: TVING_TITLE_ID } },
      sync: tvingState(),
      expected: 'TVING',
    },
    {
      name: '둘 다 없음',
      body: { anime: { cowatchTitleId: TVING_TITLE_ID } },
      sync: state({ ott: null }),
      expected: 'NETFLIX',
    },
    {
      name: '스냅샷 WAVVE + ott null',
      body: { anime: { cowatchTitleId: TVING_TITLE_ID }, provider: 'WAVVE' },
      sync: state({ ott: null }),
      expected: 'NETFLIX',
    },
  ])('$name이면 방 OTT $expected — FDH-409 #28', ({ body, sync, expected }) => {
    const { engine } = startEngine()
    engine.onSnapshot(snapshot(sync, 'watch', 0, body), 0)

    expect(engine.view(0).provider).toBe(expected)
  })

  it('방 R 입장 스냅샷이면 방장·참가자 모두 작품 17 조회 1회, 방 N은 0회 — FDH-409 #50', () => {
    for (const host of [true, false]) {
      const { engine } = startEngine({ host })
      const cmds = [
        ...engine.onSnapshot(
          snapshot(tvingState(), 'watch', 0, TVING_SNAPSHOT_BODY),
          0,
        ),
        ...engine.onPlayer(tvingReport(724_000), 100),
        ...engine.applyState(tvingState(), 'rest', 200),
        ...engine.tick(250),
      ]
      expect(titleAsks(cmds)).toEqual([getTitle(TVING_TITLE_ID)])
    }

    const netflix = alignedEngine(state(), { host: true })
    expect(titleAsks(netflix.created)).toEqual([])
  })

  it('방 회차가 받아 둔 조회에 없는 회차로 바뀌면 다시 1회, 있는 회차면 내지 않는다', () => {
    const { engine, created } = alignedTvingEngine()
    expect(titleAsks(created)).toHaveLength(1)

    const toSecond = engine.applyState(
      tvingState({
        episode: { cowatchEpisodeId: 4128, season: 1, episode: 2 },
        syncVersion: 2_000_000_000_000,
        cause: 'episode',
      }),
      'broadcast',
      1_000,
    )
    expect(titleAsks(toSecond)).toEqual([])

    const toUnknown = engine.applyState(
      tvingState({
        episode: { cowatchEpisodeId: 5000, season: 2, episode: 1 },
        syncVersion: 2_000_000_000_001,
        cause: 'episode',
      }),
      'broadcast',
      2_000,
    )
    expect(titleAsks(toUnknown)).toEqual([getTitle(TVING_TITLE_ID)])
  })

  it('링크용 조회가 실패하면 같은 회차로 다시 내지 않는다 — FDH-409 #48(조회 실패)', () => {
    const { engine, created } = alignedTvingEngine(tvingState(), {
      title: null,
    })
    expect(titleAsks(created)).toHaveLength(1)

    expect(titleAsks(engine.tick(5_000))).toEqual([])
  })

  it('링크용 조회 응답 전 1,310,000에서 「다음 화」면 조회를 더 내지 않고, 응답이 오면 2화를 1회 연다 — FDH-409 #50b', () => {
    const { engine, created } = alignedEngine(
      tvingState({ positionMs: 1_310_000 }),
      {
        host: true,
        snapshotBody: TVING_SNAPSHOT_BODY,
        report: { durationMs: TVING_DURATION_MS },
      },
    )
    expect(titleAsks(created)).toHaveLength(1)

    const pressed = engine.act({ a: 'nextEpisode' }, 100)
    expect(titleAsks(pressed)).toEqual([])

    const opened = engine.onTitle(tvingTitle(), 200)
    expect(opens(opened)).toEqual([{ to: 'open-tab', url: tvingUrlOf(4128) }])
    expect(opens(engine.onTitle(tvingTitle(), 300))).toEqual([])
  })
})

describe('방장 보고(§2.6)', () => {
  it('방 R 방장 보고에는 provider TVING·videoId E003278306이 있고 netflixVideoId 키가 없다 — FDH-409 #29', () => {
    const { engine, created } = alignedTvingEngine(
      tvingState({ positionMs: 720_000 }),
      { host: true },
    )
    const ticked = engine.onPlayer(tvingReport(725_000), 5_000)
    const bodies = [...reports(created), ...reports(ticked)]

    expect(bodies.map((body) => body.cause)).toEqual(['newhost', 'tick'])
    for (const body of bodies) {
      expect(body).toMatchObject({ provider: 'TVING', videoId: 'E003278306' })
      expect(body).not.toHaveProperty('netflixVideoId')
    }
  })

  it('방 N 방장 보고에는 provider NETFLIX와 videoId·netflixVideoId가 같은 값으로 있다 — FDH-409 #30', () => {
    const { created } = alignedEngine(state(), { host: true })

    expect(reports(created)).toEqual([
      expect.objectContaining({
        provider: 'NETFLIX',
        videoId: '81234567',
        netflixVideoId: '81234567',
      }),
    ])
  })
})

describe('싱크 수치·끝 대기·90%(§2.7)', () => {
  it('방 R 참가자, 기준 720,000에서 보고 716,000이면 「동기화」, 725,001이면 기준으로 seek 1회 — FDH-409 #10', () => {
    const { engine } = alignedTvingEngine(tvingState({ positionMs: 720_000 }))

    engine.onPlayer(tvingReport(716_000), 0)
    expect(engine.view(0).me.syncNeeded).toBe(true)

    const ahead = engine.onPlayer(tvingReport(725_001), 0)
    expect(tabCmds(ahead)).toEqual([seek(720_000)])
  })

  it('방 R 참가자는 링크 길이 1,446초 − 1초(1,445,000)에서 멈추고 「다음 화 대기중」 — FDH-409 #31', () => {
    const { engine } = alignedTvingEngine(tvingState({ positionMs: 1_444_000 }))

    const before = engine.onPlayer(tvingReport(1_444_999), 999)
    expect(tabCmds(before)).toEqual([])
    expect(engine.view(999).me.waitingNext).toBe(false)

    const atLine = engine.onPlayer(tvingReport(1_445_000), 1_000)
    expect(tabCmds(atLine)).toEqual([PAUSE])
    expect(engine.view(1_000).me.waitingNext).toBe(true)
  })

  it('방 R 방장은 내 위치가 1,301,400(링크 길이 × 0.9)부터 canNext — FDH-409 #32', () => {
    const { engine } = alignedTvingEngine(
      tvingState({ positionMs: 1_301_000 }),
      { host: true },
    )

    expect(engine.view(399).host?.canNext).toBe(false)
    expect(engine.view(400).host?.canNext).toBe(true)
    expect(engine.view(400).host?.nextAtMs).toBe(1_301_400)
  })

  it('링크 runtimeSec이 null이면 탭 길이로 — 선 1,445,445, 90% 지점 1,301,800.5 — FDH-409 #33', () => {
    const host = alignedTvingEngine(tvingState({ positionMs: 1_000 }), {
      host: true,
      title: tvingTitle({ runtimeSec: null }),
    })
    expect(host.engine.view(0).host?.nextAtMs).toBeCloseTo(1_301_800.5, 6)

    const participant = alignedTvingEngine(
      tvingState({ positionMs: 1_445_000 }),
      { title: tvingTitle({ runtimeSec: null }) },
    )
    const before = participant.engine.onPlayer(tvingReport(1_445_444), 444)
    expect(tabCmds(before)).toEqual([])
    const atLine = participant.engine.onPlayer(tvingReport(1_445_445), 445)
    expect(tabCmds(atLine)).toEqual([PAUSE])
  })

  it('방 N은 링크가 1,560초여도 탭 길이 그대로 — 선 1,416,791, 90% 지점 1,276,011.9 — FDH-409 #34', () => {
    const netflixTitle = title({
      5: {
        links: [
          {
            provider: 'NETFLIX',
            videoId: '81234567',
            url: 'https://www.netflix.com/watch/81234567',
            runtimeSec: 1_560,
            openingSec: null,
            recapSec: null,
          },
        ],
      },
    })
    const host = alignedEngine(state({ positionMs: 1_000 }), {
      host: true,
      title: netflixTitle,
      report: { durationMs: 1_417_791 },
    })
    expect(host.engine.view(0).host?.nextAtMs).toBeCloseTo(1_276_011.9, 6)

    const participant = alignedEngine(state({ positionMs: 1_416_000 }), {
      title: netflixTitle,
      report: { durationMs: 1_417_791 },
    })
    const before = participant.engine.onPlayer(
      tvingReport(1_416_790, { videoId: '81234567', durationMs: 1_417_791 }),
      790,
    )
    expect(tabCmds(before)).toEqual([])
    const atLine = participant.engine.onPlayer(
      tvingReport(1_416_791, { videoId: '81234567', durationMs: 1_417_791 }),
      791,
    )
    expect(tabCmds(atLine)).toEqual([PAUSE])
  })
})

describe('미리보기 끝 — 짧은 끝(§2.7 · SD-4)', () => {
  const preview = tvingReport(180_000, {
    durationMs: 180_000,
    ended: true,
    paused: true,
  })

  it('방 R 참가자에게 180초에서 끝난 보고가 오면 영상 없음, 「영상이 보이지 않습니다」·「다시 찾기」 — FDH-409 #35', () => {
    const { engine } = alignedTvingEngine(tvingState({ positionMs: 170_000 }))

    engine.onPlayer(preview, 10_000)
    const view = engine.view(10_000)

    expect(view.me.video).toBe('none')
    expect(barOf(view)).toMatchObject({
      title: '영상이 보이지 않습니다',
      button: '다시 찾기',
    })
  })

  it('방 R 방장 보고 중 같은 보고면 보고를 멈추고 「내 화면에 영상이 보이지 않습니다」 — FDH-409 #36', () => {
    const { engine } = alignedTvingEngine(tvingState({ positionMs: 170_000 }), {
      host: true,
    })

    const cmds = [
      ...engine.onPlayer(preview, 10_000),
      ...engine.onPlayer(preview, 10_250),
      ...engine.tick(20_000),
    ]
    const view = engine.view(20_000)

    expect(reports(cmds)).toEqual([])
    expect(view.host?.phase).toBe('aligning')
    expect(view.me.video).toBe('none')
    expect(barOf(view).title).toBe('내 화면에 영상이 보이지 않습니다')
  })

  it.each([
    {
      name: 'ended·722,999',
      report: tvingReport(722_999, { ended: true, paused: true }),
      link: undefined,
      expected: 'none',
    },
    {
      name: 'ended·723,000',
      report: tvingReport(723_000, { ended: true, paused: true }),
      link: undefined,
      expected: 'match',
    },
    {
      name: 'ended 아님·180,000 멈춤',
      report: tvingReport(180_000, { paused: true }),
      link: undefined,
      expected: 'match',
    },
    {
      name: '링크 길이 null·ended·180,000',
      report: tvingReport(180_000, { ended: true, paused: true }),
      link: null,
      expected: 'match',
    },
  ])(
    '짧은 끝 경계 — $name이면 $expected — FDH-409 #37',
    ({ report, link, expected }) => {
      const { engine } = alignedTvingEngine(
        tvingState({ positionMs: 170_000 }),
        link === null ? { title: tvingTitle({ runtimeSec: null }) } : {},
      )

      engine.onPlayer(report, 1_000)

      expect(engine.view(1_000).me.video).toBe(expected)
    },
  )

  it('링크 길이가 탭보다 길어도(1,560초) 탭이 1,446,445에서 끝나면 짧은 끝이 아니다 — FDH-409 #38', () => {
    const { engine } = alignedTvingEngine(
      tvingState({ positionMs: 1_400_000 }),
      { title: tvingTitle({ runtimeSec: 1_560 }) },
    )

    engine.onPlayer(
      tvingReport(TVING_DURATION_MS, { ended: true, paused: true }),
      1_000,
    )

    expect(engine.view(1_000).me.video).toBe('match')
  })
})

describe('건너뛰기 줄(§2.9)', () => {
  /** 이동으로 본 탭 보고의 페이지 구간 두 칸(§3.4 표 1). */
  type PageRanges = Pick<
    Parameters<typeof tvingReport>[1] & object,
    'pageOpeningSec' | 'pageRecapSec'
  >

  /**
   * 방 R 방장이 기대 위치 `from`(t=0)에서 `to`로 옮긴 보고를 낸 뒤 250ms 틱까지의 보고. `link`는 1화 TVING
   * 링크 칸(작품 조회 실패면 `null`), `page`는 옮긴 보고의 페이지 구간.
   */
  function jumpReports(
    from: number,
    to: number,
    link: Parameters<typeof tvingTitle>[0] | null = {},
    page: PageRanges = {},
  ) {
    const { engine } = alignedTvingEngine(tvingState({ positionMs: from }), {
      host: true,
      title: link === null ? null : tvingTitle(link),
    })
    return reports([
      ...engine.onPlayer(tvingReport(to, page), 0),
      ...engine.tick(250),
    ])
  }

  it('보고 중 기대 3,000에서 11,000으로 옮긴 보고면 다음 seek 보고에 skip intro — FDH-409 #51', () => {
    expect(jumpReports(3_000, 11_000)).toEqual([
      expect.objectContaining({ cause: 'seek', skip: 'intro' }),
    ])
  })

  it.each([
    [500, 11_000, 'intro'],
    [3_000, 12_000, 'intro'],
    [3_000, 10_000, 'intro'],
    [3_000, 12_001, null],
  ])('착지 폭 — %i→%i이면 %s — FDH-409 #52', (from, to, kind) => {
    const [body] = jumpReports(from, to)
    expect(body?.cause).toBe('seek')
    expect(body?.skip ?? null).toBe(kind)
  })

  it.each([
    [3_000, 13_000, {}],
    [3_000, 60_000, {}],
    [20_000, 60_000, {}],
    [3_000, 11_000, { openingSec: null }],
    [11_000, 40_000, {}],
  ])('이동 줄 — %i→%i은 skip 없음 — FDH-409 #53', (from, to, link) => {
    const [body] = jumpReports(from, to, link)
    expect(body?.cause).toBe('seek')
    expect(body).not.toHaveProperty('skip')
  })

  it('1.5초 안(10,000→11,000)은 seek 보고가 없다 — FDH-409 #54', () => {
    expect(jumpReports(10_000, 11_000).map((body) => body.cause)).not.toContain(
      'seek',
    )
  })

  it('요약 [0, 90]·오프닝 null에서 10,000→90,000이면 recap — FDH-409 #55', () => {
    const [body] = jumpReports(10_000, 90_000, {
      openingSec: null,
      recapSec: [0, 90],
    })
    expect(body).toMatchObject({ cause: 'seek', skip: 'recap' })
  })

  it.each([
    [10_000, 180_000, 'recap'],
    [95_000, 180_000, 'intro'],
    [10_000, 90_000, 'recap'],
  ])(
    '붙은 구간(링크 구간 null, 탭 보고 pageRecapSec [0, 90]·pageOpeningSec [90, 180]) — %i→%i이면 %s — FDH-409 #56',
    (from, to, kind) => {
      const [body] = jumpReports(
        from,
        to,
        { openingSec: null, recapSec: null },
        { pageRecapSec: [0, 90], pageOpeningSec: [90, 180] },
      )
      expect(body).toMatchObject({ cause: 'seek', skip: kind })
    },
  )

  it.each([
    {
      name: '링크 [0, 11]·페이지 [0, 90], 3,000→90,000',
      link: {},
      page: { pageOpeningSec: [0, 90] as [number, number] },
      to: 90_000,
      kind: 'intro',
    },
    {
      name: '링크 [0, 11]·페이지 [0, 90], 3,000→11,000',
      link: {},
      page: { pageOpeningSec: [0, 90] as [number, number] },
      to: 11_000,
      kind: null,
    },
    {
      name: '링크 null·페이지 [0, 11], 3,000→11,000',
      link: { openingSec: null },
      page: { pageOpeningSec: [0, 11] as [number, number] },
      to: 11_000,
      kind: 'intro',
    },
    {
      name: '링크 [0, 11]·페이지 키 없음, 3,000→11,000',
      link: {},
      page: {},
      to: 11_000,
      kind: 'intro',
    },
    {
      name: '둘 다 없음, 3,000→11,000',
      link: { openingSec: null },
      page: {},
      to: 11_000,
      kind: null,
    },
  ])(
    '구간은 페이지 값 먼저, 없으면 링크 값 — $name이면 $kind — FDH-409 #83',
    ({ link, page, to, kind }) => {
      const [body] = jumpReports(3_000, to, link, page)

      expect(body?.cause).toBe('seek')
      expect(body?.skip ?? null).toBe(kind)
      // 서버로는 `skip` 종류만 — 구간 초 칸은 보고 본문에 없다(SD-37).
      expect(
        Object.keys(body ?? {}).filter((key) => /page|Sec$/.test(key)),
      ).toEqual([])
    },
  )

  it('작품 조회가 실패(500)해도 탭 보고 pageOpeningSec [0, 11]이 있으면 3,000→11,000에 skip intro — FDH-409 #84', () => {
    const [body] = jumpReports(3_000, 11_000, null, {
      pageOpeningSec: [0, 11],
    })

    expect(body).toMatchObject({ cause: 'seek', skip: 'intro' })
  })

  it('작품 조회가 실패하고 페이지 구간도 없으면 이동 줄', () => {
    const [body] = jumpReports(3_000, 11_000, null)

    expect(body?.cause).toBe('seek')
    expect(body).not.toHaveProperty('skip')
  })

  it('3,000→11,000 뒤 250ms 안에 11,000→40,000이면 seek 보고 하나로 묶이고 skip 없음 — FDH-409 #57', () => {
    const { engine } = alignedTvingEngine(tvingState({ positionMs: 3_000 }), {
      host: true,
    })

    const bodies = reports([
      ...engine.onPlayer(tvingReport(11_000), 0),
      ...engine.onPlayer(tvingReport(40_000), 100),
      ...engine.tick(250),
    ])

    expect(bodies).toHaveLength(1)
    expect(bodies[0]?.cause).toBe('seek')
    expect(bodies[0]).not.toHaveProperty('skip')
  })

  it('방 N은 링크 openingSec [0, 11]·탭 보고 pageOpeningSec [0, 11]이 와도 3,000→11,000에 skip이 없고, skip-pressed 뒤 3초 안 seek에만 싣는다 — FDH-409 #58', () => {
    const withOpening = title({
      5: {
        links: [
          {
            provider: 'NETFLIX',
            videoId: '81234567',
            url: 'https://www.netflix.com/watch/81234567',
            runtimeSec: 1_560,
            openingSec: [0, 11],
            recapSec: null,
          },
        ],
      },
    })
    const netflixReport = (positionMs: number) =>
      tvingReport(positionMs, {
        videoId: '81234567',
        durationMs: 1_485_000,
        pageOpeningSec: [0, 11],
      })

    const jumped = alignedEngine(state({ positionMs: 3_000 }), {
      host: true,
      title: withOpening,
    })
    const plain = reports([
      ...jumped.engine.onPlayer(netflixReport(11_000), 0),
      ...jumped.engine.tick(250),
    ])
    expect(plain).toEqual([expect.objectContaining({ cause: 'seek' })])
    expect(plain[0]).not.toHaveProperty('skip')

    const pressed = alignedEngine(state({ positionMs: 3_000 }), {
      host: true,
      title: withOpening,
    })
    const skipped = reports([
      ...pressed.engine.onPlayer(
        { type: 'player/skip-pressed', kind: 'intro' },
        0,
      ),
      ...pressed.engine.onPlayer(netflixReport(11_000), 0),
      ...pressed.engine.tick(250),
    ])
    expect(skipped).toEqual([
      expect.objectContaining({ cause: 'seek', skip: 'intro' }),
    ])
  })
})

describe('끝', () => {
  it('입장 조회 GET_SYNC는 TVING 방에서도 그대로 1회다', () => {
    const { created } = alignedTvingEngine()
    expect(
      created.filter((cmd) => cmd.to === 'rest' && cmd.op === 'get-sync'),
    ).toEqual([GET_SYNC])
  })
})
