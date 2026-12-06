import { useQuery } from '@tanstack/react-query'
import { useLanguage } from '@/hooks/use-language'
import { episodesQueryOptions } from '@/lib/chatbot/api'
import type { ChatEpisodeRef, EpisodeList } from '@/schemas/chatbot'

/**
 * (시즌, 시즌 안 번호) → 사용자에게 적는 회차 번호(SPEC-FDH-371-chatbot) = 시즌 안 번호 + 그 시즌의 차이.
 *
 * 차이(표시 번호 − 시즌 안 번호)는 시즌 안에서 일정해 목록의 아무 회차에서 구한다(ARCH-FDH-371 D-2) — 목록에서
 * 가려진 회차도 같은 차이로 적어 한 시즌 안에서 번호가 겹치지 않는다. 목록이 없거나(로딩 · 실패) 그 시즌에
 * 표시 번호가 실린 회차가 없으면(옛 응답) 차이 0이다(PRD-FDH-371 NFR-2).
 */
export function displayEpisodeNumber(
  list: EpisodeList | undefined,
  ref: ChatEpisodeRef,
): number {
  const sample = list?.seasons
    .find((season) => season.seasonNumber === ref.season)
    ?.episodes.find((episode) => episode.displayEpisodeNumber !== undefined)
  const offset =
    sample?.displayEpisodeNumber === undefined
      ? 0
      : sample.displayEpisodeNumber - sample.episodeNumber
  return ref.episode + offset
}

/**
 * 문구에 넣을 회차로 바꾸는 함수 — 시즌은 그대로, 회차만 표시 번호다. **문구 전용**이다: 요청 `basis` ·
 * 비교 · 웹 가이드 주소는 시즌 안 번호를 그대로 쓴다.
 *
 * 판정(`useWatching`)이 받은 회차 목록과 같은 조회 · 같은 캐시 항목이다 — 요청이 늘지 않게 판정처럼 방에
 * 있는 동안 다시 부르지 않는다.
 */
export function useDisplayEpisode(
  animeId: number,
): (ref: ChatEpisodeRef) => ChatEpisodeRef {
  const { language } = useLanguage()
  const { data } = useQuery({
    ...episodesQueryOptions(animeId, language),
    staleTime: Infinity,
  })
  return (ref) => ({
    season: ref.season,
    episode: displayEpisodeNumber(data, ref),
  })
}
