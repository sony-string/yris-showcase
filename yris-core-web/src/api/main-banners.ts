import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import type { DeviceKind } from '@/lib/device-kind'
import { mainBannersSchema } from '@/schemas/main-banners'

/**
 * 메인 공지 배너 조회 (SPEC-FDH-391 §3·§6 · 짝: `schemas/main-banners.ts`, 목: `mocks/main-banners.ts`).
 *
 * 인증과 무관한 공개 응답이라 토큰을 싣지 않는다. 운영자가 저장한 순서가 다음 접속부터 보여야 해
 * 브라우저 캐시를 쓰지 않는다(NFR-2).
 *
 * 언어권(한국어권·영어권)은 보내지 않는다 — 서버가 브라우저가 자동으로 싣는 `Accept-Language`(브라우저·OS
 * 언어)로 정한다(core-api `AcceptLanguages.languageOf`가 유일한 판정). 그래서 사이트 표시 언어를 바꿔도
 * 다시 부르지 않고, 주소의 `?lang=`과도 무관하다. 기기는 주소에 싣는다(NFR-1).
 */
export async function fetchMainBanners(device: DeviceKind) {
  return mainBannersSchema.parse(
    await apiRequest('/v1/main-banners', {
      auth: false,
      cache: 'no-store',
      searchParams: { device },
    }),
  )
}

export function mainBannersQueryOptions(device: DeviceKind) {
  return queryOptions({
    queryKey: ['main-banners', device] as const,
    queryFn: () => fetchMainBanners(device),
  })
}
