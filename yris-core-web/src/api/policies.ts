import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import type { Language } from '@/lib/i18n'
import { policyDocumentSchema, type PolicySlug } from '@/schemas/policies'

/** 비인증 조회 — 비로그인도 정책 문서를 연다(US-7.1). 동의 전 열람이 성립해야 한다. */
export async function fetchPolicyDocument(slug: PolicySlug, lang: Language) {
  return policyDocumentSchema.parse(
    await apiRequest(`/v1/policies/${slug}`, { searchParams: { lang } }),
  )
}

/**
 * 조회 키에 `lang`이 **첫 가변 세그먼트**로 들어간다(conventions.md §6 · D-53).
 *
 * 언어가 바뀌면 키가 갈려 캐시가 분리되므로 ① 전환 즉시 로딩 상태로 떨어지고(이전 언어 본문이
 * 화면에 남지 않는다 — SC-7 · 케이스 29) ② 늦게 도착한 이전 언어 응답이 화면에 반영되지 않는다(§8).
 */
export function policyDocumentQueryOptions(slug: PolicySlug, lang: Language) {
  return queryOptions({
    queryKey: ['policy', lang, slug],
    queryFn: () => fetchPolicyDocument(slug, lang),
    // 404 `policy-not-found`는 재시도해도 같은 답이다 — 문서 없음 화면이 뜨는 데만 늦어진다.
    retry: false,
  })
}
