import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { mainPageSchema } from '@/schemas/main-page'
import type { Language } from '@/lib/i18n'

/**
 * 메인 부트스트랩 계약의 소비부 (SPEC-FDH-26-curation §3 · 짝: `schemas/main-page.ts`).
 *
 * **optional 인증**이다 — 토큰이 있으면 실어 보내 이어보기를 받고, 없으면 헤더를 아예 붙이지 않는다.
 * 공용 래퍼가 무토큰이면 헤더를 생략한다. 서버는 이 경로에서 401을 내지 않는다.
 *
 * 래퍼를 거쳐야 방문자 번호 쿠키를 싣고 받는다 — 직접 `fetch`하면 쿠키 없이 나가 서버가 요청마다
 * 새 번호를 만든다.
 */
export async function fetchMainPage(lang: Language) {
  // 5xx를 삼키고 빈 응답을 돌려주면 "게시 섹션 0"(정상 빈 화면)과 구분되지 않는다 — 래퍼가 던진다.
  const body = await apiRequest('/v1/main', {
    auth: true,
    searchParams: { lang },
  })
  // 네트워크 경계 검증. 백엔드가 계약과 다르게 주면 화면 깊숙한 곳이 아니라 여기서 즉시 터진다.
  return mainPageSchema.parse(body)
}

/**
 * `lang`이 **첫 가변 세그먼트**다.
 *
 * TanStack Query의 prefix 매칭은 위치 기반이라, `lang`을 꼬리로 밀면 언어 스코프만 무효화·제거하는
 * 연산이 불가능해지고 `?lang=` 쿼리를 택한 근거("언어가 queryKey에 잡혀 전환이 실수 여지 없이
 * 성립")가 깨진다.
 *
 * 엔드포인트는 `/v1/main`이지만 캐시 키는 FE 파일명과 정합해 `main-page`로 둔다 — URL과 캐시 키는
 * 다른 레이어라 어긋나도 무해하다.
 */
export function mainPageQueryOptions(lang: Language) {
  return queryOptions({
    queryKey: ['main-page', lang],
    queryFn: () => fetchMainPage(lang),
  })
}
