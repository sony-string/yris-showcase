import { z } from 'zod'

/**
 * 회차 목록 응답 스키마 (SPEC-FDH-26-episode-dialog ED-d · 짝: `api/episodes.ts`).
 *
 * `title`은 서버가 `?lang=`로 해소한 단일 값이다 — null이면 번호만 표시한다(케이스 #9,
 * FE에 폴백 원천이 없다). opened 시즌·회차만 내려오고 회차 0 시즌은 서버가 생략하므로
 * 빈 목록 판정은 `seasons.length === 0` 하나로 끝난다.
 */
export const episodeListSchema = z.object({
  /**
   * 게시 상한 튜플(ARCH-FDH-112 §5 · SPEC-FDH-112-web §3.2) — 회차 추론 후보의 「준비 중」 판정에만
   * 쓴다(LD-9). null은 게시 이력 없음 또는 서버 조회 실패이고, **필드가 없어도** 같다(옛 서버와의
   * 배포 순서 창 — `nullish`). 모달의 폼은 이 값을 보지 않는다.
   */
  publishedCeiling: z
    .object({
      seasonNumber: z.number().int().positive(),
      episodeNumber: z.number().int().positive(),
    })
    .nullish(),
  seasons: z.array(
    z.object({
      seasonNumber: z.number().int().positive(),
      episodes: z.array(
        z.object({
          episodeNumber: z.number().int().positive(),
          /**
           * 사용자에게 적는 번호(ARCH-FDH-371 §5) = 시즌 안 번호 − 1 + 시즌 시작 번호. 옛 서버는 싣지 않는다
           * (`nullish`). 읽는 곳은 `hooks/use-display-episode.ts` 하나다.
           */
          displayEpisodeNumber: z.number().int().nonnegative().nullish(),
          title: z.string().nullable(),
        }),
      ),
    }),
  ),
})

export type EpisodeList = z.infer<typeof episodeListSchema>
