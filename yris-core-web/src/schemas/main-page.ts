import { z } from 'zod'

/**
 * 메인 부트스트랩 응답 계약 (SPEC-FDH-26-curation §3).
 *
 * 계약의 전부가 **required/nullable 이분**이다: required는 누락이 곧 계약 위반이라 `parse()`에서
 * 즉시 throw(단일 실패모드)하고, nullable 4개(섹션 부제 + 카드 3개)만 필드 생략으로 degrade한다.
 * 그래서 nullable은 `.optional()`이 아니라 `.nullable()`이다 — 서버는 필드를 빼지 않고 `null`을 내린다.
 *
 * 파일 쌍 규약 `schemas/X.ts ↔ api/X.ts`를 따른다(짝: `api/main-page.ts`).
 */

/**
 * 게시 섹션 메타 하나 — 카드는 담기지 않는다(카드는 섹션별 조회가 나른다).
 *
 * `displayOrder`에 범위·연속성 제약을 걸지 않는 이유: 그 값은 **서버 정렬 키**일 뿐이라 0-base든
 * 1-base든 띄엄띄엄하든 렌더 결과가 같아야 하고, 제약을 걸면 서버 재편성이 FE를 깨뜨린다.
 */
export const guideSectionSchema = z.object({
  slug: z.string().min(1),
  title: z.string().min(1),
  sectionSubtitle: z.string().nullable(),
  displayOrder: z.number().int(),
  // 카드 수라서 음수가 될 수 없다 — 음수를 허용하면 스켈레톤 예약 계산이 조용히 이상해진다.
  itemCount: z.number().int().nonnegative(),
})

/**
 * 이어보기 한 건.
 *
 * 렌더는 FDH-101 소관이지만 **계약은 이 슬라이스가 소유**한다 — 이어보기가 별도 엔드포인트가 아니라
 * 부트스트랩 응답의 필드이기 때문이다.
 */
export const recentGuideSchema = z.object({
  animeId: z.number().int().positive(),
  title: z.string().min(1),
  // 커버가 아직 없는 작품이면 null — 이 한 건이 부트스트랩 전체를 하드 실패시키면 안 된다.
  coverAssetUrl: z.string().min(1).nullable(),
})

/**
 * 두 배열 모두 required다 — 비로그인이어도 `recentlyViewedGuides`는 **빈 배열**로 오고 필드가
 * 사라지지 않는다. "비어 있음"과 "없음"의 구분이 무너지면 FDH-101이 캐시에서 `undefined`를 만난다.
 */
export const mainPageSchema = z.object({
  guideSections: z.array(guideSectionSchema),
  recentlyViewedGuides: z.array(recentGuideSchema),
})

export type GuideSection = z.infer<typeof guideSectionSchema>
export type RecentGuide = z.infer<typeof recentGuideSchema>
export type MainPage = z.infer<typeof mainPageSchema>
