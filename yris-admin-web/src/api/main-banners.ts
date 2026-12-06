import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import {
  bannerImageSchema,
  bannerSlotSchema,
  bannerSpotlightSchema,
  mainBannerListSchema,
  mainBannerSchema,
  topRoomPageSchema,
} from '@/schemas/main-banners'
import type { BannerWriteBody, SlotKey } from '@/schemas/main-banners'

/**
 * 메인 공지 배너 API (짝: `schemas/main-banners.ts` · SPEC-FDH-391 §4 admin-api).
 *
 * 배너 쓰기 뒤에는 목록·칸 키를 함께 무효로 한다 — 배너 하나가 여러 칸에 들어 있고, 목록 행이 칸 순서를 보인다.
 */

export const MAIN_BANNER_KEY = ['main-banners'] as const

export const SPOTLIGHT_PATH = '/v1/core-settings/main-banner-spotlight'

export function mainBannerListQueryOptions() {
  return queryOptions({
    queryKey: [...MAIN_BANNER_KEY, 'list'],
    queryFn: ({ signal }) =>
      apiRequest('/v1/main-banners', { schema: mainBannerListSchema, signal }),
  })
}

export function mainBannerQueryOptions(id: number) {
  return queryOptions({
    queryKey: [...MAIN_BANNER_KEY, 'detail', id],
    queryFn: ({ signal }) =>
      apiRequest(`/v1/main-banners/${id}`, {
        schema: mainBannerSchema,
        signal,
      }),
  })
}

export function bannerSlotQueryOptions({ lang, device }: SlotKey) {
  return queryOptions({
    queryKey: [...MAIN_BANNER_KEY, 'slot', lang, device],
    queryFn: ({ signal }) =>
      apiRequest(`/v1/main-banner-slots/${lang}/${device}`, {
        schema: bannerSlotSchema,
        signal,
      }),
  })
}

export function bannerSpotlightQueryOptions() {
  return queryOptions({
    queryKey: [...MAIN_BANNER_KEY, 'spotlight'],
    queryFn: ({ signal }) =>
      apiRequest(SPOTLIGHT_PATH, { schema: bannerSpotlightSchema, signal }),
  })
}

/** 사진 올리기 — FormData를 그대로 넘겨야 래퍼가 형식 헤더를 건너뛴다(boundary는 브라우저가 채운다). */
export function uploadBannerImage(file: File) {
  const body = new FormData()
  body.append('file', file)
  return apiRequest('/v1/main-banner-images', {
    method: 'POST',
    body,
    schema: bannerImageSchema,
  })
}

export function createMainBanner(body: BannerWriteBody) {
  return apiRequest('/v1/main-banners', {
    method: 'POST',
    body,
    schema: mainBannerSchema,
  })
}

export function updateMainBanner(id: number, body: BannerWriteBody) {
  return apiRequest(`/v1/main-banners/${id}`, {
    method: 'PUT',
    body,
    schema: mainBannerSchema,
  })
}

export function deleteMainBanner(id: number) {
  return apiSend(`/v1/main-banners/${id}`, { method: 'DELETE' })
}

/** 칸을 이 순서로 통째 교체한다. */
export function saveBannerSlot({ lang, device }: SlotKey, bannerIds: number[]) {
  return apiRequest(`/v1/main-banner-slots/${lang}/${device}`, {
    method: 'PUT',
    body: { bannerIds },
    schema: bannerSlotSchema,
  })
}

export function saveBannerSpotlight(enabled: boolean) {
  return apiRequest(SPOTLIGHT_PATH, {
    method: 'PUT',
    body: { enabled },
    schema: bannerSpotlightSchema,
  })
}

/**
 * cowatch-api 주소 — 순서 설정 미리보기의 1위 방만 여기서 직접 읽는다(인증 없는 공개 로비 조회).
 * 비어 있으면 같은 오리진 상대 경로로 나가 개발 중에는 MSW가 받는다.
 */
const COWATCH_API_BASE_URL = import.meta.env.VITE_COWATCH_API_BASE_URL ?? ''

/** 지금 시청자가 가장 많은 공개방. 없으면 `null`. */
export function topRoomQueryOptions() {
  return queryOptions({
    queryKey: ['cowatch-top-room'],
    queryFn: async ({ signal }) => {
      const response = await fetch(
        `${COWATCH_API_BASE_URL}/v1/visitors/rooms?visibility=PUBLIC&sort=viewer_count_desc`,
        // 쿠키를 싣지 않는다 — 다른 오리진의 공개 조회라 자격 증명을 실으면 CORS가 더 까다로워진다.
        { credentials: 'omit', signal },
      )
      if (!response.ok) throw new Error(`HTTP ${response.status}`)
      return topRoomPageSchema.parse(await response.json()).items[0] ?? null
    },
  })
}
