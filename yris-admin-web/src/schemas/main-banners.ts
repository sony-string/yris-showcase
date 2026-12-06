import { z } from 'zod'

/**
 * 메인 공지 배너 계약 (짝: `api/main-banners.ts` · SPEC-FDH-391 §4 admin-api).
 *
 * 배너는 두 종류다 — `COWATCH_TOP`(같이보기 1위 방, 늘 하나·고칠 수 없음)과 `IMAGE`(운영자가 만든 사진 배너).
 * 상태는 서버가 조회 때 계산한다(§2) — `ALWAYS`는 1위 방, 나머지는 게시 기간으로 정해진다.
 */

export const BANNER_LANGS = ['ko', 'en'] as const
export const BANNER_DEVICES = ['pc', 'mobile'] as const

export const bannerLangSchema = z.enum(BANNER_LANGS)
export const bannerDeviceSchema = z.enum(BANNER_DEVICES)
export const bannerStatusSchema = z.enum([
  'ALWAYS',
  'LIVE',
  'SCHEDULED',
  'ENDED',
])

/** 한 언어의 문구 — 세 칸 모두 선택이다(없으면 null). */
export const bannerTextSchema = z.object({
  title: z.string().nullable(),
  description: z.string().nullable(),
  ctaLabel: z.string().nullable(),
})

export const mainBannerSchema = z.object({
  id: z.number().int(),
  kind: z.enum(['COWATCH_TOP', 'IMAGE']),
  status: bannerStatusSchema,
  /**
   * 사진은 PC(5:2)·모바일(4:3) 두 장이다. 1위 방은 넷 모두 null이다. 주소는 CDN 설정이 없는 환경에서
   * 비고 키만 온다 — 그때도 사진은 있는 것이다.
   */
  pcImageAssetKey: z.string().nullable(),
  pcImageUrl: z.string().nullable(),
  mobileImageAssetKey: z.string().nullable(),
  mobileImageUrl: z.string().nullable(),
  linkUrl: z.string().nullable(),
  /** 한 배너가 두 언어 문구를 함께 갖는다 — 한국어권·영어권 사용자가 각자 자기 문구로 본다. */
  text: z.object({ ko: bannerTextSchema, en: bannerTextSchema }),
  startsAt: z.string(),
  endsAt: z.string().nullable(),
  placements: z.array(
    z.object({
      lang: bannerLangSchema,
      device: bannerDeviceSchema,
      position: z.number().int(),
    }),
  ),
})

export const mainBannerListSchema = z.array(mainBannerSchema)

/** 칸 조회 — 종료된 배너는 서버가 뺀다. */
export const bannerSlotSchema = z.array(
  z.object({ position: z.number().int(), banner: mainBannerSchema }),
)

export const bannerImageSchema = z.object({
  imageAssetKey: z.string(),
  imageUrl: z.string(),
})

export const bannerSpotlightSchema = z.object({ enabled: z.boolean() })

/**
 * 같이보기 로비의 1위 방 — cowatch-api `GET /v1/visitors/rooms` 응답에서 미리보기가 쓰는 필드만 본다.
 * 같이보기 계약은 모르는 필드를 무시하므로 비엄격 객체다.
 */
export const topRoomPageSchema = z.object({
  items: z.array(
    z.object({
      roomId: z.string(),
      title: z.string(),
      viewerCount: z.number().int(),
      anime: z.object({
        title: z.object({
          ko: z.string().nullable(),
          en: z.string().nullable(),
        }),
        coverAssetUrl: z.string().nullable(),
        bannerAssetUrl: z.string().nullable(),
      }),
    }),
  ),
})

export type BannerLang = z.infer<typeof bannerLangSchema>
export type BannerDevice = z.infer<typeof bannerDeviceSchema>
export type BannerStatus = z.infer<typeof bannerStatusSchema>
export type BannerText = z.infer<typeof bannerTextSchema>
export type MainBanner = z.infer<typeof mainBannerSchema>
export type BannerSlot = z.infer<typeof bannerSlotSchema>
export type TopRoom = z.infer<typeof topRoomPageSchema>['items'][number]

export interface SlotKey {
  lang: BannerLang
  device: BannerDevice
}

/** 만들기·고치기 본문(§4) — 고치기의 `addToSlots`는 아직 안 든 칸에만 더해진다. */
export interface BannerWriteBody {
  /** 만들기는 둘 다 필수. 고치기에서 빠지면 지금 사진을 그대로 둔다. */
  pcImageAssetKey?: string
  mobileImageAssetKey?: string
  linkUrl: string
  /** 고치기에서도 보낸 그대로 덮는다 — 늘 두 언어를 다 보낸다. */
  text: Record<BannerLang, BannerText>
  /** 빠지면 만들기는 저장 시각, 고치기는 지금 값 그대로다. */
  startsAt?: string
  endsAt: string | null
  addToSlots: SlotKey[]
}
