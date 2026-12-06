import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { useAuthStore } from '@/stores/auth-store'
import {
  inquiryCategoryListSchema,
  inquiryFormSchema,
  type InquiryScope,
} from '@/schemas/inquiry'
import type { Language } from '@/lib/i18n'

/**
 * 고객센터 문의 계약의 소비부 (짝: `schemas/inquiry.ts`).
 *
 * 회원·비회원이 **다른 엔드포인트**다. 같은 경로에 인증을 선택적으로 거는 모양이 아니라서
 * 경로 조립과 `auth` 부착이 한 함수 안에서 함께 갈린다 — 둘이 떨어지면 비회원 경로에 토큰을
 * 붙이거나 회원 경로를 무인증으로 부르는 조합이 조용히 생긴다.
 *
 * `lang`이 조회 키의 첫 가변 세그먼트인 것은 전역 규칙이다(언어 스코프 무효화의 prefix 매칭).
 */

/**
 * 지금 어느 경로로 물어야 하는가. 세션이 확정되기 전에는 비회원이지만, 라우트가 부팅 세션을
 * 기다린 뒤에 부르므로 이 함수가 미확정 상태를 보는 일은 없다.
 */
export function currentInquiryScope(): InquiryScope {
  return useAuthStore.getState().accessToken !== null ? 'member' : 'visitor'
}

function categoriesPath(scope: InquiryScope): string {
  return scope === 'member'
    ? '/v1/inquiry-categories'
    : '/v1/visitors/inquiry-categories'
}

function submitPath(scope: InquiryScope, slug: string): string {
  return scope === 'member'
    ? `/v1/inquiries/${slug}`
    : `/v1/visitors/inquiries/${slug}`
}

export async function fetchInquiryCategories(
  lang: Language,
  scope: InquiryScope,
) {
  const body = await apiRequest(categoriesPath(scope), {
    searchParams: { lang },
    auth: scope === 'member',
  })
  return inquiryCategoryListSchema.parse(body)
}

export function inquiryCategoriesQueryOptions(
  lang: Language,
  scope: InquiryScope,
) {
  return queryOptions({
    queryKey: ['inquiry-categories', lang, scope] as const,
    queryFn: () => fetchInquiryCategories(lang, scope),
  })
}

export async function fetchInquiryForm(
  lang: Language,
  scope: InquiryScope,
  slug: string,
) {
  const body = await apiRequest(`${categoriesPath(scope)}/${slug}/form`, {
    searchParams: { lang },
    auth: scope === 'member',
  })
  return inquiryFormSchema.parse(body)
}

export function inquiryFormQueryOptions(
  lang: Language,
  scope: InquiryScope,
  slug: string,
) {
  return queryOptions({
    queryKey: ['inquiry-form', lang, scope, slug] as const,
    queryFn: () => fetchInquiryForm(lang, scope, slug),
    // 접수 실패 뒤 다시 제출할 때 폼 정의를 새로 받을 이유가 없다 — 정의는 카테고리의 속성이지
    // 제출 결과의 함수가 아니다.
    retry: false,
  })
}

/**
 * 접수. 본문 키는 폼 정의가 정하므로 여기서 스키마로 좁히지 않는다 — 좁히면 정의가 늘 때마다
 * 이 파일도 함께 고쳐야 하고, 그 이중 관리가 곧 "정의에 없는 키를 싣는" 실수의 출처가 된다.
 * 어떤 키를 싣는지의 책임은 조립기 하나가 진다.
 */
export async function submitInquiry(
  scope: InquiryScope,
  slug: string,
  body: Record<string, unknown>,
): Promise<void> {
  // 성공 응답에 본문이 없다. 접수 번호를 받아 봐야 쓸 곳이 없고(번호로 조회하는 창구가 없다),
  // 무엇보다 본문이 없어야 **접수된 응답과 접수되지 않은 응답이 같아진다** — 허니팟에 걸린
  // 요청도 한도에 걸린 요청도 같은 빈 200 을 받는다.
  await apiRequest(submitPath(scope, slug), {
    method: 'POST',
    body,
    auth: scope === 'member',
  })
}
