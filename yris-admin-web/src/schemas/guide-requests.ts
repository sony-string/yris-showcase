import { z } from 'zod'

/**
 * 가이드 요청 집계 계약 (짝: `api/guide-requests.ts`).
 *
 * 사용자 웹의 「가이드 준비 중」 카드에서 들어온 요청을 작품별로 센 목록이다. 성공 응답에
 * `strictObject`를 거는 것은 다른 어드민 화면과 같은 규율이다 — 서버가 필드를 얹거나 이름을
 * 바꾸면 화면 깊은 곳이 아니라 이 parse 에서 즉시 터진다.
 */

/** 상태 좁히기 — 준비 중 작품만, 또는 가이드가 공개된 작품까지 전부. */
export const GUIDE_REQUEST_STATUS_FILTERS = ['preparing', 'all'] as const
export type GuideRequestStatusFilter =
  (typeof GUIDE_REQUEST_STATUS_FILTERS)[number]

/** 정렬 — 요청 많은 순, 또는 최근 요청 순. */
export const GUIDE_REQUEST_SORTS = ['count', 'recent'] as const
export type GuideRequestSort = (typeof GUIDE_REQUEST_SORTS)[number]

/** 작품의 가이드 상태 — 사용자 웹이 「볼 수 있는 가이드가 있음」으로 판정하면 공개다. */
export const GUIDE_STATUSES = ['preparing', 'published'] as const
export type GuideStatus = (typeof GUIDE_STATUSES)[number]

export const guideRequestRowSchema = z.strictObject({
  animeId: z.number().int().positive(),
  /** 한국어 제목 — 번역 행이 아직 없는 작품은 비어 있다. */
  titleKo: z.string().nullable(),
  /** 커버 절대 주소 — 커버를 올리지 않은 작품은 비어 있다. */
  coverAssetUrl: z.string().nullable(),
  guideStatus: z.enum(GUIDE_STATUSES),
  totalCount: z.number().int().nonnegative(),
  memberCount: z.number().int().nonnegative(),
  visitorCount: z.number().int().nonnegative(),
  lastRequestedAt: z.string(),
})

/** 쪽 나누기가 없다 — 요청이 들어온 작품 수가 적어 한 번에 다 내린다. */
export const guideRequestListSchema = z.strictObject({
  items: z.array(guideRequestRowSchema),
})

export type GuideRequestRow = z.infer<typeof guideRequestRowSchema>
export type GuideRequestList = z.infer<typeof guideRequestListSchema>
