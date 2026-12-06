import { useCallback, useEffect, useState } from 'react'
import {
  useQueryClient,
  type InfiniteData,
  type QueryKey,
  type UseInfiniteQueryResult,
} from '@tanstack/react-query'
import { isApiError } from '@/lib/api-client'
import type { LobbyPage, RoomSummary } from '@/schemas/cowatch'

/** 다음 페이지가 이만큼 넘게 걸리면 하단 스켈레톤을 보인다 — 빠른 응답에 깜빡임을 만들지 않는다. */
const SLOW_NEXT_PAGE_MS = 300

export type LobbyQuery = UseInfiniteQueryResult<
  InfiniteData<LobbyPage, unknown>,
  unknown
>

function isBadRequest(error: unknown): boolean {
  return isApiError(error) && error.status === 400
}

/** 이어 붙일 때 이미 보인 방은 다시 그리지 않는다 — 첫 등장 자리를 지킨다. */
function uniqueRooms(pages: LobbyPage[]): RoomSummary[] {
  const seen = new Set<string>()
  return pages
    .flatMap((page) => page.items)
    .filter((room) => !seen.has(room.roomId) && Boolean(seen.add(room.roomId)))
}

interface NearViewportState {
  element: HTMLElement | null
  pageCount: number
  isNear: boolean
}

/**
 * 목록 끝 감시 요소가 화면 아래 한 화면 높이 안에 있는지.
 *
 * 관찰한 값은 그것을 본 요소·페이지 수에 묶는다. 페이지가 붙으면 감시 요소가 아래로 밀려나는데, 옛
 * 교차 값이 남아 있으면 교차 한 번에 페이지가 둘 나간다. 그래서 요소나 페이지 수가 바뀌면 옛 값을
 * 버리고 관찰을 새로 시작해 지금 위치의 값을 다시 받는다.
 *
 * @param pageCount 지금까지 받은 페이지 수 — 바뀌면 교차를 다시 잰다
 */
export function useIsNearViewport(
  element: HTMLElement | null,
  pageCount: number,
): boolean {
  const [observed, setObserved] = useState<NearViewportState>({
    element: null,
    pageCount: 0,
    isNear: false,
  })
  useEffect(() => {
    if (element === null) return
    const observer = new IntersectionObserver(
      ([entry]) =>
        setObserved({
          element,
          pageCount,
          isNear: entry?.isIntersecting ?? false,
        }),
      { rootMargin: '0px 0px 100% 0px' },
    )
    observer.observe(element)
    return () => observer.disconnect()
  }, [element, pageCount])
  return (
    element !== null &&
    observed.element === element &&
    observed.pageCount === pageCount &&
    observed.isNear
  )
}

/**
 * 로비 무한 스크롤 — 감시 요소 교차로 다음 페이지를 받고, 다음 페이지 400을 한 번 복구하고, 느린
 * 다음 페이지를 알린다.
 *
 * 다음 페이지가 400이면 커서가 이 조건과 맞지 않는다는 뜻이라 같은 커서를 다시 보내지 않고 첫
 * 페이지부터 한 번 다시 받는다. 같은 조건에서 또 400이면 실패 줄로 멈춘다 — 서버가 커서를 계속
 * 거절해도 요청이 돌지 않는다.
 *
 * @param queryKey 목록 조회 키 — 400 복구가 이 키만 첫 페이지부터 다시 받는다
 */
export function useLobbyInfiniteScroll(query: LobbyQuery, queryKey: QueryKey) {
  const queryClient = useQueryClient()
  const [sentinel, setSentinel] = useState<HTMLElement | null>(null)
  const isNearEnd = useIsNearViewport(sentinel, query.data?.pages.length ?? 0)

  // 400 복구를 마친 조건 — 조건이 바뀌면 비운다(렌더 중 조정).
  const keyHash = JSON.stringify(queryKey)
  const [recoveredKey, setRecoveredKey] = useState<string | null>(null)
  const [trackedKey, setTrackedKey] = useState(keyHash)
  if (trackedKey !== keyHash) {
    setTrackedKey(keyHash)
    setRecoveredKey(null)
  }

  const { fetchNextPage } = query
  const pages = query.data?.pages
  const isAwaitingRecovery =
    query.isFetchNextPageError &&
    isBadRequest(query.error) &&
    recoveredKey !== keyHash

  const loadNextPage = useCallback(async () => {
    const result = await fetchNextPage()
    if (
      result.isFetchNextPageError &&
      isBadRequest(result.error) &&
      recoveredKey !== keyHash
    ) {
      setRecoveredKey(keyHash)
      await queryClient.resetQueries({ queryKey, exact: true })
    }
  }, [fetchNextPage, recoveredKey, keyHash, queryClient, queryKey])

  // 관찰자 콜백은 교차가 바뀔 때만 불린다. 그래서 요청 상태가 바뀔 때마다 다시 판단한다 — 짧거나 빈
  // 페이지가 붙어 감시 요소가 화면 안에 머물러도 다음 커서를 계속 받는다. 받아 둔 페이지를 다시 받는
  // 중(재진입·창 복귀)에는 부르지 않는다 — 다음 페이지 요청이 그 재조회를 취소한다.
  const canLoadMore =
    isNearEnd &&
    query.hasNextPage &&
    !query.isFetching &&
    !query.isFetchNextPageError &&
    !query.isPlaceholderData
  useEffect(() => {
    // 복구 표시(setState)는 응답을 받은 뒤 비동기로만 바뀐다 — 효과 본문에서 동기로 바꾸지 않는다.
    // eslint-disable-next-line react-hooks/set-state-in-effect -- 위 사유
    if (canLoadMore) void loadNextPage()
  }, [canLoadMore, loadNextPage])

  // 하단 스켈레톤 — 지금 받는 다음 페이지가 느릴 때만. 요청마다 다른 표식으로 가른다(조건·받은 페이지
  // 수·마지막 실패 시각). 조건이 빠지면 다른 조건에서 300ms 없이 스켈레톤이 뜬다.
  const fetchToken = `${keyHash}:${pages?.length ?? 0}:${query.errorUpdatedAt}`
  const [slowFetchToken, setSlowFetchToken] = useState<string | null>(null)
  useEffect(() => {
    if (!query.isFetchingNextPage) return
    const timer = setTimeout(
      () => setSlowFetchToken(fetchToken),
      SLOW_NEXT_PAGE_MS,
    )
    return () => clearTimeout(timer)
  }, [query.isFetchingNextPage, fetchToken])

  return {
    rooms: pages === undefined ? [] : uniqueRooms(pages),
    /** 목록 끝 감시 요소에 거는 ref 콜백. */
    setSentinel,
    loadNextPage,
    showNextPageFailure: query.isFetchNextPageError && !isAwaitingRecovery,
    showSlowSkeleton: query.isFetchingNextPage && slowFetchToken === fetchToken,
  }
}
