import { keepPreviousData, queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/fetch-client'
import {
  memberDetailSchema,
  memberPageSchema,
  nicknameChangeResultSchema,
} from '@/schemas/members'
import type {
  MemberPage,
  MemberSearchBy,
  MemberSearchRequest,
  NicknameChangeRequest,
} from '@/schemas/members'

/**
 * 어드민 회원 관리 API (짝: `schemas/members.ts` · SPEC-FDH-294-admin-fe §3.2·§3.3).
 *
 * 목록과 상세는 캐시 규칙이 반대다. 목록 조회는 기록을 남기지 않아(SD-5) 전역 기본값(60초)대로
 * 캐시하고, 상세 GET은 한 번이 열람 기록 한 행이라(ARCH §4) 캐시 표시와 자동 재조회를 모두 막는다.
 */

/** 쪽 크기 — ARCH §5 상한 100 안. 화면의 범위 줄은 이 값이 아니라 응답 `size`를 쓴다. */
export const MEMBER_PAGE_SIZE = 20

export function searchMembers(body: MemberSearchRequest, signal?: AbortSignal) {
  return apiRequest('/v1/members/search', {
    // 쓰지 않는 POST다 — 검색어를 주소·로그에 남기지 않으려고 본문에 싣는다(LD-7).
    method: 'POST',
    body,
    schema: memberPageSchema,
    signal,
  })
}

/**
 * 목록 한 쪽과 그 쪽을 받은 본문.
 *
 * 쪽을 옮기거나 새로 검색하는 동안에는 이전 응답이 자리를 지킨다(`keepPreviousData`). 그동안 머리
 * 건수(「검색 결과 {n}명」)와 빈 결과 안내가 **보이는 행이 나온 조건**을 따라야 하므로 본문을 함께
 * 들고 다닌다 — 스토어의 지금 조건으로 그리면 이전 행 위에 새 조건의 이름이 붙는다.
 */
export interface MemberPageResult {
  request: MemberSearchRequest
  response: MemberPage
}

/**
 * 목록 조회. 조회 키는 본문과 같은 네 값이라, 같은 본문은 60초 안에 다시 보내지 않는다.
 *
 * 접두 `members`는 상세 키(`member`)와 다르다 — 저장 뒤 목록 무효화가 상세를 건드리지 않는다.
 */
export function memberPageQueryOptions(condition: {
  by: MemberSearchBy
  q: string
  page: number
}) {
  const body: MemberSearchRequest = {
    by: condition.by,
    q: condition.q,
    page: condition.page,
    size: MEMBER_PAGE_SIZE,
  }
  return queryOptions({
    queryKey: ['members', body] as const,
    queryFn: async ({ signal }): Promise<MemberPageResult> => ({
      request: body,
      response: await searchMembers(body, signal),
    }),
    placeholderData: keepPreviousData,
  })
}

export function fetchMemberDetail(uid: string, signal?: AbortSignal) {
  return apiRequest(`/v1/members/${encodeURIComponent(uid)}`, {
    schema: memberDetailSchema,
    signal,
  })
}

/**
 * 상세 조회 — 진입마다 GET 정확히 1회(SPEC §3.3).
 *
 * - `staleTime`·`gcTime` 0: 떠났다 오면 캐시 값을 먼저 그리지 않고 「불러오는 중」부터 다시 받는다.
 * - `retry` false: 실패 뒤 자동으로 다시 부르면 열람 기록이 그만큼 더 쌓인다.
 * - 포커스·재연결 재조회 없음: 화면에 무엇이 보이든 GET은 사람이 부른 만큼만 나간다.
 */
export function memberDetailQueryOptions(uid: string) {
  return queryOptions({
    queryKey: ['member', uid] as const,
    queryFn: ({ signal }) => fetchMemberDetail(uid, signal),
    staleTime: 0,
    gcTime: 0,
    retry: false,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  })
}

/**
 * 닉네임 변경. 제한 시간을 두지 않는다 — 끊어 놓고 「결과 모름」을 띄우면 서버는 커밋했는데 화면만
 * 모르는 경우가 늘어난다(ARCH §5 FE 소비 관점).
 */
export function changeMemberNickname(uid: string, body: NicknameChangeRequest) {
  return apiRequest(`/v1/members/${encodeURIComponent(uid)}/nickname-changes`, {
    method: 'POST',
    body,
    schema: nicknameChangeResultSchema,
  })
}
