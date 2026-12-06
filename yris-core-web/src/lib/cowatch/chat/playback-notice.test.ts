import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  createPlaybackNotices,
  playbackTimeText,
  type PlaybackLine,
  type PlaybackState,
} from '@/lib/cowatch/chat/playback-notice'

/** 방장 재생 조작 알림 줄(SPEC-FDH-376 §4 케이스 10~22). */

let version = 100

const state = (over: Partial<PlaybackState> = {}): PlaybackState => ({
  episode: { cowatchEpisodeId: 4 },
  status: 'PLAYING',
  positionMs: 60_000,
  changeVersion: (version += 1),
  cause: 'tick',
  skip: null,
  ...over,
})

let lines: PlaybackLine[]
let notices: ReturnType<typeof createPlaybackNotices>

beforeEach(() => {
  vi.useFakeTimers()
  lines = []
  notices = createPlaybackNotices((line) => lines.push(line))
})

afterEach(() => {
  vi.useRealTimers()
})

describe('createPlaybackNotices', () => {
  it('10: 화면을 연 뒤 첫 방송은 기준만 — 줄 없음', () => {
    notices.broadcast(state({ cause: 'seek' }))
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([])
  })

  it('11: 조회 응답은 기준만 바꾼다', () => {
    notices.broadcast(state())
    notices.baseline(state({ cause: 'pause', status: 'PAUSED' }))
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([])
  })

  it('12: changeVersion 그대로인 tick 방송은 줄 없음', () => {
    const first = state()
    notices.broadcast(first)
    notices.broadcast({ ...first, cause: 'tick', positionMs: 65_000 })
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([])
  })

  it('낮은 changeVersion(늦게 온 방송)은 버린다', () => {
    notices.broadcast(state())
    const later = state({ cause: 'seek', positionMs: 1_000 })
    notices.broadcast(later)
    notices.broadcast({ ...later, changeVersion: 50, status: 'PAUSED' })
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([{ line: 'seeked', positionMs: 1_000, seekId: 1 }])
  })

  it('13: 이동 줄은 바로, 2초 안의 다음 이동은 같은 seekId(그 줄의 시각만 바꿈)', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'seek', positionMs: 240_000 }))
    expect(lines).toEqual([{ line: 'seeked', positionMs: 240_000, seekId: 1 }])
    vi.advanceTimersByTime(1_999)
    notices.broadcast(state({ cause: 'seek', positionMs: 724_000 }))
    // 묶기는 마지막 이동부터 다시 2초
    vi.advanceTimersByTime(1_999)
    notices.broadcast(state({ cause: 'seek', positionMs: 734_000 }))
    vi.advanceTimersByTime(2_000)
    notices.broadcast(state({ cause: 'seek', positionMs: 60_000 }))
    expect(lines).toEqual([
      { line: 'seeked', positionMs: 240_000, seekId: 1 },
      { line: 'seeked', positionMs: 724_000, seekId: 1 },
      { line: 'seeked', positionMs: 734_000, seekId: 1 },
      { line: 'seeked', positionMs: 60_000, seekId: 2 },
    ])
  })

  it('14: 오프닝 건너뛰기는 바로 · 이동 묶기를 끝낸다', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'seek', skip: 'intro' }))
    expect(lines).toEqual([{ line: 'skipped-intro' }])
    notices.broadcast(state({ cause: 'seek', positionMs: 10_000 }))
    notices.broadcast(state({ cause: 'seek', skip: 'intro' }))
    notices.broadcast(state({ cause: 'seek', positionMs: 20_000 }))
    expect(lines).toEqual([
      { line: 'skipped-intro' },
      { line: 'seeked', positionMs: 10_000, seekId: 1 },
      { line: 'skipped-intro' },
      { line: 'seeked', positionMs: 20_000, seekId: 2 },
    ])
  })

  it('요약 건너뛰기 · 모르는 skip 값은 이동 줄', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'seek', skip: 'recap' }))
    notices.broadcast(
      state({ cause: 'seek', skip: 'credits', positionMs: 3_000 }),
    )
    expect(lines).toEqual([
      { line: 'skipped-recap' },
      { line: 'seeked', positionMs: 3_000, seekId: 1 },
    ])
  })

  it('15: skip 칸 없는 이동(옛 방장 확장)은 이동 줄', () => {
    notices.broadcast(state())
    const old = state({ cause: 'seek', positionMs: 90_000 })
    delete old.skip
    notices.broadcast(old)
    expect(lines).toEqual([{ line: 'seeked', positionMs: 90_000, seekId: 1 }])
  })

  it('16: 멈추고 1초 안에 다시 재생하면 둘 다 없음', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'pause', status: 'PAUSED' }))
    vi.advanceTimersByTime(999)
    notices.broadcast(state({ cause: 'play', status: 'PLAYING' }))
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([])
  })

  it('17: 1초 넘게 멈춘 뒤 재생하면 두 줄', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'pause', status: 'PAUSED' }))
    vi.advanceTimersByTime(1_000)
    vi.advanceTimersByTime(10_000)
    notices.broadcast(state({ cause: 'play', status: 'PLAYING' }))
    expect(lines).toEqual([{ line: 'paused' }, { line: 'resumed' }])
  })

  it('멈춘 채 이동하고 재생하면 이동 줄만(묶음으로 cause가 seek이어도)', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'pause', status: 'PAUSED' }))
    vi.advanceTimersByTime(500)
    notices.broadcast(
      state({ cause: 'seek', status: 'PLAYING', positionMs: 30_000 }),
    )
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([{ line: 'seeked', positionMs: 30_000, seekId: 1 }])
  })

  it('18: 버퍼링·광고 뒤 재생은 줄 없음', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'buffer', status: 'BUFFERING' }))
    notices.broadcast(state({ cause: 'play', status: 'PLAYING' }))
    notices.broadcast(state({ cause: 'ad', status: 'AD' }))
    notices.broadcast(state({ cause: 'ad', status: 'PLAYING' }))
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([])
  })

  it('준비중에서 멈춤은 줄 없음(첫 보고 전)', () => {
    notices.broadcast(state({ status: 'PREPARING' }))
    notices.broadcast(state({ cause: 'newhost', status: 'PAUSED' }))
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([])
  })

  it('19: 회차가 바뀌면 회차 줄, 기다리던 멈춤 줄 버림 · 이동 묶기 끝', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'seek', positionMs: 1_300_000 }))
    notices.broadcast(state({ cause: 'pause', status: 'PAUSED' }))
    notices.broadcast(
      state({
        cause: 'episode',
        status: 'PLAYING',
        positionMs: 0,
        episode: { cowatchEpisodeId: 5 },
      }),
    )
    notices.broadcast(
      state({
        cause: 'seek',
        positionMs: 5_000,
        episode: { cowatchEpisodeId: 5 },
      }),
    )
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([
      { line: 'seeked', positionMs: 1_300_000, seekId: 1 },
      { line: 'episode-changed' },
      { line: 'seeked', positionMs: 5_000, seekId: 2 },
    ])
  })

  it('21: 기다리는 중 reset이면 줄 없음 · 다음 방송은 다시 기준', () => {
    notices.broadcast(state())
    notices.broadcast(state({ cause: 'pause', status: 'PAUSED' }))
    vi.advanceTimersByTime(500)
    notices.reset()
    notices.broadcast(state({ cause: 'seek' }))
    vi.advanceTimersByTime(5_000)
    expect(lines).toEqual([])
  })
})

describe('playbackTimeText', () => {
  it.each([
    [45_000, '45초', '0:45'],
    [720_000, '12분', '12:00'],
    [724_900, '12분 4초', '12:04'],
    [3_720_000, '1시간 2분', '1:02:00'],
    [0, '0초', '0:00'],
  ])('22: %d ms → %s · %s', (ms, ko, en) => {
    expect(playbackTimeText(ms, 'ko')).toBe(ko)
    expect(playbackTimeText(ms, 'en')).toBe(en)
  })
})
