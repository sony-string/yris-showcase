import { describe, expect, it } from 'vitest'
import type { CowatchBotProgress } from '@/schemas/cowatch-bots'
import { formatRemaining, isReportStale, shownPosition } from './progress'

/** 위치 외삽·보고 끊김 (SPEC-FDH-307-admin-fe §4 케이스 86, §3.3). */

const REPORTED = Date.parse('2026-10-20T00:00:00Z')

function progress(
  overrides: Partial<CowatchBotProgress> = {},
): CowatchBotProgress {
  return {
    roomId: 'r_1',
    roomTitle: '진격의 거인 정주행',
    roomOpenedAt: '2026-10-19T23:40:00Z',
    episode: {
      cowatchEpisodeId: 5007,
      seasonNumber: 1,
      episodeNumber: 7,
      titleKo: null,
    },
    nextEpisode: null,
    positionMs: 750_000,
    episodeLengthMs: 1_560_000,
    viewerCount: 3,
    roundIndex: 7,
    roundTotal: 94,
    connection: 'CONNECTED',
    ...overrides,
  }
}

const running = {
  status: 'RUNNING',
  lastReportAt: new Date(REPORTED).toISOString(),
}

describe('케이스 86 — 위치 멈춤·상한', () => {
  it('운영 중·연결됨이면 보고 뒤 지난 시간을 더한다', () => {
    expect(shownPosition(running, progress(), REPORTED + 30_000)).toStrictEqual(
      {
        shownMs: 780_000,
        lengthMs: 1_560_000,
        remainingMs: 780_000,
        ratio: 0.5,
      },
    )
  })

  it('RECONNECTING이면 positionMs 그대로', () => {
    expect(
      shownPosition(
        running,
        progress({ connection: 'RECONNECTING' }),
        REPORTED + 30_000,
      ).shownMs,
    ).toBe(750_000)
  })

  it('보고 끊김(60초 넘음)이면 positionMs 그대로', () => {
    expect(shownPosition(running, progress(), REPORTED + 61_000).shownMs).toBe(
      750_000,
    )
  })

  it('positionMs 1,550,000에 30초면 1,560,000에서 멈춘다(남은 0초)', () => {
    const shown = shownPosition(
      running,
      progress({ positionMs: 1_550_000 }),
      REPORTED + 30_000,
    )
    expect(shown.shownMs).toBe(1_560_000)
    expect(shown.remainingMs).toBe(0)
    expect(shown.ratio).toBe(1)
    expect(formatRemaining(shown.remainingMs)).toBe('0초')
  })
})

describe('보고 끊김', () => {
  it('RUNNING·OPENING이고 마지막 보고가 60초를 넘으면 끊김, OFF는 보지 않는다', () => {
    const at = new Date(REPORTED).toISOString()
    expect(
      isReportStale({ status: 'RUNNING', lastReportAt: at }, REPORTED + 60_000),
    ).toBe(false)
    expect(
      isReportStale({ status: 'RUNNING', lastReportAt: at }, REPORTED + 60_001),
    ).toBe(true)
    expect(
      isReportStale(
        { status: 'OPENING', lastReportAt: at },
        REPORTED + 120_000,
      ),
    ).toBe(true)
    expect(
      isReportStale({ status: 'OFF', lastReportAt: at }, REPORTED + 120_000),
    ).toBe(false)
    expect(
      isReportStale({ status: 'RUNNING', lastReportAt: null }, REPORTED),
    ).toBe(false)
  })
})

describe('남은 시간', () => {
  it.each([
    [810_000, '13분 30초'],
    [780_000, '13분'],
    [59_000, '59초'],
  ])('%i → %s', (ms, text) => {
    expect(formatRemaining(ms)).toBe(text)
  })
})
