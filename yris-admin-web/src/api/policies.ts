import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import { policyListSchema, policyVersionSchema } from '@/schemas/policies'
import type { PolicyBodiesInput, PolicySlug } from '@/schemas/policies'

/**
 * 약관·처리방침 버전 관리 API (짝: `schemas/policies.ts` · SPEC-FDH-289-admin-fe §3.2).
 *
 * 쓰기 뒤 버전 응답은 `setQueryData`로 앉히고 목록은 무효화한다 — 낙관적 표시는 없다(ARCH §3).
 */

export function fetchPolicyList(signal?: AbortSignal) {
  return apiRequest('/v1/policies', { schema: policyListSchema, signal })
}

export const policyListQueryOptions = queryOptions({
  queryKey: ['policies'],
  queryFn: ({ signal }) => fetchPolicyList(signal),
})

function versionsPath(slug: PolicySlug) {
  return `/v1/policies/${slug}/versions`
}

function versionPath(slug: PolicySlug, version: number) {
  return `${versionsPath(slug)}/${version}`
}

export function fetchPolicyVersion(
  slug: PolicySlug,
  version: number,
  signal?: AbortSignal,
) {
  return apiRequest(versionPath(slug, version), {
    schema: policyVersionSchema,
    signal,
  })
}

export function policyVersionQueryOptions(slug: PolicySlug, version: number) {
  return queryOptions({
    queryKey: ['policy-version', slug, version] as const,
    queryFn: ({ signal }) => fetchPolicyVersion(slug, version, signal),
    // 404는 재시도로 회복되지 않는다 — 목록으로 되돌리는 처리가 그만큼 늦어질 뿐이다.
    retry: false,
    // 버전 응답이 새로 오면 화면은 편집 값을 그 값으로 갈아 끼운다(SPEC §5). 창 포커스·재연결로
    // 다시 받으면 다른 어드민의 저장이 내 편집 값을 지우게 된다 — 화면은 남의 저장을 모르고
    // 내 저장이 덮는 것이 계약이다(SD-6). 다시 받는 것은 쓰기 뒤의 명시적 무효화뿐이다.
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  })
}

/** 작성 중 만들기 — 번호는 서버가 정하고, 시행 중 본문을 복사해 시작한다(FR-4). */
export function createPolicyVersion(slug: PolicySlug) {
  return apiRequest(versionsPath(slug), {
    method: 'POST',
    schema: policyVersionSchema,
  })
}

/** 작성 중 저장 — 한·영을 함께 통째로 바꾼다(SD-6). */
export function savePolicyVersion(
  slug: PolicySlug,
  version: number,
  bodies: PolicyBodiesInput,
) {
  return apiRequest(versionPath(slug, version), {
    method: 'PUT',
    body: bodies,
    schema: policyVersionSchema,
  })
}

/** 작성 중 삭제 — 성공 응답은 빈 본문이다. */
export function deletePolicyVersion(slug: PolicySlug, version: number) {
  return apiSend(versionPath(slug, version), { method: 'DELETE' })
}

/** 지금 시행 — 성공하면 `ACTIVE` 버전 응답이 온다. */
export function publishPolicyVersion(slug: PolicySlug, version: number) {
  return apiRequest(`${versionPath(slug, version)}/publish`, {
    method: 'POST',
    schema: policyVersionSchema,
  })
}
