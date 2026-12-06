import { z } from 'zod'

/**
 * 작품 카드 응답 스키마 — required(`animeId`·`title`) / nullable(`coverAssetUrl`·`genreCode`·
 * `totalEpisodes`·`recentView`·`hasViewableGuide`·`listBadge`) 이분(SPEC-FDH-27-list §3 ·
 * SPEC-FDH-27-entry §3). `titles` 객체는 없다 — 서버 검색 전환으로 소비자가 소멸했다(ARCH LD-9).
 *
 * `coverAssetUrl`이 nullable인 이유: 작품은 커버 없이 등록되고 공개 전환이 커버를 요구하지 않아
 * 커버 없는 게시 작품이 정상 상태로 존재한다. required로 두면 그 한 건이 목록 전체를 하드
 * 실패시킨다 — null이면 카드가 커버 자리에 자리표시를 그린다(`AnimeCover`).
 *
 * `recentView`는 required 키다(서버가 항상 싣는다 — 익명·이력 없음 = null). 가산 nullable이라
 * 인증 상태가 스키마를 바꾸지 않는다(ARCH LD-4). required 누락은 `parse()`가 throw해 목록 영역
 * 오류 경로로 흐른다 — degrade하지 않는다.
 *
 * `hasViewableGuide`는 **required 키가 아니다**(`nullish`). 볼 수 있는 가이드가 하나라도 있는지의
 * 3값이고(true · false · null = 서버가 판정하지 못함 — ARCH LD-12), 필드가 없는 응답(구서버)도
 * 「판정하지 못함」과 같게 받는다. required로 두면 이 필드가 배포 순서를 묶고, 순서가 어긋난 동안
 * 목록 전체가 하드 실패한다. 화면은 `false`일 때만 진입을 막는다.
 *
 * `listBadge`도 **required 키가 아니다**(`nullish`). 어드민이 켠 목록 강조(`new` · `update`)이고
 * null이면 강조가 없다. 서버는 키를 늘 싣지만, 키가 없는 응답(구서버)도 「강조 없음」으로 받는다 —
 * `hasViewableGuide`와 같은 이유로 배포 순서를 묶지 않는다. 서버는 `hasViewableGuide`가 `false`인
 * 작품의 강조를 null로 가려 내보낸다.
 */
export const animeCardSchema = z.object({
  animeId: z.number().int().positive(),
  title: z.string().min(1),
  coverAssetUrl: z.string().min(1).nullable(),
  genreCode: z.string().nullable(),
  totalEpisodes: z.number().int().nullable(),
  recentView: z
    .object({
      seasonNumber: z.number().int().positive(),
      episodeNumber: z.number().int().positive(),
    })
    .nullable(),
  hasViewableGuide: z.boolean().nullish(),
  listBadge: z.enum(['new', 'update']).nullish(),
})

export const animeListSchema = z.object({
  items: z.array(animeCardSchema),
})

export type AnimeCard = z.infer<typeof animeCardSchema>
