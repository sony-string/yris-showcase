import { z } from 'zod'

/**
 * 가이드 조회 응답 (ARCH-FDH-7 §5.1의 수기 번역 — decisions.md D-36 code-first).
 *
 * `blocks[].view`·`fillerOverlay`는 **`z.unknown()` 통과**다 — 블록별 파싱은 레지스트리
 * (FDH-118) 소유이고, 셸이 블록 내용을 알면 경계 침식이다(SPEC-FDH-7-guide-shell §3).
 */
const episodeLinkSchema = z.object({
  seasonNumber: z.number().int().positive(),
  episodeNumber: z.number().int().positive(),
  /** 페이저 표시용 회차 제목 — null이면 번호만(2026-07-30 계약 확장 · D-22 노출 예외). */
  title: z.string().nullable(),
})

export const guideBlockSchema = z.object({
  type: z.string().min(1),
  view: z.unknown(),
  fillerOverlay: z.unknown(),
})

export const guideResponseSchema = z.object({
  anime: z.object({
    animeId: z.number().int().positive(),
    title: z.string().min(1),
    /** 커버가 아직 없는 작품이면 null — 헤더가 커버 자리에 자리표시를 그린다. */
    coverAssetUrl: z.string().min(1).nullable(),
    totalEpisodes: z.number().int().positive().nullable(),
    /** 장르 코드 — 표시명은 FE 번들(`genre.<code>`)이 푼다(D-43 · SD-12). null·미지 코드 = chip 생략. */
    genreCode: z.string().nullable(),
    // 완결 여부 필드는 계약에 없다(PRD R-7) — 여기 추가되면 케이스 3이 깨져야 정상이다.
  }),
  episode: z.object({
    seasonNumber: z.number().int().positive(),
    episodeNumber: z.number().int().positive(),
    title: z.string().nullable(),
    prev: episodeLinkSchema.nullable(),
    next: episodeLinkSchema.nullable(),
  }),
  publishedCeiling: z.object({
    seasonNumber: z.number().int().positive(),
    episodeNumber: z.number().int().positive(),
  }),
  blocks: z.array(guideBlockSchema),
})

export type GuideResponse = z.infer<typeof guideResponseSchema>
export type GuideBlock = z.infer<typeof guideBlockSchema>
export type GuideEpisode = GuideResponse['episode']
export type GuideAnime = GuideResponse['anime']
