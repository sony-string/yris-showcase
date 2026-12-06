import { z } from 'zod'

/**
 * 섹션별 카드 응답 계약 (SPEC-FDH-26-curation §3).
 *
 * required 2(`animeId`·`title`) / nullable 4(`coverAssetUrl`·`genreCode`·`totalEpisodes`·
 * `recommendationReason`)가 전부다. 정렬 키 필드는 **없다** — 정렬 소유자가 서버이고 응답 배열
 * 순서가 곧 렌더 순서라, 순서 필드는 소비자가 0인 필드가 된다.
 *
 * 파일 쌍 규약 `schemas/X.ts ↔ api/X.ts`를 따른다(짝: `api/curation-sections.ts`).
 */

export const curationItemSchema = z.object({
  animeId: z.number().int().positive(),
  title: z.string().min(1),
  // 서버가 조립해 내린 절대 URL이다. FE는 base를 붙이지 않으므로 형식을 좁힐 이유도 없다.
  // 커버가 아직 없는 작품이면 null이다 — 카드는 빠지지 않고 커버 자리에 자리표시가 선다.
  coverAssetUrl: z.string().min(1).nullable(),
  genreCode: z.string().nullable(),
  // 총 화수는 "모름(null)"이거나 1 이상이다 — 0을 허용하면 화면에 '총 0화'가 뜬다.
  totalEpisodes: z.number().int().positive().nullable(),
  recommendationReason: z.string().nullable(),
  // 볼 수 있는 가이드가 있는가 — 서버는 판정하지 못하면 true로 채워 null이 없다. 필드가 없는 응답(이 값을
  // 싣기 전 서버)도 true로 받아 카드를 지금처럼 연다.
  hasViewableGuide: z.boolean().default(true),
})

/**
 * 빈 배열은 정상 응답이다 — 편성이 0건이거나 편성된 작품이 전부 비공개인 게시 섹션은 404가 아니라
 * `items: []`로 남는다. 여기서 throw하면 그 섹션이 오류 상태로 떨어진다.
 */
export const curationSectionItemsSchema = z.object({
  items: z.array(curationItemSchema),
})

export type CurationItem = z.infer<typeof curationItemSchema>
export type CurationSectionItems = z.infer<typeof curationSectionItemsSchema>
