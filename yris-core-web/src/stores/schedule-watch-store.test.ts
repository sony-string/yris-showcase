import { describe, expect, it } from 'vitest'
import { SCHEDULE_WATCH_WINDOW_MS } from '@/lib/schedule-room-watch'
import { useScheduleWatchStore } from './schedule-watch-store'

const NOW = Date.parse('2026-10-28T05:40:00Z')
const STARTS_AT = '2026-10-28T06:00:00Z'

describe('schedule-watch-store', () => {
  it('지켜보기를 더하면 지금부터 90초 동안 지켜본다', () => {
    useScheduleWatchStore
      .getState()
      .addWatch({ slotId: 's1', startsAt: STARTS_AT, kind: 'open' }, NOW)

    expect(useScheduleWatchStore.getState().watches).toStrictEqual([
      {
        slotId: 's1',
        startsAt: STARTS_AT,
        kind: 'open',
        since: NOW,
        until: NOW + SCHEDULE_WATCH_WINDOW_MS,
        lobbyRefetches: 0,
      },
    ])
  })

  it('로비를 다시 받은 횟수는 그 지켜보기에만 쌓인다', () => {
    const { addWatch, noteLobbyRefetch } = useScheduleWatchStore.getState()
    addWatch({ slotId: 's1', startsAt: STARTS_AT, kind: 'open' }, NOW)
    addWatch({ slotId: 's2', startsAt: STARTS_AT, kind: 'open' }, NOW)

    noteLobbyRefetch('s1', 'open')
    noteLobbyRefetch('s1', 'open')

    const counts = useScheduleWatchStore
      .getState()
      .watches.map((watch) => [watch.slotId, watch.lobbyRefetches])
    expect(counts).toStrictEqual([
      ['s1', 2],
      ['s2', 0],
    ])
  })

  it('같은 편성·같은 종류는 하나만 두고 90초를 새로 센다', () => {
    const { addWatch } = useScheduleWatchStore.getState()
    addWatch({ slotId: 's1', startsAt: STARTS_AT, kind: 'open' }, NOW)
    addWatch({ slotId: 's1', startsAt: STARTS_AT, kind: 'open' }, NOW + 10_000)
    addWatch({ slotId: 's1', startsAt: STARTS_AT, kind: 'start' }, NOW)

    const { watches } = useScheduleWatchStore.getState()
    expect(watches.map((watch) => [watch.kind, watch.since])).toStrictEqual([
      ['open', NOW + 10_000],
      ['start', NOW],
    ])
  })

  it('빼면 그 편성의 그 종류만 빠진다', () => {
    const { addWatch, removeWatch } = useScheduleWatchStore.getState()
    addWatch({ slotId: 's1', startsAt: STARTS_AT, kind: 'open' }, NOW)
    addWatch({ slotId: 's1', startsAt: STARTS_AT, kind: 'start' }, NOW)

    removeWatch('s1', 'open')

    expect(
      useScheduleWatchStore.getState().watches.map((watch) => watch.kind),
    ).toStrictEqual(['start'])
  })
})
