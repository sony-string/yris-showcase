import { useEffect, useRef, useState } from 'react'
import {
  useQuery,
  useQueryClient,
  type InfiniteData,
  type QueryClient,
} from '@tanstack/react-query'
import { cowatchSpotlightQueryOptions } from '@/api/cowatch-rooms'
import { weekScheduleQueryOptions } from '@/api/cowatch-schedule'
import {
  SCHEDULE_REFRESH_MS,
  SCHEDULE_TRIGGER_HORIZON_MS,
  nextScheduleTriggers,
  nextWatchStep,
  nextWatchTickDelay,
  slotsNeedingWatch,
  type ScheduleWatch,
} from '@/lib/schedule-room-watch'
import type { LobbyPage, RoomSummary } from '@/schemas/cowatch'
import type { ScheduleSlot, WeekSchedule } from '@/schemas/cowatch-schedule'
import { useScheduleWatchStore } from '@/stores/schedule-watch-store'

/**
 * 로비 목록 쿼리 키의 머리 — 조건(탭·작품·검색어·정렬)이 다른 목록을 모두 잡는다
 * (`lobbyRoomsInfiniteQueryOptions`의 키).
 */
const LOBBY_QUERY_PREFIX = ['cowatch-rooms', 'lobby'] as const
const SCHEDULE_KEY = weekScheduleQueryOptions().queryKey
const SPOTLIGHT_KEY = cowatchSpotlightQueryOptions().queryKey

/** 받는 중이면 끊지 않고 그 응답을 기다린다 — 응답이 바퀴 간격보다 늦어도 요청이 쌓이거나 끝없이 다시 시작하지 않게. */
const KEEP_IN_FLIGHT = { cancelRefetch: false }

function selectSlots(schedule: WeekSchedule) {
  return schedule.slots
}

/** 캐시에 있는 로비 방 요약 전부 — 로비 목록 모든 조건·모든 페이지와 메인 같이보기 블록. */
function cachedLobbyRooms(queryClient: QueryClient): RoomSummary[] {
  const lobby = queryClient
    .getQueriesData<InfiniteData<LobbyPage>>({ queryKey: LOBBY_QUERY_PREFIX })
    .flatMap(([, data]) => data?.pages ?? [])
    .flatMap((page) => page.items)
  return [...lobby, ...(queryClient.getQueryData(SPOTLIGHT_KEY)?.items ?? [])]
}

interface CheckScheduleWatchesOptions {
  /**
   * 편성표를 다시 받아야 하는 지켜보기가 있으면 다시 받는다. 편성표를 막 받은 자리에서 볼 때는 끈다 — 켜 두면
   * 받을 때마다 또 받아 끝없이 돈다.
   */
  refetchSchedule: boolean
}

/**
 * 지켜보기 한 번 보기 — 탭이 숨겨져 있으면 건너뛴다(돌아오면 TanStack의 창 포커스 재조회가 묵은 쿼리를 새로
 * 받는다). 다 된 지켜보기는 빼고, 남은 것이 원하는 대로 편성표나 로비를 한 번씩만 무효로 만든다. 오류는
 * 화면에 내지 않는다 — 받지 못하면 멈출 뿐이다.
 */
function checkScheduleWatches(
  queryClient: QueryClient,
  { refetchSchedule }: CheckScheduleWatchesOptions,
) {
  if (document.visibilityState === 'hidden') return
  const { watches, removeWatch, noteLobbyRefetch } =
    useScheduleWatchStore.getState()
  const scheduleState = queryClient.getQueryState(SCHEDULE_KEY)
  const view = {
    now: Date.now(),
    slots: scheduleState?.data?.slots,
    scheduleFailedAt:
      scheduleState?.status === 'error' ? scheduleState.errorUpdatedAt : null,
    lobbyRooms: cachedLobbyRooms(queryClient),
  }
  let shouldRefetchSchedule = false
  let shouldRefetchLobby = false
  for (const watch of watches) {
    const step = nextWatchStep(watch, view)
    if (step === 'refetchSchedule') shouldRefetchSchedule = true
    else if (step === 'refetchLobby') {
      shouldRefetchLobby = true
      noteLobbyRefetch(watch.slotId, watch.kind)
    } else {
      removeWatch(watch.slotId, watch.kind)
      // 방송이 시작된 편성 방은 로비 카드도 한 번 새로 받는다(시청자 수 등).
      if (step === 'satisfied' && watch.kind === 'start') {
        shouldRefetchLobby = true
      }
    }
  }
  if (refetchSchedule && shouldRefetchSchedule) {
    void queryClient.invalidateQueries(
      { queryKey: SCHEDULE_KEY },
      KEEP_IN_FLIGHT,
    )
  }
  if (shouldRefetchLobby) {
    void queryClient.invalidateQueries(
      { queryKey: LOBBY_QUERY_PREFIX },
      KEEP_IN_FLIGHT,
    )
    void queryClient.invalidateQueries(
      { queryKey: SPOTLIGHT_KEY },
      KEEP_IN_FLIGHT,
    )
  }
}

/**
 * 받은 편성표로 따라잡기 — 이 탭이 편성하지 않았거나 방 열림 시각이 이미 지난 편성 중 봇 방을 기다리거나 로비
 * 캐시에 방이 없는 것을 지켜보기에 더한다(`slotsNeedingWatch`). 같은 처지(열쇠)는 이 마운트에서 한 번만 —
 * 이미 지켜보는 중이면 새로 시작하지 않고 열쇠만 남긴다. 탭이 숨겨져 있으면 열쇠를 남기지 않고 넘긴다(돌아와
 * 편성표를 다시 받으면 그때 본다).
 */
function catchUpScheduleWatches(
  queryClient: QueryClient,
  slots: readonly ScheduleSlot[],
  handledKeys: Set<string>,
) {
  if (document.visibilityState === 'hidden') return
  const { watches, addWatch } = useScheduleWatchStore.getState()
  const needs = slotsNeedingWatch(
    slots,
    cachedLobbyRooms(queryClient),
    Date.now(),
  )
  for (const { key, slotId, startsAt, kind } of needs) {
    if (handledKeys.has(key)) continue
    handledKeys.add(key)
    const isWatching = watches.some(
      (watch) => watch.slotId === slotId && watch.kind === kind,
    )
    if (!isWatching) addWatch({ slotId, startsAt, kind })
  }
}

/**
 * 편성 방 지켜보기 — 로비 조회는 스스로 다시 부르지 않아(FDH-252), 봇이 편성 방을 열거나 방송이 시작돼도
 * 새로고침 전까지 로비가 그대로다. 이 훅이 그 순간에만 짧게 다시 부른다.
 *
 * - 지켜볼 편성이 있는 동안 편성표를 다시 받는다 — 가장 늦게 더한 지켜보기의 첫 30초는 2초마다, 그 뒤로는
 *   5초마다(`nextWatchTickDelay`). 받은 편성표에 방이 이어졌거나 편성이 LIVE가 됐으면 다음 바퀴를 기다리지
 *   않고 바로 로비를 다시 받는다. 로비 캐시에 그 방이 보이거나(봇 방) 편성이 LIVE가 되면(시작) 멈춘다.
 *   90초가 지나면 조용히 멈춘다.
 * - 화면을 켜 둔 동안 이번 주 편성의 방 열림 시각(시작 − 1시간)·시작 시각이 오면 그 편성을 지켜보기에
 *   더한다. 편성표가 바뀌면 타이머를 다시 걸고, 6시간보다 먼 시각은 6시간 뒤 다시 센다.
 * - 로비가 떠 있는 동안 편성표를 1분마다 다시 받고(탭이 숨겨지면 쉰다), 받을 때마다 다른 탭·다른 회원·
 *   어드민이 넣은 편성까지 따라잡는다 — 방 열림 창 안인데 방이 없는 편성, 방이 이어졌는데 로비 캐시에 없는
 *   편성(`catchUpScheduleWatches`). 로비 조회 설정은 그대로 두고 지켜보기로만 다시 부른다.
 *
 * 막 편성한 편성은 `useCreateScheduleSlot`이 더한다. 로비가 떠 있는 동안 살아 있어야 해서 로비 라우트에
 * 한 번 둔다(편성표 모달을 닫아도 이어진다).
 */
export function useScheduleRoomWatch(): void {
  const queryClient = useQueryClient()
  const watches = useScheduleWatchStore((state) => state.watches)
  // 이 지켜보기의 구독에만 1분 주기를 단다 — 편성표 조회 옵션과 다른 화면의 구독은 그대로다.
  const { data: slots, dataUpdatedAt } = useQuery({
    ...weekScheduleQueryOptions(),
    select: selectSlots,
    refetchInterval: SCHEDULE_REFRESH_MS,
  })
  const [horizonRound, setHorizonRound] = useState(0)
  const handledKeysRef = useRef<Set<string>>(new Set())
  const hasBaselineRef = useRef(false)

  // 바퀴마다 다음 간격을 다시 센다. 지켜보기가 바뀌면(새로 더해지면 2초부터) 타이머를 다시 건다 — 바퀴가
  // 지켜보기를 빼서 이 효과가 다시 돌면, 걷힌 쪽은 다음 바퀴를 걸지 않는다.
  useEffect(() => {
    let isCurrent = true
    let timer: ReturnType<typeof setTimeout> | undefined
    const scheduleTick = (current: readonly ScheduleWatch[]) => {
      const delay = nextWatchTickDelay(current, Date.now())
      if (delay === null) return
      timer = setTimeout(() => {
        checkScheduleWatches(queryClient, { refetchSchedule: true })
        if (isCurrent) scheduleTick(useScheduleWatchStore.getState().watches)
      }, delay)
    }
    scheduleTick(watches)
    return () => {
      isCurrent = false
      clearTimeout(timer)
    }
  }, [watches, queryClient])

  useEffect(() => {
    if (slots === undefined) return
    const now = Date.now()
    const { addWatch } = useScheduleWatchStore.getState()
    const timers = nextScheduleTriggers(
      slots,
      now,
      SCHEDULE_TRIGGER_HORIZON_MS,
    ).map((trigger) =>
      setTimeout(() => addWatch(trigger), trigger.fireAt - now),
    )
    timers.push(
      setTimeout(
        () => setHorizonRound((round) => round + 1),
        SCHEDULE_TRIGGER_HORIZON_MS,
      ),
    )
    return () => timers.forEach((timer) => clearTimeout(timer))
  }, [slots, horizonRound])

  // 같은 편성표를 다시 받아도(값이 같아 `slots`가 그대로여도) 받은 시각이 바뀌면 다시 본다 — 숨겨졌던 탭이
  // 돌아와 받은 편성표, 지켜보는 동안 받은 편성표. 따라잡은 뒤 지켜보기를 바로 본다 — 방이 이어졌거나 LIVE가
  // 됐으면 다음 바퀴를 기다리지 않고 로비를 다시 받는다(받은 편성표마다 한 번, 편성표는 다시 받지 않는다).
  useEffect(() => {
    if (slots === undefined) return
    if (!hasBaselineRef.current) {
      // 처음 받은 편성표에 이미 이어진 방은 로비도 같은 서버 상태로 막 받았다 — 로비에 없다면 지금 탭·작품·
      // 검색이 가린 것이라 다시 받아도 소용없다. 이 마운트 뒤에 새로 이어진 방만 따라잡는다.
      hasBaselineRef.current = true
      for (const slot of slots) {
        if (slot.roomId !== null) {
          handledKeysRef.current.add(`${slot.slotId}:${slot.roomId}`)
        }
      }
    }
    catchUpScheduleWatches(queryClient, slots, handledKeysRef.current)
    checkScheduleWatches(queryClient, { refetchSchedule: false })
  }, [slots, dataUpdatedAt, queryClient])
}
