import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  curationReleaseListSchema,
  curationSectionListSchema,
  curationSectionSchema,
} from '@/schemas/curation'

/**
 * 큐레이션 조회 2종과 조작 4종. 자동 폴링은 두지 않는다 — 이 화면의 최신화 요구는
 * 조작 뒤 재조회로 끝난다(저장·삭제·생성 → 모수 / 반영 → 모수 + 이력).
 *
 * 요청은 전부 공용 fetch 래퍼를 지난다 — 직접 `fetch`를 부르면 `credentials: 'include'`와
 * 401 세션 종료가 함께 빠진다. 실패의 상태 코드·슬러그는 래퍼가 `ApiError`에 실어 준다.
 */

/** 섹션 생성·저장 요청 본문. 항목 순서는 배열 순서이고 서버가 그 기준으로 재부여한다. */
export interface CurationSectionRequest {
  slug: string
  title: { ko: string; en: string | null }
  subtitle: { ko: string | null; en: string | null }
  items: {
    animeId: number
    recommendationReason: { ko: string | null; en: string | null }
  }[]
}

export function fetchCurations() {
  return apiRequest('/v1/curations', { schema: curationSectionListSchema })
}

export const curationsQueryOptions = queryOptions({
  queryKey: ['curations'],
  queryFn: fetchCurations,
})

export function fetchCurationReleases() {
  return apiRequest('/v1/curation-releases', {
    schema: curationReleaseListSchema,
  })
}

export const curationReleasesQueryOptions = queryOptions({
  queryKey: ['curation-releases'],
  queryFn: fetchCurationReleases,
})

/** 생성은 보관 상태로 만들고 섹션을 통째로 돌려준다 — 화면이 그 응답으로 편집기를 연다. */
export function createCurationSection(body: CurationSectionRequest) {
  return apiRequest('/v1/curations', {
    method: 'POST',
    body,
    schema: curationSectionSchema,
  })
}

export function saveCurationSection(
  sectionId: number,
  body: CurationSectionRequest,
) {
  return apiSend(`/v1/curations/${sectionId}`, { method: 'PUT', body })
}

export function deleteCurationSection(sectionId: number) {
  return apiSend(`/v1/curations/${sectionId}`, { method: 'DELETE' })
}

/** 배열 순서가 곧 게시 순서다. 성공은 요청 전량 반영이라 부분 적용을 다룰 자리가 없다. */
export function applyPublishedSet(sectionIds: number[]) {
  return apiSend('/v1/curations/published-set', {
    method: 'PUT',
    body: { sectionIds },
  })
}
