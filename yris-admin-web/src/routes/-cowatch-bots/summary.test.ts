import { describe, expect, it } from 'vitest'
import {
  episodeLengthSec,
  formatClock,
  formatLeadBefore,
  formatLengthRange,
  formatRoundTotal,
  roundSummary,
} from './summary'

/** 한 바퀴 요약·회차 길이 (SPEC-FDH-307-admin-fe §4 케이스 57·58 · §3.3). */

function episode(
  cowatchEpisodeId: number,
  runtimeSec: number | null,
  linked = true,
) {
  return {
    cowatchEpisodeId,
    runtimeSec,
    links: linked ? [netflixLink(cowatchEpisodeId * 10)] : [],
  }
}

/** 넷플릭스 링크 한 줄(작품 조회 `links[]`) — 넷플릭스 링크에는 길이가 없다. */
function netflixLink(videoId: number) {
  return {
    provider: 'NETFLIX',
    videoId: String(videoId),
    titleId: '91000000',
    linkSource: 'AUTO',
    goneVideoId: null,
    runtimeSec: null,
  }
}

describe('케이스 58 — 회차 길이', () => {
  it('러닝타임에서 앞당김을 빼고 최소 60초다', () => {
    expect(episodeLengthSec(1560, 90)).toBe(1470)
    expect(episodeLengthSec(100, 90)).toBe(60)
  })

  it('러닝타임이 null·0·음수면 1,440초로 친다(앞당김 0)', () => {
    expect(episodeLengthSec(null, 0)).toBe(1440)
    expect(episodeLengthSec(0, 0)).toBe(1440)
    expect(episodeLengthSec(-5, 0)).toBe(1440)
  })
})

describe('케이스 57 — 한 바퀴 요약', () => {
  it('진격의 거인 94화 모두 1,560초·링크 있음·앞당김 0', () => {
    const episodes = Array.from({ length: 94 }, (_, index) =>
      episode(index + 1, 1560),
    )
    const summary = roundSummary(episodes, 1, 94, 0, 'NETFLIX')
    expect(summary).toStrictEqual({
      playable: 94,
      skipped: 0,
      minLengthSec: 1560,
      maxLengthSec: 1560,
      totalSec: 94 * 1560,
      missingRuntime: 0,
    })
    expect(`${summary?.playable}화`).toBe('94화')
    expect(`${summary?.skipped}화`).toBe('0화')
    expect(formatLengthRange(1560, 1560)).toBe('26:00')
    expect(formatRoundTotal(summary?.totalSec ?? 0)).toBe('약 40시간 44분')
    expect(formatLeadBefore(120)).toBe('2분 전')
  })

  const episodes = [
    episode(1, 1560),
    episode(2, 1560, false),
    episode(3, null),
    episode(4, 1500),
    episode(5, 1560, false),
    episode(6, 0),
  ]

  it('시작~끝(둘 포함) 중 링크 있는 회차만 돌고 나머지는 건너뜀으로 센다', () => {
    expect(roundSummary(episodes, 1, 5, 0, 'NETFLIX')).toStrictEqual({
      playable: 3,
      skipped: 2,
      minLengthSec: 1440,
      maxLengthSec: 1560,
      totalSec: 1560 + 1440 + 1500,
      missingRuntime: 1,
    })
  })

  it('러닝타임 0인 회차도 러닝타임 없는 회차로 센다', () => {
    expect(roundSummary(episodes, 3, 6, 0, 'NETFLIX')?.missingRuntime).toBe(2)
  })

  it('앞당김이 회차마다 빠진다', () => {
    expect(roundSummary(episodes, 1, 1, 90, 'NETFLIX')?.totalSec).toBe(1470)
  })

  it('시작이 끝보다 뒤거나 작품에 없으면 null이다', () => {
    expect(roundSummary(episodes, 4, 1, 0, 'NETFLIX')).toBeNull()
    expect(roundSummary(episodes, 99, 1, 0, 'NETFLIX')).toBeNull()
  })
})

describe('W19 — TVING 봇의 한 바퀴', () => {
  /** 넷플릭스 링크(길이 없음) + TVING 링크(`tvingSec`), 회차 러닝타임 1,560초. */
  function both(cowatchEpisodeId: number, tvingSec: number | null) {
    return {
      cowatchEpisodeId,
      runtimeSec: 1560,
      links: [
        netflixLink(cowatchEpisodeId * 10),
        {
          provider: 'TVING',
          videoId: `E${cowatchEpisodeId}`,
          titleId: 'P001336142',
          linkSource: 'AUTO',
          goneVideoId: null,
          runtimeSec: tvingSec,
        },
      ],
    }
  }

  const episodes = [
    both(1, 1446),
    both(2, 1440),
    episode(3, 1560),
    both(4, null),
  ]

  it('도는 회차는 TVING 링크 회차, 길이는 TVING 초(없으면 회차 러닝타임)', () => {
    expect(roundSummary(episodes, 1, 4, 0, 'TVING')).toStrictEqual({
      playable: 3,
      skipped: 1,
      minLengthSec: 1440,
      maxLengthSec: 1560,
      totalSec: 1446 + 1440 + 1560,
      missingRuntime: 0,
    })
    expect(roundSummary(episodes, 1, 4, 0, 'NETFLIX')?.totalSec).toBe(4 * 1560)
  })

  it('앞당김은 OTT와 상관없이 받은 값 그대로 뺀다(SD-25) — 1,446초에 60초면 1,386초', () => {
    expect(roundSummary(episodes, 1, 1, 60, 'TVING')?.totalSec).toBe(1386)
  })
})

describe('표기', () => {
  it('mm:ss, 60분부터 h:mm:ss', () => {
    expect(formatClock(1560)).toBe('26:00')
    expect(formatClock(750)).toBe('12:30')
    expect(formatClock(3599)).toBe('59:59')
    expect(formatClock(3600)).toBe('1:00:00')
  })

  it('화당 길이는 최소~최대, 같으면 하나', () => {
    expect(formatLengthRange(1560, 1560)).toBe('26:00')
    expect(formatLengthRange(1440, 1560)).toBe('24:00~26:00')
  })

  it('한 바퀴는 「약 H시간 M분」, 1시간 미만이면 「약 M분」, 초는 버린다', () => {
    expect(formatRoundTotal(59 * 60 + 59)).toBe('약 59분')
    expect(formatRoundTotal(60 * 60)).toBe('약 1시간 0분')
  })

  it('대기 안내 시점은 60초 미만 「n초 전」, 60의 배수 「n분 전」, 그 밖 「n분 m초 전」', () => {
    expect(formatLeadBefore(10)).toBe('10초 전')
    expect(formatLeadBefore(59)).toBe('59초 전')
    expect(formatLeadBefore(60)).toBe('1분 전')
    expect(formatLeadBefore(61)).toBe('1분 1초 전')
    expect(formatLeadBefore(90)).toBe('1분 30초 전')
    expect(formatLeadBefore(600)).toBe('10분 전')
  })
})
