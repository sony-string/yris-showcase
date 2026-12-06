import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import { glossaryListSchema, manualTermListSchema } from '@/schemas/glossary'

/**
 * 글로서리 탭 조회 2종·쓰기 5종.
 *
 * **목록 2종에 좁히기 파라미터가 없다.** 서버가 전량을 내리고 필터·검색·쪽 나누기·잔량 계수는
 * 화면이 한다 — 그래야 필터를 바꿔도 네트워크가 돌지 않는다(ARCH §6 LD-2).
 *
 * **폴링도 낙관적 업데이트도 두지 않는다.** 다섯 조작이 전부 계약이 판정하는 쓰기이고 그중
 * 교정은 즉시 반영조차 아니라, 화면이 앞질러 그리면 어드민이 「반영됐다」로 읽는다(ARCH §3).
 * 성공하면 그 작품의 조회 2종을 무효화해 다시 읽는다.
 *
 * 요청은 전부 공용 fetch 래퍼를 지난다 — 직접 `fetch`를 부르면 `credentials: 'include'`와
 * 401 세션 종료가 함께 빠진다.
 */

export function fetchGlossaryList(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/glossaries`, {
    schema: glossaryListSchema,
  })
}

export function glossaryListQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'glossaries'] as const,
    queryFn: () => fetchGlossaryList(animeId),
  })
}

export function fetchManualTermList(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/manual-terms`, {
    schema: manualTermListSchema,
  })
}

export function manualTermListQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'manual-terms'] as const,
    queryFn: () => fetchManualTermList(animeId),
  })
}

/**
 * 표기 교정 — **즉시 반영이 아니라 명령 적재**다.
 *
 * 엔티티 식별자는 콜론을 품는데 콜론은 경로 세그먼트가 허용하는 문자다. 그럼에도 인코딩하는
 * 것은 표면 정규화가 놓친 슬래시가 섞인 키가 서면 경로가 통째로 갈리기 때문이다.
 */
export function correctGlossaryDisplay(
  animeId: string,
  entityId: string,
  displayKo: string,
) {
  return apiSend(
    `/v1/anime/${animeId}/glossaries/${encodeURIComponent(entityId)}/corrections`,
    { method: 'POST', body: { displayKo: displayKo.trim() } },
  )
}

/** 교정 명령 회수 — 그 등재의 미소화 명령 전량이 대상이라 명령 번호를 보내지 않는다. */
export function cancelGlossaryCorrection(animeId: string, entityId: string) {
  return apiSend(
    `/v1/anime/${animeId}/glossaries/${encodeURIComponent(entityId)}/corrections`,
    { method: 'DELETE' },
  )
}

/** 등재 철회 — 사유가 필수다. 되살리는 수단이 재등재뿐이라 왜 물렸는지가 유일한 근거로 남는다. */
export function withdrawGlossaryEntry(
  animeId: string,
  entityId: string,
  reason: string,
) {
  return apiSend(
    `/v1/anime/${animeId}/glossaries/${encodeURIComponent(entityId)}/withdraw`,
    { method: 'POST', body: { reason: reason.trim() } },
  )
}

/**
 * 수기 사전 등재·교정 — **즉시 반영**이다.
 *
 * 신규 등재와 교정이 같은 호출인 것은 계약이 정규화 표면 기준 upsert이기 때문이다. 철회된
 * 표면을 다시 올리는 것도 이 호출 하나이고 그것이 곧 철회 해제다.
 */
export function registerManualTerm(
  animeId: string,
  surfaceEn: string,
  displayKo: string,
) {
  return apiSend(`/v1/anime/${animeId}/manual-terms`, {
    method: 'PUT',
    body: { surfaceEn: surfaceEn.trim(), displayKo: displayKo.trim() },
  })
}

/** 수기 사전 철회 — 표면은 **목록 행의 값을 그대로** 되돌려 보낸다. 사유는 선택이다. */
export function withdrawManualTerm(animeId: string, surfaceEn: string) {
  return apiSend(`/v1/anime/${animeId}/manual-terms/withdraw`, {
    method: 'POST',
    body: { surfaceEn },
  })
}
