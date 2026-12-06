import { z } from 'zod'

/**
 * 큐레이션 저작 화면의 계약 스키마.
 *
 * 페이지 전체가 조회 하나를 모수로 쓴다 — 섹션 목록·게시 구성 패널·편집기·미리보기가 모두
 * 이 응답을 나눠 읽는다. 정렬(게시 순 → 보관 최근 저장순)과 표시명·`coverUrl` 조립은 서버가
 * 끝낸 값이라 화면에서 다시 계산하지 않는다.
 */

/** 제목은 한국어가 필수고 영문은 선택이다. */
export const curationTitleSchema = z.object({
  ko: z.string().min(1),
  en: z.string().nullable(),
})

/** 부제·추천 이유는 두 언어 모두 선택이다. */
export const optionalLocalizedTextSchema = z.object({
  ko: z.string().nullable(),
  en: z.string().nullable(),
})

/**
 * 섹션에 담긴 작품 한 건. 작품 축 값(커버·장르·총 회차)이 함께 실리는 이유는 미리보기가
 * 메인 카드를 그대로 재현해야 하기 때문이다. `isOpened`가 거짓이면 메인에서 그 카드만 빠진다.
 */
export const curationItemSchema = z.object({
  animeId: z.number().int().positive(),
  displayTitle: z.string().min(1),
  coverUrl: z.string().nullable(),
  genreCode: z.string().nullable(),
  totalEpisodes: z.number().int().positive().nullable(),
  isOpened: z.boolean(),
  displayOrder: z.number().int().positive(),
  recommendationReason: optionalLocalizedTextSchema,
})

/** `publishedOrder`가 null이면 보관(미게시) 섹션이다 — 게시 여부는 이 값 하나로 갈린다. */
export const curationSectionSchema = z.object({
  sectionId: z.number().int().positive(),
  slug: z.string().min(1),
  title: curationTitleSchema,
  subtitle: optionalLocalizedTextSchema,
  publishedOrder: z.number().int().positive().nullable(),
  updatedAt: z.string().min(1),
  items: z.array(curationItemSchema),
})

export const curationSectionListSchema = z.object({
  sections: z.array(curationSectionSchema),
})

/**
 * 반영 이벤트 한 건. `composition`의 제목은 적용 시점 값을 굳힌 것이라 섹션이 개명·삭제된
 * 뒤에도 그때 이름으로 읽힌다 — 불러오기가 빠진 섹션을 이름으로 안내하는 재료가 이것이다.
 */
export const curationReleaseEventSchema = z.object({
  eventId: z.number().int().positive(),
  appliedAt: z.string().min(1),
  actorName: z.string().min(1),
  composition: z.array(
    z.object({
      sectionId: z.number().int().positive(),
      titleKo: z.string().min(1),
      displayOrder: z.number().int().positive(),
    }),
  ),
})

export const curationReleaseListSchema = z.object({
  items: z.array(curationReleaseEventSchema),
})

export type CurationItem = z.infer<typeof curationItemSchema>
export type CurationSection = z.infer<typeof curationSectionSchema>
export type CurationSectionList = z.infer<typeof curationSectionListSchema>
export type CurationReleaseEvent = z.infer<typeof curationReleaseEventSchema>
export type CurationReleaseList = z.infer<typeof curationReleaseListSchema>
