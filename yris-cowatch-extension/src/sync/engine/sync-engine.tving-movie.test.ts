import { describe, expect, it } from 'vitest'
import { parseTitleEpisodes } from '@/sync/engine/schemas'
import {
  TVING_MOVIE_URL,
  TVING_MOVIE_VIDEO,
  alignedTvingEngine,
  alignedTvingMovieEngine,
  feed,
  reports,
  tvingMovieReport,
  tvingMovieState,
  tvingMovieTitle,
  tvingReport,
  tvingState,
} from '@/sync/engine/test-fixtures'
import type { Cmd } from '@/sync/engine/types'

/**
 * TVING 영화 방(FDH-409 SD-40 · SPEC-FDH-409-extension §4 케이스 88). 영화는 1기 1화 회차 하나라 늘 종료
 * 회차이고, 방 영상 코드는 `M`+9자리다. 앱 안 회차 바뀜은 시리즈 마지막 화(케이스 43)와 같게 돈다 —
 * 방 영상이 아닌 코드는 「다음 화」로 받지 않고 영화 주소로 되돌린다. 방 M은 `test-fixtures.ts`
 * 「TVING 영화 방 고정값」.
 */

/** 다른 영화 — 꼴만 맞춘 값. TVING이 끝에 다른 작품을 이어 틀 때를 흉내 낸다. */
const OTHER_MOVIE = 'M000000002'
const OPEN_MOVIE: Cmd = { to: 'open-tab', url: TVING_MOVIE_URL }
const opens = (cmds: Cmd[]) => cmds.filter((cmd) => cmd.to === 'open-tab')

/** 방 M 방장 — 영화 PLAYING `positionMs`에서 입장 맞춤·작품 조회까지 마치고 보고 중. */
function hostAt(positionMs: number) {
  return alignedTvingMovieEngine(tvingMovieState({ positionMs }), {
    host: true,
  })
}

describe('방 M 방장 보고·작품 정보 링크(M 코드)', () => {
  it('방장 보고에는 provider TVING·videoId M000369589·회차 4200이 있고 netflixVideoId 키가 없다 — FDH-409 #88', () => {
    const { engine, created } = hostAt(720_000)

    const ticked = engine.onPlayer(tvingMovieReport(725_000), 5_000)
    const bodies = [...reports(created), ...reports(ticked)]

    expect(bodies.map((body) => body.cause)).toEqual(['newhost', 'tick'])
    for (const body of bodies) {
      expect(body).toMatchObject({
        provider: 'TVING',
        videoId: TVING_MOVIE_VIDEO,
        cowatchEpisodeId: 4200,
      })
      expect(body).not.toHaveProperty('netflixVideoId')
    }
  })

  it('작품 조회 응답의 M 링크를 검사에서 버리지 않고 길이(4,334초)를 받아, 180초 미리보기 끝 보고는 짧은 끝이라 영상 없음 — FDH-409 #88', () => {
    // 결선처럼 응답을 검사(`parseTitleEpisodes`)한 뒤 넣는다 — M 링크를 버리면 길이를 몰라 맞는 영상이 된다(#37).
    const title = parseTitleEpisodes(tvingMovieTitle())
    expect(title?.seasons[0]?.episodes[0]?.links).toHaveLength(1)
    const { engine } = alignedTvingMovieEngine(
      tvingMovieState({ positionMs: 170_000 }),
      { title },
    )

    engine.onPlayer(
      tvingMovieReport(180_000, {
        durationMs: 180_000,
        ended: true,
        paused: true,
      }),
      10_000,
    )

    expect(engine.view(10_000).me.video).toBe('none')
  })

  it('영화는 종료 회차 — 90% 넘어도 canNext 거짓·nextAtMs null, 끝 대기로 붙잡지 않는다 — FDH-409 #88', () => {
    const { engine } = hostAt(4_000_000)

    const cmds = [
      ...engine.act({ a: 'nextEpisode' }, 100),
      ...feed(engine, 250, 2_000, (t) => ({
        positionMs: 4_000_000 + t,
        videoId: TVING_MOVIE_VIDEO,
        durationMs: 4_334_000,
      })),
    ]

    expect(engine.view(2_000).host?.canNext).toBe(false)
    expect(engine.view(2_000).host?.nextAtMs).toBeNull()
    expect(engine.view(2_000).finalNearEnd).toBe(true)
    expect(opens(cmds)).toEqual([])
    expect(cmds.filter((cmd) => cmd.to === 'tab')).toEqual([])
  })
})

describe('방 M 앱 안 회차 바뀜 — 시리즈 마지막 화와 같다(§2.8)', () => {
  it('방장이 90% 지난 4,000,000에서 탭이 다른 영화 코드를 보고하면 영화 주소로 open-tab 1회, episode 보고 0 — 시리즈 종료 회차(#43)와 같은 명령 — FDH-409 #88', () => {
    const { engine } = hostAt(4_000_000)
    const cmds = [
      ...engine.onPlayer(tvingMovieReport(0, { videoId: OTHER_MOVIE }), 250),
      ...engine.tick(500),
    ]

    const series = alignedTvingEngine(
      tvingState({ positionMs: 1_420_000, finalEpisode: true }),
      { host: true },
    ).engine
    const seriesCmds = [
      ...series.onPlayer(tvingReport(0, { videoId: 'E000000002' }), 250),
      ...series.tick(500),
    ]

    expect(opens(cmds)).toEqual([OPEN_MOVIE])
    expect(reports(cmds).map((body) => body.cause)).not.toContain('episode')
    expect(opens(seriesCmds)).toHaveLength(1)
    expect(cmds.map((cmd) => cmd.to)).toEqual(seriesCmds.map((cmd) => cmd.to))
  })

  it('방장 탭이 회차 코드(E…)로 가도 영화 주소로 open-tab 1회 — FDH-409 #88', () => {
    const { engine } = hostAt(4_000_000)

    const cmds = [
      ...engine.onPlayer(tvingMovieReport(0, { videoId: 'E003278306' }), 250),
      ...engine.tick(500),
    ]

    expect(opens(cmds)).toEqual([OPEN_MOVIE])
    expect(reports(cmds).map((body) => body.cause)).not.toContain('episode')
  })

  it('참가자 탭이 다른 영화 코드를 보고하면 영화 주소로 open-tab 1회, 10,000ms 뒤에도 같은 코드면 더 없다 — FDH-409 #88', () => {
    const { engine } = alignedTvingMovieEngine(
      tvingMovieState({ positionMs: 720_000 }),
    )

    const first = engine.onPlayer(
      tvingMovieReport(0, { videoId: OTHER_MOVIE }),
      1_000,
    )
    const quiet = feed(engine, 1_250, 11_250, () => ({
      positionMs: 0,
      videoId: OTHER_MOVIE,
      durationMs: 4_334_000,
    }))

    expect(opens(first)).toEqual([OPEN_MOVIE])
    expect(opens(quiet)).toEqual([])
  })
})
