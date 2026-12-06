import { queryOptions } from '@tanstack/react-query'
import {
  DEFAULT_LOBBY_SORT,
  fetchLobbyRooms,
  shouldRetryCowatchQuery,
} from '@/api/cowatch-rooms'

/** 끝난 방 화면에 보이는 추천 카드 수(LD-6). */
export const ENDED_SUGGESTION_COUNT = 2

/**
 * 끝난 방 화면(W12)의 추천 — 같은 작품 공개방 시청자순 첫 페이지에서 끝난 방을 뺀 앞의 2개.
 *
 * 새 API가 아니라 로비 조회다(짝: `api/cowatch-rooms.ts`의 `fetchLobbyRooms`, 목: 로비 목).
 *
 * @param endedRoomId 들어가려던(끝난) 방 — 결과에 섞여 있어도 뺀다
 */
export function cowatchSuggestionsQueryOptions(
  cowatchTitleId: number,
  endedRoomId: string,
) {
  return queryOptions({
    queryKey: ['cowatch-rooms', 'suggestions', cowatchTitleId] as const,
    queryFn: ({ signal }) =>
      fetchLobbyRooms(
        { visibility: 'public', cowatchTitleId, sort: DEFAULT_LOBBY_SORT },
        null,
        signal,
      ),
    select: (page) =>
      page.items
        .filter(
          (room) => room.roomId !== endedRoomId && room.status !== 'ENDED',
        )
        .slice(0, ENDED_SUGGESTION_COUNT),
    staleTime: 30_000,
    retry: shouldRetryCowatchQuery,
  })
}
