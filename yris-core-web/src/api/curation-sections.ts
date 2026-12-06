import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { curationSectionItemsSchema } from '@/schemas/curation-sections'
import type { Language } from '@/lib/i18n'

/**
 * 섹션별 카드 계약의 소비부 (SPEC-FDH-26-curation §3 · 짝: `schemas/curation-sections.ts`).
 *
 * **인증을 붙이지 않는다** — 공개 화면이고 응답에 사용자 스코프 데이터가 아예 없다. 인증을 붙이면
 * 토큰 만료가 큐레이션 렌더 실패로 번진다. 래퍼는 거친다 — 방문자 번호 쿠키를 싣고 받아야 한다.
 */

export async function fetchCurationSectionItems(lang: Language, slug: string) {
  // 404도 실패다(래퍼가 던진다). 정상 흐름에선 부트스트랩이 준 slug만 부르므로 404는 계약이 어긋난
  // 상태(게시 철회 등)이고, 조용히 빈 섹션으로 흡수하면 그 어긋남이 관측되지 않는다.
  const body = await apiRequest(
    `/v1/curation-sections/${encodeURIComponent(slug)}/items`,
    { searchParams: { lang } },
  )
  return curationSectionItemsSchema.parse(body)
}

/**
 * `lang`이 첫 가변 세그먼트, `slug`가 마지막 세그먼트다.
 *
 * 이래야 **언어 스코프 무효화**(`['curation-sections', lang]` prefix)와 **섹션 단위 무효화**
 * (`['curation-sections', lang, slug]`)가 둘 다 위치 기반 prefix 매칭으로 성립한다. 후자가 계약을
 * 섹션별로 쪼갠 이유 그 자체다 — 한 섹션이 실패해도 그 섹션만 재시도한다.
 */
export function curationSectionItemsQueryOptions(lang: Language, slug: string) {
  return queryOptions({
    queryKey: ['curation-sections', lang, slug],
    queryFn: () => fetchCurationSectionItems(lang, slug),
  })
}
