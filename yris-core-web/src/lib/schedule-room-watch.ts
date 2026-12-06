import { SCHEDULE_ROOM_OPEN_LEAD_MS } from '@/lib/cowatch-schedule-time'
import type { RoomSummary } from '@/schemas/cowatch'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'

/**
 * 편성 방 지켜보기 — 봇이 편성 방을 여는 때와 방송이 시작되는 때에 편성표·로비를 짧게 다시 불러, 새로고침
 * 없이 로비에 봇 방과 「지금 실시간 방송중!」 띠가 나타나게 한다. 로비 조회 설정(FDH-252)은 건드리지 않고
 * 캐시를 무효로 만들기만 한다. 여기는 시각·판정 순수 함수이고, 타이머·캐시는
 * `hooks/use-schedule-room-watch.ts`가 맡는다.
 *
 * 봇은 편성 시작 1시간 전에 방을 연다. admin-api가 5초마다 편성을 보고 봇을 띄우므로 방은 편성을 저장하거나
 * 방 열림 시각이 온 뒤 몇 초 늦게 나타난다(편성표 계약 v2). 편성 상태는 SCHEDULED → OPEN(방이 살아 있고 시작
 * 전) → LIVE(시작 지남)이고, `roomId`는 OPEN·LIVE일 때만 있다.
 */

/** 무엇을 기다리는가 — `open`은 봇 방이 로비에 나타나기, `start`는 편성이 LIVE가 되기. */
export type ScheduleWatchKind = 'open' | 'start'

export interface ScheduleWatch {
  slotId: string
  /** 편성 시작 시각(ISO) — 로비 방 요약의 `scheduledStartsAt`과 맞춰 본다. */
  startsAt: string
  kind: ScheduleWatchKind
  /** 지켜보기 시작한 시각(ms). 이 뒤에 편성표를 받지 못하면 멈춘다. */
  since: number
  /** 이 시각(ms)이 지나면 조용히 멈춘다. */
  until: number
  /** 방이 이어진 뒤 로비를 다시 받은 횟수 — `SCHEDULE_WATCH_MAX_LOBBY_REFETCHES`에 닿으면 멈춘다. */
  lobbyRefetches: number
}

/** 지켜보는 시간 — 봇은 몇 초 안에 방을 열지만, 봇이 늦거나 응답이 늦어도 놓치지 않게 넉넉히 둔다. */
export const SCHEDULE_WATCH_WINDOW_MS = 90_000
/** 지켜보기를 막 시작한 뒤 빨리 다시 부르는 동안 — 봇이 방을 여는 몇 초를 이 안에 잡는다. */
export const SCHEDULE_WATCH_FAST_PHASE_MS = 30_000
/** 빨리 다시 부르는 동안의 간격. */
export const SCHEDULE_WATCH_FAST_TICK_MS = 2_000
/** 그 뒤 지켜보기가 끝날 때까지 다시 부르는 간격. */
export const SCHEDULE_WATCH_TICK_MS = 5_000
/**
 * 방이 이어진 뒤 로비를 다시 받는 횟수 상한 — 방이 생기면 로비 응답에 이미 있으므로 곧바로 한 번, 늦게 반영될
 * 때를 위해 한 번 더면 된다. 그래도 목록에 없으면 지금 탭·작품·검색이 그 방을 가린 것이라 더 받아도 소용없다.
 * 로비는 무한 목록이라 다시 받을 때마다 받아 둔 페이지를 모두 다시 부르므로(FDH-252) 넉넉히 두지 않는다.
 */
export const SCHEDULE_WATCH_MAX_LOBBY_REFETCHES = 2
/**
 * 로비가 떠 있는 동안 편성표를 다시 받는 간격 — 다른 탭·다른 회원·어드민이 넣은 편성과 봇이 연 방을 1분 안에
 * 알아챈다(`slotsNeedingWatch`). 탭이 숨겨져 있으면 받지 않는다(TanStack 기본값).
 */
export const SCHEDULE_REFRESH_MS = 60_000
/** 방 열림·시작 시각에서 이만큼 뒤에 지켜보기를 시작한다 — 기기 시계가 조금 빨라도 그 시각을 넘긴 뒤에 묻게. */
export const SCHEDULE_TRIGGER_DELAY_MS = 3_000
/** 이만큼 안에 오는 시각만 타이머를 건다 — 더 먼 시각은 이 시간이 지난 뒤 다시 센다. */
export const SCHEDULE_TRIGGER_HORIZON_MS = 6 * 60 * 60_000

/**
 * 다음 지켜보기 바퀴까지 기다릴 시간 — 가장 늦게 시작한 지켜보기가 30초가 안 됐으면 2초, 그 뒤로는 5초. 새
 * 지켜보기가 더해지면(편성 직후·방 열림/시작 시각·따라잡기) 다시 2초부터다. 지켜보기가 없으면 null(멈춘다).
 * 시간이 다 된 지켜보기를 빼는 것도 바퀴가 하므로, 남아 있는 한 한 번 더 돈다.
 */
export function nextWatchTickDelay(
  watches: readonly Pick<ScheduleWatch, 'since'>[],
  now: number,
): number | null {
  if (watches.length === 0) return null
  const youngestSince = Math.max(...watches.map((watch) => watch.since))
  return now - youngestSince < SCHEDULE_WATCH_FAST_PHASE_MS
    ? SCHEDULE_WATCH_FAST_TICK_MS
    : SCHEDULE_WATCH_TICK_MS
}

/** 방 열림 창(시작 1시간 전부터) 안인가 — 막 편성한 편성이 여기 들면 봇이 곧 방을 연다. */
export function isInRoomOpenWindow(startsAt: string, now: number): boolean {
  const start = Date.parse(startsAt)
  return !Number.isNaN(start) && now >= start - SCHEDULE_ROOM_OPEN_LEAD_MS
}

/** 지켜보기를 시작할 때 하나. */
export interface ScheduleTrigger {
  slotId: string
  startsAt: string
  kind: ScheduleWatchKind
  /** 지켜보기를 시작할 시각(ms). */
  fireAt: number
}

/**
 * 지금부터 `horizonMs` 안에 오는 지켜보기 시각 — 이어진 방이 없는 예정 편성의 방 열림 시각(시작 − 1시간)과
 * 아직 LIVE가 아닌 편성(예정·입장 가능)의 시작 시각에 `SCHEDULE_TRIGGER_DELAY_MS`를 더한 때다. 이미 지난
 * 시각은 뺀다 — 타이머가 울리기 직전에 다시 세도 그 타이머가 빠지지 않게 더한 뒤의 시각으로 본다.
 */
export function nextScheduleTriggers(
  slots: readonly ScheduleSlot[],
  now: number,
  horizonMs: number,
): ScheduleTrigger[] {
  const isAhead = (at: number) => at > now && at <= now + horizonMs
  const triggers: ScheduleTrigger[] = []
  for (const slot of slots) {
    const start = Date.parse(slot.startsAt)
    if (Number.isNaN(start)) continue
    const { slotId, startsAt, status } = slot
    const openAt =
      start - SCHEDULE_ROOM_OPEN_LEAD_MS + SCHEDULE_TRIGGER_DELAY_MS
    if (status === 'SCHEDULED' && slot.roomId === null && isAhead(openAt)) {
      triggers.push({ slotId, startsAt, kind: 'open', fireAt: openAt })
    }
    const startAt = start + SCHEDULE_TRIGGER_DELAY_MS
    if ((status === 'SCHEDULED' || status === 'OPEN') && isAhead(startAt)) {
      triggers.push({ slotId, startsAt, kind: 'start', fireAt: startAt })
    }
  }
  return triggers
}

/**
 * 캐시의 로비 방 중에 그 편성의 방이 있는가 — 방 ID가 같거나, 편성 시작 시각(`scheduledStartsAt`)이 같다.
 * 편성은 겹칠 수 없고 편성이 새 방으로 옮겨 가면 옛 방의 값이 지워져, 시작 시각이 같은 방은 그 편성의 방이다.
 */
export function isScheduledRoomListed(
  rooms: readonly RoomSummary[],
  roomId: string | null,
  startsAt: string,
): boolean {
  const start = Date.parse(startsAt)
  return rooms.some(
    (room) =>
      (roomId !== null && room.roomId === roomId) ||
      (room.scheduledStartsAt !== null &&
        Date.parse(room.scheduledStartsAt) === start),
  )
}

/** 편성표를 받았을 때 따라잡아 지켜볼 편성 하나. */
export interface ScheduleCatchUp {
  /**
   * 같은 처지를 한 번만 지켜보게 하는 열쇠 — 방을 기다리는 편성은 `<편성 ID>:pending`, 방이 이어진 편성은
   * `<편성 ID>:<방 ID>`(봇이 새 방을 다시 열면 열쇠가 바뀌어 다시 지켜본다).
   */
  key: string
  slotId: string
  startsAt: string
  kind: ScheduleWatchKind
}

/**
 * 편성표를 받았을 때 따라잡아 지켜볼 편성 — 이 탭이 편성하지 않았거나(다른 탭·다른 회원·어드민) 방 열림
 * 시각이 이미 지나 타이머(`nextScheduleTriggers`)가 걸리지 않은 편성도 로비가 놓치지 않게 한다.
 * - 방 열림 창 안(시작 1시간 전부터 끝 전까지)인데 아직 방이 이어지지 않은 예정 편성 — 봇이 곧 방을 연다.
 * - 방이 이어졌는데(입장 가능·방송 중) 캐시의 로비 방에 그 방이 없는 편성 — 로비를 다시 받아야 보인다.
 *
 * 둘 다 봇 방이 로비에 나타나기를 기다린다(`open`). 같은 처지를 거듭 지켜보지 않는 일은 `key`로 부르는
 * 쪽이 한다.
 */
export function slotsNeedingWatch(
  slots: readonly ScheduleSlot[],
  lobbyRooms: readonly RoomSummary[],
  now: number,
): ScheduleCatchUp[] {
  const needs: ScheduleCatchUp[] = []
  for (const slot of slots) {
    const { slotId, startsAt, status, roomId } = slot
    const end = Date.parse(slot.endsAt)
    if (Number.isNaN(end) || now >= end) continue
    if (roomId === null) {
      if (status === 'SCHEDULED' && isInRoomOpenWindow(startsAt, now)) {
        needs.push({ key: `${slotId}:pending`, slotId, startsAt, kind: 'open' })
      }
    } else if (
      status !== 'ENDED' &&
      !isScheduledRoomListed(lobbyRooms, roomId, startsAt)
    ) {
      needs.push({ key: `${slotId}:${roomId}`, slotId, startsAt, kind: 'open' })
    }
  }
  return needs
}

/** 지켜보기가 지금 볼 것. */
export interface ScheduleWatchView {
  now: number
  /** 캐시의 이번 주 편성 — 아직 받지 못했으면 undefined. */
  slots: readonly ScheduleSlot[] | undefined
  /** 편성표를 마지막으로 받지 못한 시각(ms) — 지금 오류 상태가 아니면 null. */
  scheduleFailedAt: number | null
  /** 캐시에 있는 로비 방 요약 전부. */
  lobbyRooms: readonly RoomSummary[]
}

/**
 * 지켜보기 한 번의 다음 걸음.
 * - `satisfied`: 기다리던 것이 왔다 — 봇 방이 로비 캐시에 있다(`open`), 편성이 LIVE다(`start`).
 * - `stop`: 조용히 멈춘다 — 시간이 다 됐거나, 지켜보는 사이 편성표를 받지 못했거나, 편성이 취소·종료됐다.
 * - `refetchSchedule`: 편성표를 다시 받는다 — 아직 방이 이어지지 않았거나 LIVE가 아니다.
 * - `refetchLobby`: 편성표에는 방이 이어졌는데 로비 캐시에 그 방이 없다 — 로비를 다시 받는다.
 */
export type ScheduleWatchStep =
  'satisfied' | 'stop' | 'refetchSchedule' | 'refetchLobby'

export function nextWatchStep(
  watch: ScheduleWatch,
  view: ScheduleWatchView,
): ScheduleWatchStep {
  if (view.now >= watch.until) return 'stop'
  if (view.scheduleFailedAt !== null && view.scheduleFailedAt >= watch.since) {
    return 'stop'
  }
  const slot = view.slots?.find(
    (candidate) => candidate.slotId === watch.slotId,
  )
  if (
    watch.kind === 'open' &&
    isScheduledRoomListed(view.lobbyRooms, slot?.roomId ?? null, watch.startsAt)
  ) {
    return 'satisfied'
  }
  if (view.slots === undefined) return 'refetchSchedule'
  // 취소됐거나 이번 주 편성표에서 빠진 편성, 끝난 편성은 더 기다릴 것이 없다.
  if (slot === undefined || slot.status === 'ENDED') return 'stop'
  if (watch.kind === 'start') {
    return slot.status === 'LIVE' ? 'satisfied' : 'refetchSchedule'
  }
  if (slot.roomId === null) return 'refetchSchedule'
  return watch.lobbyRefetches < SCHEDULE_WATCH_MAX_LOBBY_REFETCHES
    ? 'refetchLobby'
    : 'stop'
}
