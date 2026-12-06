import { z } from 'zod'

/**
 * 서빙 DB에 적재된 시즌과 그 회차 — 시즌 표시 번호 영역과 어드민 회차 표기 병기의 재료
 * (ARCH-FDH-371 §5).
 *
 * 표시 번호(`displayEpisodeNumber`)는 서버가 계산해 싣는다 — 화면이 식을 다시 갖지 않는다(D-2).
 */
export const seasonEpisodeSchema = z.object({
  absoluteNumber: z.number().int().positive(),
  episodeNumber: z.number().int().positive(),
  displayEpisodeNumber: z.number().int().nonnegative(),
})

export const animeSeasonSchema = z.object({
  seasonNumber: z.number().int().positive(),
  /** 시즌 첫 회차를 사용자에게 몇 화로 적을지. 기본 1, 0 허용. */
  displayStartNumber: z.number().int().nonnegative(),
  episodes: z.array(seasonEpisodeSchema),
})

/** 시즌·회차 오름차순. 메타 게시 전이면 빈 목록이다. */
export const animeSeasonListSchema = z.object({
  seasons: z.array(animeSeasonSchema),
})

export type SeasonEpisode = z.infer<typeof seasonEpisodeSchema>
export type AnimeSeason = z.infer<typeof animeSeasonSchema>
export type AnimeSeasonList = z.infer<typeof animeSeasonListSchema>
