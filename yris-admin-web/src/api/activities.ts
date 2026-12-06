import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import { commandPageSchema, transitionPageSchema } from '@/schemas/activities'

/**
 * 활동 기록 조회 2종 — 명령 기록 페이지 · 상태 전이 페이지.
 *
 * **필터·정렬·페이징·계수를 전부 서버가 한다**(ARCH-FDH-144 §6 LD-1). 이 탭은 상한 없는 추가 전용
 * 이력이라 형제 탭의 「전량 응답 + 화면 계산」을 쓰지 않는다 — 필터·페이지가 바뀌면 네트워크가 돈다.
 *
 * 쓰기가 없다(PRD FR-7). 낙관적 업데이트도 폴링도 없다.
 */

/** 한 페이지 행 수 — 서버가 받는 유일한 크기이고 `lib/pagination.ts`의 값과 같다. */
export const COMMAND_PAGE_SIZE = 20

/**
 * 요청이 나르는 필터 3축 + 페이지 — 두 목록이 같은 형태다. `null`은 그 축을 걸지 않는다는 뜻이다.
 * 갈래 슬러그의 어휘만 목록마다 다르다(명령 `CommandGroup` · 전이 `TransitionGroup` — 정의의
 * 소유자는 서버).
 */
export interface ActivityRequest {
  group: string | null
  /** 사람 이름 검색어 — 부분 일치·대소문자 무시는 서버 규칙이다. */
  actor: string | null
  /** 적재 시각 하한(ISO-8601 UTC, 포함). */
  from: string | null
  /** 적재 시각 상한(ISO-8601 UTC, 미포함). */
  to: string | null
  page: number
}

/** 필터 없음 · 1페이지 — 각 패널 진입의 첫 조회이자 서브 탭 건수 배지가 관측하는 키다. */
export const DEFAULT_ACTIVITY_REQUEST: ActivityRequest = {
  group: null,
  actor: null,
  from: null,
  to: null,
  page: 1,
}

function toSearch(request: ActivityRequest) {
  const params = new URLSearchParams()
  if (request.group !== null) params.set('group', request.group)
  if (request.actor !== null) params.set('actor', request.actor)
  if (request.from !== null) params.set('from', request.from)
  if (request.to !== null) params.set('to', request.to)
  params.set('page', String(request.page))
  return params.toString()
}

export function fetchCommandPage(animeId: string, request: ActivityRequest) {
  return apiRequest(
    `/v1/anime/${animeId}/activities/commands?${toSearch(request)}`,
    { schema: commandPageSchema },
  )
}

/**
 * 키가 (작품, 축, 필터 4축 + 페이지)를 담아 조합마다 별개 캐시 항목이다(ARCH §3). 요청 객체가 곧
 * 키의 마지막 조각이다 — 객체 키는 구조로 해시되므로 같은 조건은 같은 항목이다.
 */
export function commandPageQueryOptions(
  animeId: string,
  request: ActivityRequest,
) {
  return queryOptions({
    queryKey: ['anime', animeId, 'activities', 'commands', request] as const,
    queryFn: () => fetchCommandPage(animeId, request),
  })
}

export function fetchTransitionPage(animeId: string, request: ActivityRequest) {
  return apiRequest(
    `/v1/anime/${animeId}/activities/transitions?${toSearch(request)}`,
    { schema: transitionPageSchema },
  )
}

/** 전이 축의 키 — 명령 축과 세 번째 조각(`'transitions'`)만 다르다. */
export function transitionPageQueryOptions(
  animeId: string,
  request: ActivityRequest,
) {
  return queryOptions({
    queryKey: ['anime', animeId, 'activities', 'transitions', request] as const,
    queryFn: () => fetchTransitionPage(animeId, request),
  })
}
