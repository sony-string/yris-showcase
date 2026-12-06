import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
import { ZodError } from 'zod'
import { apiRequest, isApiError } from '@/lib/api-client'
import type { OttProvider } from '@/lib/cowatch-ott'
import { reportRepeatedLobbyCursor } from '@/lib/observability'
import {
  lobbyPageSchema,
  participationsSchema,
  roomSnapshotSchema,
  type LobbyPage,
  type RoomSnapshot,
} from '@/schemas/cowatch'

/**
 * 같이보기 로비 목록 조회 — 짝: `schemas/cowatch.ts`, 목: `mocks/cowatch-rooms.ts`.
 *
 * 로비는 비회원에게 열린 cowatch 경로라 인증을 싣지 않는다. 응답이 언어·인증과 무관해 쿼리 키에
 * `lang`·인증 세그먼트가 없다(작품명 두 언어를 함께 받고 화면이 고른다).
 */

export const LOBBY_SORTS = [
  'viewer_count_desc',
  'viewer_count_asc',
  'created_at_desc',
] as const

export type LobbySort = (typeof LOBBY_SORTS)[number]

export const DEFAULT_LOBBY_SORT: LobbySort = 'viewer_count_desc'

/** 주소 쿼리의 방 종류 — API에는 대문자로 바꿔 보낸다. */
export type LobbyVisibility = 'public' | 'private'

/** 로비 조건 — 기본값을 적용한 뒤의 값이다(`sort`는 늘 있다). */
export interface LobbyFilters {
  visibility?: LobbyVisibility
  cowatchTitleId?: number
  title?: string
  sort: LobbySort
}

/** 서버 페이지 크기 — 목과 화면 문구가 같은 값을 본다. */
export const LOBBY_PAGE_SIZE = 24

export async function fetchLobbyRooms(
  filters: LobbyFilters,
  cursor: string | null,
  signal?: AbortSignal,
): Promise<LobbyPage> {
  const searchParams: Record<string, string> = { sort: filters.sort }
  if (filters.visibility) {
    searchParams.visibility = filters.visibility.toUpperCase()
  }
  if (filters.cowatchTitleId !== undefined) {
    searchParams.cowatchTitleId = String(filters.cowatchTitleId)
  }
  if (filters.title) searchParams.title = filters.title
  if (cursor !== null) searchParams.cursor = cursor

  const page = lobbyPageSchema.parse(
    await apiRequest('/v1/visitors/rooms', {
      target: 'cowatch',
      auth: false,
      // 서버가 `max-age=30`을 준다 — 브라우저 캐시를 쓰면 방금 만든 방·끝난 방이 30초 동안
      // 앱 캐시와 다르게 보인다. 신선도는 TanStack Query 한 곳이 쥔다.
      cache: 'no-cache',
      searchParams,
      signal,
    }),
  )
  if (cursor !== null && page.nextCursor === cursor) {
    reportRepeatedLobbyCursor()
  }
  return page
}

/**
 * 같이보기 조회의 재시도 규칙 — 4xx와 응답 모양 불일치는 다시 보내도 같아 재시도하지 않고,
 * 5xx·네트워크 오류는 전역 기본처럼 1회 재시도한다.
 */
export function shouldRetryCowatchQuery(
  failureCount: number,
  error: unknown,
): boolean {
  const isClientError =
    isApiError(error) && error.status >= 400 && error.status < 500
  return !isClientError && !(error instanceof ZodError) && failureCount < 1
}

export function lobbyRoomsInfiniteQueryOptions(filters: LobbyFilters) {
  const { visibility, cowatchTitleId, title, sort } = filters
  return infiniteQueryOptions({
    queryKey: [
      'cowatch-rooms',
      'lobby',
      { visibility, cowatchTitleId, title, sort },
    ] as const,
    queryFn: ({ pageParam, signal }) =>
      fetchLobbyRooms(
        { visibility, cowatchTitleId, title, sort },
        pageParam,
        signal,
      ),
    initialPageParam: null as string | null,
    // 렌더마다 불리는 순수 함수다 — 반복 커서 관측은 여기가 아니라 fetch에서 한 번만 남긴다.
    getNextPageParam: (lastPage, _allPages, lastPageParam) =>
      lastPage.nextCursor === null || lastPage.nextCursor === lastPageParam
        ? undefined
        : lastPage.nextCursor,
    staleTime: 30_000,
    retry: shouldRetryCowatchQuery,
  })
}

/** 메인 같이보기 블록 — 공개방 시청자순 첫 페이지의 앞 5개. 새 API가 아니라 로비 조회다. */
export function cowatchSpotlightQueryOptions() {
  return queryOptions({
    queryKey: ['cowatch-rooms', 'spotlight'] as const,
    queryFn: ({ signal }) =>
      fetchLobbyRooms(
        { visibility: 'public', sort: DEFAULT_LOBBY_SORT },
        null,
        signal,
      ),
    select: (page) => page.items.slice(0, 5),
    staleTime: 30_000,
    retry: shouldRetryCowatchQuery,
  })
}

/**
 * 방 만들기 본문 — 비밀번호는 비번방일 때만 싣는다(공개방에 키가 있으면 서버가 거절한다). 방 OTT는 넷플릭스도 늘
 * 싣는다(SPEC-FDH-409-web §3.2).
 */
export interface CreateRoomInput {
  title: string
  visibility: 'PUBLIC' | 'PRIVATE'
  cowatchTitleId: number
  startCowatchEpisodeId: number
  endCowatchEpisodeId: number
  provider: OttProvider
  joinCode?: string
}

export async function createRoom(
  input: CreateRoomInput,
): Promise<RoomSnapshot> {
  const body: Record<string, unknown> = {
    title: input.title,
    visibility: input.visibility,
    cowatchTitleId: input.cowatchTitleId,
    episodeRange: {
      startCowatchEpisodeId: input.startCowatchEpisodeId,
      endCowatchEpisodeId: input.endCowatchEpisodeId,
    },
    provider: input.provider,
  }
  if (input.visibility === 'PRIVATE') body.joinCode = input.joinCode
  return roomSnapshotSchema.parse(
    await apiRequest('/v1/rooms', {
      method: 'POST',
      body,
      auth: true,
      target: 'cowatch',
    }),
  )
}

/** 방 입장 — 공개방은 빈 본문, 비번방 모달은 비밀번호를 싣는다. */
export async function joinRoom(
  roomId: string,
  joinCode?: string,
): Promise<RoomSnapshot> {
  return roomSnapshotSchema.parse(
    await apiRequest(`/v1/rooms/${encodeURIComponent(roomId)}/join`, {
      method: 'POST',
      body: joinCode === undefined ? {} : { joinCode },
      auth: true,
      target: 'cowatch',
    }),
  )
}

export function roomQueryOptions(roomId: string) {
  return queryOptions({
    queryKey: ['cowatch-rooms', 'detail', roomId] as const,
    queryFn: async ({ signal }) =>
      roomSnapshotSchema.parse(
        await apiRequest(`/v1/rooms/${encodeURIComponent(roomId)}`, {
          auth: true,
          target: 'cowatch',
          signal,
        }),
      ),
    retry: shouldRetryCowatchQuery,
  })
}

/**
 * 내가 참여 중인 방 — 만들기 모달이 방장 방 수 상한을 미리 본다. 모달이 뜰 때마다 새로 받는다
 * (방이 끝나면 곧바로 다시 만들 수 있어야 한다).
 */
export function participationsQueryOptions() {
  return queryOptions({
    queryKey: ['cowatch-rooms', 'participations'] as const,
    queryFn: async ({ signal }) =>
      participationsSchema.parse(
        await apiRequest('/v1/participations', {
          auth: true,
          target: 'cowatch',
          signal,
        }),
      ),
    staleTime: 0,
    retry: shouldRetryCowatchQuery,
  })
}
