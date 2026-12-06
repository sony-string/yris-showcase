import { create } from 'zustand'
import {
  SCHEDULE_WATCH_WINDOW_MS,
  type ScheduleWatch,
  type ScheduleWatchKind,
} from '@/lib/schedule-room-watch'

/**
 * 지켜보는 편성 방 — 막 편성한 편성의 봇 방, 화면을 켜 둔 채 맞은 방 열림·시작 시각의 편성, 편성표를 받았을
 * 때 따라잡은 편성(규칙은 `lib/schedule-room-watch.ts`). 로비의 지켜보기(`hooks/use-schedule-room-watch.ts`)가 읽고, 기다리던 것이
 * 오거나 90초가 지나면 뺀다.
 *
 * **메모리에만 산다**(`persist` 없음). 서버 데이터가 아니라 「무엇을 언제까지 지켜보는가」만 든다 — 편성·방은
 * TanStack Query 캐시에 있다. 같은 편성·같은 종류는 하나뿐이다(다시 넣으면 90초를 새로 센다).
 */

export type ScheduleWatchTarget = Pick<
  ScheduleWatch,
  'slotId' | 'startsAt' | 'kind'
>

interface ScheduleWatchState {
  watches: readonly ScheduleWatch[]
  /** 지켜보기를 더한다 — `now`부터 90초 동안. */
  addWatch: (target: ScheduleWatchTarget, now?: number) => void
  removeWatch: (slotId: string, kind: ScheduleWatchKind) => void
  /** 그 지켜보기 때문에 로비를 다시 받았다 — 횟수를 하나 올린다. */
  noteLobbyRefetch: (slotId: string, kind: ScheduleWatchKind) => void
}

function isSameWatch(
  watch: ScheduleWatch,
  slotId: string,
  kind: ScheduleWatchKind,
): boolean {
  return watch.slotId === slotId && watch.kind === kind
}

export const useScheduleWatchStore = create<ScheduleWatchState>((set) => ({
  watches: [],
  addWatch: ({ slotId, startsAt, kind }, now = Date.now()) =>
    set((state) => ({
      watches: [
        ...state.watches.filter((watch) => !isSameWatch(watch, slotId, kind)),
        {
          slotId,
          startsAt,
          kind,
          since: now,
          until: now + SCHEDULE_WATCH_WINDOW_MS,
          lobbyRefetches: 0,
        },
      ],
    })),
  noteLobbyRefetch: (slotId, kind) =>
    set((state) => ({
      watches: state.watches.map((watch) =>
        isSameWatch(watch, slotId, kind)
          ? { ...watch, lobbyRefetches: watch.lobbyRefetches + 1 }
          : watch,
      ),
    })),
  removeWatch: (slotId, kind) =>
    set((state) => ({
      watches: state.watches.filter(
        (watch) => !isSameWatch(watch, slotId, kind),
      ),
    })),
}))

/** 테스트 격리용 — `setState(_, true)`가 아니라 값만 비워 액션 참조가 날아가지 않는다. */
export function resetScheduleWatchStore(): void {
  useScheduleWatchStore.setState({ watches: [] })
}
