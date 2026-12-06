import { z } from 'zod'

/**
 * 메인 공지 배너 응답 계약 (SPEC-FDH-391 §3 · 짝: `api/main-banners.ts`).
 *
 * 배너 종류는 늘어날 수 있다(SD-1) — 모르는 `kind`는 버리고 아는 종류만 모양을 검사한다. 아는 종류의
 * 모양이 어긋나면 그대로 throw 한다(계약 위반).
 */

export const cowatchTopBannerSchema = z.object({
  id: z.number().int(),
  kind: z.literal('COWATCH_TOP'),
})

export const imageBannerSchema = z.object({
  id: z.number().int(),
  kind: z.literal('IMAGE'),
  imageUrl: z.string().min(1),
  linkUrl: z.string().min(1),
  title: z.string().nullable(),
  description: z.string().nullable(),
  ctaLabel: z.string().nullable(),
})

const bannerItemSchema = z.discriminatedUnion('kind', [
  cowatchTopBannerSchema,
  imageBannerSchema,
])

const KNOWN_KINDS: ReadonlySet<string> = new Set(['COWATCH_TOP', 'IMAGE'])

export const mainBannersSchema = z.object({
  spotlightOn: z.boolean(),
  items: z
    .array(z.looseObject({ kind: z.string() }))
    .transform((items) => items.filter((item) => KNOWN_KINDS.has(item.kind)))
    .pipe(z.array(bannerItemSchema)),
})

export type MainBanners = z.infer<typeof mainBannersSchema>
export type MainBannerItem = z.infer<typeof bannerItemSchema>
export type ImageBanner = z.infer<typeof imageBannerSchema>
