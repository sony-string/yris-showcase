import { describe, expect, it } from 'vitest'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import { roomSummary } from '@/test/cowatch-fixtures'
import {
  SCHEDULE_TRIGGER_DELAY_MS,
  SCHEDULE_TRIGGER_HORIZON_MS,
  SCHEDULE_WATCH_WINDOW_MS,
  isInRoomOpenWindow,
  isScheduledRoomListed,
  nextScheduleTriggers,
  nextWatchStep,
  nextWatchTickDelay,
  slotsNeedingWatch,
  type ScheduleWatch,
  type ScheduleWatchView,
} from './schedule-room-watch'

/** 수 14:40 KST. */
const NOW = Date.parse('2026-10-28T05:40:00Z')
const MINUTE_MS = 60_000
const HOUR_MS = 60 * MINUTE_MS

function slot(
  slotId: string,
  startsAt: number,
  status: string,
  roomId: string | null = null,
): ScheduleSlot {
  const template = buildMockWeekSchedule(new Date(NOW)).slots[0]
  if (template === undefined) throw new Error('편성표 목이 비었다')
  return {
    ...template,
    slotId,
    startsAt: new Date(startsAt).toISOString(),
    endsAt: new Date(startsAt + 26 * MINUTE_MS).toISOString(),
    status,
    roomId,
  }
}

function watchOf(
  kind: ScheduleWatch['kind'],
  startsAt: number,
  since = NOW,
): ScheduleWatch {
  return {
    slotId: 's1',
    startsAt: new Date(startsAt).toISOString(),
    kind,
    since,
    until: since + SCHEDULE_WATCH_WINDOW_MS,
    lobbyRefetches: 0,
  }
}

function view(overrides: Partial<ScheduleWatchView> = {}): ScheduleWatchView {
  return {
    now: NOW + 5_000,
    slots: [],
    scheduleFailedAt: null,
    lobbyRooms: [],
    ...overrides,
  }
}

describe('nextWatchTickDelay', () => {
  const start = NOW + 20 * MINUTE_MS

  it('지켜보기가 없으면 바퀴를 돌지 않는다', () => {
    expect(nextWatchTickDelay([], NOW)).toBeNull()
  })

  it('지켜보기를 시작하고 30초가 안 됐으면 2초, 30초부터는 5초 뒤 다시 본다', () => {
    const watches = [watchOf('open', start)]
    expect(nextWatchTickDelay(watches, NOW)).toBe(2_000)
    expect(nextWatchTickDelay(watches, NOW + 29_999)).toBe(2_000)
    expect(nextWatchTickDelay(watches, NOW + 30_000)).toBe(5_000)
    expect(nextWatchTickDelay(watches, NOW + 60_000)).toBe(5_000)
  })

  it('가장 늦게 시작한 지켜보기가 간격을 정한다 — 새로 더하면 다시 2초부터', () => {
    const older = watchOf('open', start, NOW - 60_000)
    const fresh = watchOf('start', start, NOW - 10_000)
    expect(nextWatchTickDelay([older], NOW)).toBe(5_000)
    expect(nextWatchTickDelay([older, fresh], NOW)).toBe(2_000)
    expect(nextWatchTickDelay([fresh, older], NOW + 20_000)).toBe(5_000)
  })

  it('시간이 다 된 지켜보기가 남아 있으면 5초 뒤 한 번 더 돌아 뺀다', () => {
    const expired = watchOf('open', start, NOW - SCHEDULE_WATCH_WINDOW_MS)
    expect(nextWatchTickDelay([expired], NOW)).toBe(5_000)
  })
})

describe('isInRoomOpenWindow', () => {
  it('시작 1시간 전부터는 방 열림 창 안이다', () => {
    expect(isInRoomOpenWindow(new Date(NOW + HOUR_MS).toISOString(), NOW)).toBe(
      true,
    )
    expect(
      isInRoomOpenWindow(new Date(NOW + 20 * MINUTE_MS).toISOString(), NOW),
    ).toBe(true)
  })

  it('시작까지 1시간보다 더 남았거나 시각을 읽을 수 없으면 창 밖이다', () => {
    expect(
      isInRoomOpenWindow(new Date(NOW + HOUR_MS + 1).toISOString(), NOW),
    ).toBe(false)
    expect(isInRoomOpenWindow('언젠가', NOW)).toBe(false)
  })
})

describe('nextScheduleTriggers', () => {
  it('방이 이어지지 않은 예정 편성은 방 열림 시각과 시작 시각에 3초를 더한 때 지켜본다', () => {
    const start = NOW + 2 * HOUR_MS
    const triggers = nextScheduleTriggers(
      [slot('s1', start, 'SCHEDULED')],
      NOW,
      SCHEDULE_TRIGGER_HORIZON_MS,
    )

    expect(triggers).toStrictEqual([
      {
        slotId: 's1',
        startsAt: new Date(start).toISOString(),
        kind: 'open',
        fireAt: start - HOUR_MS + SCHEDULE_TRIGGER_DELAY_MS,
      },
      {
        slotId: 's1',
        startsAt: new Date(start).toISOString(),
        kind: 'start',
        fireAt: start + SCHEDULE_TRIGGER_DELAY_MS,
      },
    ])
  })

  it('입장 가능 편성은 시작 시각만 지켜본다', () => {
    const triggers = nextScheduleTriggers(
      [slot('s1', NOW + 30 * MINUTE_MS, 'OPEN', 'r_1')],
      NOW,
      SCHEDULE_TRIGGER_HORIZON_MS,
    )

    expect(triggers.map((trigger) => trigger.kind)).toStrictEqual(['start'])
  })

  it('이미 LIVE·끝난 편성은 지켜보지 않는다', () => {
    expect(
      nextScheduleTriggers(
        [
          slot('live', NOW - 10 * MINUTE_MS, 'LIVE', 'r_1'),
          slot('ended', NOW - 2 * HOUR_MS, 'ENDED'),
        ],
        NOW,
        SCHEDULE_TRIGGER_HORIZON_MS,
      ),
    ).toStrictEqual([])
  })

  it('지난 시각과 내다보는 시간보다 먼 시각은 뺀다', () => {
    // 방 열림 시각은 지났고 시작 시각만 남았다.
    const soon = slot('soon', NOW + 30 * MINUTE_MS, 'SCHEDULED')
    // 방 열림 시각도 6시간보다 멀다.
    const far = slot('far', NOW + 8 * HOUR_MS, 'SCHEDULED')

    const triggers = nextScheduleTriggers(
      [soon, far],
      NOW,
      SCHEDULE_TRIGGER_HORIZON_MS,
    )

    expect(
      triggers.map((trigger) => `${trigger.slotId}:${trigger.kind}`),
    ).toStrictEqual(['soon:start'])
  })

  it('3초를 더한 시각이 아직 오지 않았으면 방 열림 시각을 막 지났어도 남긴다', () => {
    const start = NOW + HOUR_MS - 1_000
    const triggers = nextScheduleTriggers(
      [slot('s1', start, 'SCHEDULED')],
      NOW,
      SCHEDULE_TRIGGER_HORIZON_MS,
    )

    expect(triggers[0]).toMatchObject({ kind: 'open', fireAt: NOW + 2_000 })
  })
})

describe('isScheduledRoomListed', () => {
  const startsAt = '2026-10-28T06:00:00Z'

  it('방 ID가 같거나 편성 시작 시각이 같은 방이 있으면 로비에 있는 것이다', () => {
    expect(
      isScheduledRoomListed([roomSummary({ roomId: 'r_1' })], 'r_1', startsAt),
    ).toBe(true)
    // 시각 표기가 달라도 같은 순간이면 같다.
    expect(
      isScheduledRoomListed(
        [
          roomSummary({
            roomId: 'r_2',
            scheduledStartsAt: '2026-10-28T06:00:00.000Z',
          }),
        ],
        null,
        startsAt,
      ),
    ).toBe(true)
  })

  it('다른 방·편성 방이 아닌 방만 있으면 없는 것이다', () => {
    expect(
      isScheduledRoomListed(
        [
          roomSummary({ roomId: 'r_plain' }),
          roomSummary({
            roomId: 'r_other',
            scheduledStartsAt: '2026-10-28T07:00:00Z',
          }),
        ],
        'r_1',
        startsAt,
      ),
    ).toBe(false)
  })
})

describe('slotsNeedingWatch', () => {
  it('방 열림 창 안인데 방이 이어지지 않은 예정 편성은 봇 방을 기다린다', () => {
    const start = NOW + 20 * MINUTE_MS

    expect(
      slotsNeedingWatch([slot('s1', start, 'SCHEDULED')], [], NOW),
    ).toStrictEqual([
      {
        key: 's1:pending',
        slotId: 's1',
        startsAt: new Date(start).toISOString(),
        kind: 'open',
      },
    ])
  })

  it('방 열림 창 밖·끝난 편성·방 없는 다른 상태는 기다리지 않는다', () => {
    expect(
      slotsNeedingWatch(
        [
          // 시작까지 1시간보다 더 남았다.
          slot('far', NOW + HOUR_MS + MINUTE_MS, 'SCHEDULED'),
          // 시작은 지났지만 끝 시각도 지났다.
          slot('past', NOW - HOUR_MS, 'SCHEDULED'),
          slot('ended', NOW - 10 * MINUTE_MS, 'ENDED'),
        ],
        [],
        NOW,
      ),
    ).toStrictEqual([])
  })

  it('방이 이어졌는데 캐시의 로비 방에 없으면 로비에 나타나기를 기다린다 — 열쇠는 편성과 방', () => {
    const open = slot('s1', NOW + 20 * MINUTE_MS, 'OPEN', 'r_bot')
    const live = slot('s2', NOW - 5 * MINUTE_MS, 'LIVE', 'r_live')

    expect(
      slotsNeedingWatch([open, live], [], NOW).map((need) => need.key),
    ).toStrictEqual(['s1:r_bot', 's2:r_live'])
  })

  it('로비 캐시에 그 편성의 방이 있으면(방 ID나 편성 시작 시각) 기다리지 않는다', () => {
    const start = NOW + 20 * MINUTE_MS

    expect(
      slotsNeedingWatch(
        [
          slot('s1', start, 'OPEN', 'r_bot'),
          slot('s2', NOW - 5 * MINUTE_MS, 'LIVE', 'r_live'),
        ],
        [
          roomSummary({ roomId: 'r_bot' }),
          roomSummary({
            roomId: 'r_other_id',
            scheduledStartsAt: new Date(NOW - 5 * MINUTE_MS).toISOString(),
          }),
        ],
        NOW,
      ),
    ).toStrictEqual([])
  })

  it('봇이 새 방을 다시 열면 열쇠가 바뀐다', () => {
    const start = NOW + 20 * MINUTE_MS

    expect(
      slotsNeedingWatch(
        [slot('s1', start, 'OPEN', 'r_reopened')],
        [roomSummary({ roomId: 'r_bot' })],
        NOW,
      ).map((need) => need.key),
    ).toStrictEqual(['s1:r_reopened'])
  })
})

describe('nextWatchStep', () => {
  const start = NOW + 20 * MINUTE_MS

  it('90초가 지나면 멈춘다', () => {
    expect(
      nextWatchStep(
        watchOf('open', start),
        view({ now: NOW + SCHEDULE_WATCH_WINDOW_MS }),
      ),
    ).toBe('stop')
  })

  it('지켜보는 사이 편성표를 받지 못하면 멈추고, 그 전의 실패는 보지 않는다', () => {
    const slots = [slot('s1', start, 'SCHEDULED')]
    expect(
      nextWatchStep(
        watchOf('open', start),
        view({ slots, scheduleFailedAt: NOW + 1 }),
      ),
    ).toBe('stop')
    expect(
      nextWatchStep(
        watchOf('open', start),
        view({ slots, scheduleFailedAt: NOW - 1 }),
      ),
    ).toBe('refetchSchedule')
  })

  it('편성이 편성표에서 빠졌거나 끝났으면 멈춘다', () => {
    expect(nextWatchStep(watchOf('open', start), view({ slots: [] }))).toBe(
      'stop',
    )
    expect(
      nextWatchStep(
        watchOf('start', start),
        view({ slots: [slot('s1', start, 'ENDED')] }),
      ),
    ).toBe('stop')
  })

  it('방이 아직 이어지지 않았거나 편성표를 받기 전이면 편성표를 다시 받는다', () => {
    expect(
      nextWatchStep(
        watchOf('open', start),
        view({ slots: [slot('s1', start, 'SCHEDULED')] }),
      ),
    ).toBe('refetchSchedule')
    expect(
      nextWatchStep(watchOf('open', start), view({ slots: undefined })),
    ).toBe('refetchSchedule')
  })

  it('편성에 방이 이어졌는데 로비 캐시에 없으면 로비를 다시 받는다', () => {
    expect(
      nextWatchStep(
        watchOf('open', start),
        view({ slots: [slot('s1', start, 'OPEN', 'r_bot')] }),
      ),
    ).toBe('refetchLobby')
  })

  it('방이 이어진 뒤 로비를 두 번 다시 받았는데도 목록에 없으면 멈춘다(조건이 그 방을 가린 것)', () => {
    const slots = [slot('s1', start, 'OPEN', 'r_bot')]
    expect(
      nextWatchStep(
        { ...watchOf('open', start), lobbyRefetches: 1 },
        view({ slots }),
      ),
    ).toBe('refetchLobby')
    expect(
      nextWatchStep(
        { ...watchOf('open', start), lobbyRefetches: 2 },
        view({ slots }),
      ),
    ).toBe('stop')
  })

  it('로비 캐시에 그 편성의 방이 있으면 봇 방 지켜보기가 끝난다', () => {
    expect(
      nextWatchStep(
        watchOf('open', start),
        view({
          slots: [slot('s1', start, 'OPEN', 'r_bot')],
          lobbyRooms: [roomSummary({ roomId: 'r_bot' })],
        }),
      ),
    ).toBe('satisfied')
    // 편성표를 다시 받기 전이라도 로비에 편성 시작 시각이 같은 방이 보이면 끝난다.
    expect(
      nextWatchStep(
        watchOf('open', start),
        view({
          slots: [slot('s1', start, 'SCHEDULED')],
          lobbyRooms: [
            roomSummary({
              roomId: 'r_bot',
              scheduledStartsAt: new Date(start).toISOString(),
            }),
          ],
        }),
      ),
    ).toBe('satisfied')
  })

  it('시작 지켜보기는 편성이 LIVE가 되면 끝나고, 그 전에는 편성표를 다시 받는다', () => {
    expect(
      nextWatchStep(
        watchOf('start', start),
        view({ slots: [slot('s1', start, 'OPEN', 'r_bot')] }),
      ),
    ).toBe('refetchSchedule')
    expect(
      nextWatchStep(
        watchOf('start', start),
        view({ slots: [slot('s1', start, 'LIVE', 'r_bot')] }),
      ),
    ).toBe('satisfied')
  })
})
