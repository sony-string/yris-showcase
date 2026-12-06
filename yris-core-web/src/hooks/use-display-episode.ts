import { useContext } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  displayEpisodesQueryOptions,
  episodesQueryOptions,
} from '@/api/episodes'
import { CurrentAnimeContext } from '@/blocks/current-anime'
import { useLanguage } from '@/hooks/use-language'
import type { EpisodeList } from '@/schemas/episodes'

/**
 * 표시 회차 번호 (SPEC-FDH-371-core-web · ARCH-FDH-371 D-3) — (시즌, 시즌 안 번호)를 사용자에게 적는 번호로
 * 바꾸는 곳은 이 모듈 하나다.
 *
 * 표시 번호는 **문구에만** 쓴다. 주소·이동·진행도·챗봇 기준·선택 칸 값·비교는 시즌 안 번호 그대로다(PRD SD-1).
 * 회차 목록을 못 읽었거나(로딩·실패) 서버가 필드를 싣지 않으면 시즌 안 번호로 적는다(NFR-2).
 */

type EpisodeItem = EpisodeList['seasons'][number]['episodes'][number]

/** 항목을 이미 든 곳(회차 선택 칸)이 쓴다. */
export function itemDisplayNumber(item: EpisodeItem): number {
  return item.displayEpisodeNumber ?? item.episodeNumber
}

/**
 * 목록에 없는 회차(가려진 회차 — 블록 항목은 가리킬 수 있다)도 같은 시즌의 차이(표시 번호 − 시즌 안 번호,
 * 시즌 안에서 일정)를 더해 적는다(ARCH-FDH-371 D-2 「목록에 없는 회차」). 시즌에 목록 회차가 없거나 목록을
 * 아직 못 받았으면 차이는 0이다.
 */
export function displayEpisodeNumber(
  list: EpisodeList | undefined,
  season: number,
  episode: number,
): number {
  const sample = list?.seasons.find(
    (candidate) => candidate.seasonNumber === season,
  )?.episodes[0]
  return sample === undefined
    ? episode
    : episode + itemDisplayNumber(sample) - sample.episodeNumber
}

/**
 * 회차 목록 쿼리로 표시 번호를 붙이는 함수를 돌려준다 — `t(key, toDisplay(basis))`처럼 문구 경계에서만 부른다.
 *
 * 모달과 나눈 키(`displayEpisodesQueryOptions`)를 쓴다. 모달 등이 이미 받은 목록이 있으면 그 값으로 시작해
 * 같은 응답을 두 번 받지 않는다. `animeId`를 주지 않으면 `CurrentAnimeContext`(가이드 화면)를 읽는다. 둘 다
 * 없으면(랜딩 데모) 조회하지 않고 받은 번호를 그대로 돌려준다.
 */
export function useDisplayEpisode(animeId?: number | null) {
  const contextAnimeId = useContext(CurrentAnimeContext)
  const language = useLanguage()
  const queryClient = useQueryClient()
  const id = animeId === undefined ? contextAnimeId : animeId
  const listKey = episodesQueryOptions(id ?? 0, language).queryKey
  const { data } = useQuery({
    ...displayEpisodesQueryOptions(id ?? 0, language),
    enabled: id !== null,
    initialData: () => queryClient.getQueryData(listKey),
    initialDataUpdatedAt: () =>
      queryClient.getQueryState(listKey)?.dataUpdatedAt,
  })
  return <T extends { season: number; episode: number }>(ref: T): T => ({
    ...ref,
    episode: displayEpisodeNumber(data, ref.season, ref.episode),
  })
}
