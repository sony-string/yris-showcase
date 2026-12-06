import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { eventListSchema } from '@/schemas/event-list'

/**
 * 이벤트 목록 조회 (GitHub #179 · 짝: `schemas/event-list.ts`, 목: `mocks/event-list.ts`).
 *
 * 메인 공지 배너 조회(`api/main-banners.ts`)와 같은 규칙이다 — 인증과 무관한 공개 응답이라 토큰을 싣지 않고,
 * 어드민이 저장한 순서·NEW 표시가 다음 접속부터 보여야 해 브라우저 캐시를 쓰지 않는다. 언어권은 보내지 않는다 —
 * 서버가 브라우저가 싣는 `Accept-Language`로 정한다(사이트 표시 언어·주소의 `?lang=`과 무관).
 *
 * 헤더 「이벤트」 칸의 N 배지와 `/event` 목록 화면이 같은 queryKey를 쓴다 — 두 곳이 함께 떠도 요청은 한 번이다.
 */
export async function fetchEventList() {
  return eventListSchema.parse(
    await apiRequest('/v1/event-list', { auth: false, cache: 'no-store' }),
  )
}

export function eventListQueryOptions() {
  return queryOptions({
    queryKey: ['event-list'] as const,
    queryFn: fetchEventList,
  })
}
