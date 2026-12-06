import { useQuery } from '@tanstack/react-query'
import { animeSeasonsQueryOptions } from '@/api/anime-seasons'
import type { AnimeSeason } from '@/schemas/anime-seasons'

/**
 * 통산 회차 → 사용자에게 보이는 번호 라벨 (ARCH-FDH-371 §6 D-5).
 *
 * 어드민은 통산 회차로 일하고, 이 라벨은 그 옆에 붙는 대조용이다(PRD SD-5). 라벨을 못 만들면
 * (조회 전·실패·그 회차 없음) `null`을 주고, 자리마다 병기만 빼고 지금 표기 그대로 선다(NFR-2).
 */

/** `S2 · 0화` — 사용자 웹 회차 표기와 같은 꼴이다. */
export function formatEpisodeDisplayLabel(
  seasonNumber: number,
  displayEpisodeNumber: number,
) {
  return `S${seasonNumber} · ${displayEpisodeNumber}화`
}

export function buildEpisodeDisplayLabels(
  seasons: AnimeSeason[],
): Map<number, string> {
  const labels = new Map<number, string>()
  for (const season of seasons) {
    for (const episode of season.episodes) {
      labels.set(
        episode.absoluteNumber,
        formatEpisodeDisplayLabel(
          season.seasonNumber,
          episode.displayEpisodeNumber,
        ),
      )
    }
  }
  return labels
}

export function useEpisodeDisplayLabel(
  animeId: string | number,
): (absoluteNumber: number) => string | null {
  const { data } = useQuery({
    ...animeSeasonsQueryOptions(animeId),
    select: (list) => buildEpisodeDisplayLabels(list.seasons),
  })
  return (absoluteNumber) => data?.get(absoluteNumber) ?? null
}
