import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useLanguage } from '@/hooks/use-language'
import {
  cowatchTitleQueryOptions,
  episodesQueryOptions,
} from '@/lib/chatbot/api'
import { chatbotQueryClient } from '@/lib/chatbot/query-client'
import { compareEpisodes } from '@/components/chatbot/chat-rules'
import {
  chatbotRoomSnapshotSchema,
  type ChatEpisodeRef,
  type CowatchTitleEpisodes,
  type EpisodeList,
} from '@/schemas/chatbot'
import { useVisibleRoom } from '@/stores/open-rooms-store'
import { useSyncViewStore } from '@/sync/engine/sync-view-store'

/**
 * 지금 보는 가이드 회차 판정(ARCH-ext-chatbot §5.2 · SPEC-ext-chatbot-tab §3.2).
 *
 * 방이 보는 같이보기 회차에서 공개된 가이드 회차(시즌 · 회차 번호)를 찾는다. 결과가 `ready`일 때만
 * 「챗봇」 탭이 열리고, 그 회차가 챗봇 화면의 「지금 보는 회차」다. 정할 수 없으면 탭을 잠근다 —
 * 틀린 회차로 답하는 것보다 못 쓰는 쪽이 안전하다(PRD-ext-chatbot NFR-1).
 */
export type Watching =
  | { status: 'loading' | 'error' | 'no-guide' | 'no-episode' }
  | {
      status: 'ready'
      animeId: number
      current: ChatEpisodeRef
      /** 방 스냅샷 `anime.title`에서 패널 언어로 고른 작품 이름(없으면 다른 언어 값, 둘 다 없으면 ''). */
      animeTitle: string
    }

/**
 * 절차 2~4 — 같이보기 회차를 시즌 · 화 순으로 한 줄로 펴고(응답 순서에 기대지 않는다), 방이 보는
 * 회차에서 앞쪽으로 가며 `episodeId`가 공개된 가이드 회차 목록에 있는 첫 회차를 고른다. 못 찾으면 null.
 *
 * 공개된 가이드 회차는 회차 목록 중 게시 상한(`publishedCeiling`) 이내의 회차다 — 그 뒤 회차는 웹에서
 * 「준비 중」이라 열 수 없다. 게시 상한이 없으면 공개된 회차가 없는 것으로 본다.
 *
 * 앞쪽으로만 가므로 결과는 방이 보는 회차보다 뒤일 수 없다(SC-2). 번호가 아니라 회차 ID로 잇는다 —
 * 같이보기 번호와 가이드 번호가 같다는 보장이 없다(LD-1).
 */
export function resolveGuideEpisode(
  title: CowatchTitleEpisodes,
  guide: EpisodeList,
  cowatchEpisodeId: number,
): ChatEpisodeRef | null {
  const ceiling = guide.publishedCeiling
  if (ceiling == null) return null
  const last = { season: ceiling.seasonNumber, episode: ceiling.episodeNumber }
  const published = new Map<number, ChatEpisodeRef>()
  for (const season of guide.seasons) {
    for (const episode of season.episodes) {
      const ref = {
        season: season.seasonNumber,
        episode: episode.episodeNumber,
      }
      if (episode.episodeId !== undefined && compareEpisodes(ref, last) <= 0) {
        published.set(episode.episodeId, ref)
      }
    }
  }
  const episodes = title.seasons
    .flatMap((season) =>
      season.episodes.map((episode) => ({ ...episode, season: season.number })),
    )
    .sort((a, b) => a.season - b.season || a.number - b.number)
  const at = episodes.findIndex(
    (episode) => episode.cowatchEpisodeId === cowatchEpisodeId,
  )
  for (let index = at; index >= 0; index -= 1) {
    const episodeId = episodes[index]?.episodeId
    const found = episodeId == null ? undefined : published.get(episodeId)
    if (found) return found
  }
  return null
}

/**
 * 보이는 방의 판정 결과. 방 스냅샷 · 싱크 화면 모델 · 조회 2건(같이보기 작품 조회 · 가이드 회차 목록)을
 * 묶는다. 조회는 방에 있는 동안 다시 부르지 않는다 — 방 회차가 바뀌면 받아 둔 응답으로 다시 판정한다.
 * `animeId`가 null이면 조회하지 않는다.
 *
 * 조회 캐시는 `chatbotQueryClient`를 직접 넘겨 쓴다 — Provider 밖(방 화면 조립)에서 부른다(LD-4).
 */
export function useWatching(): Watching {
  const { language } = useLanguage()
  const snapshot = useVisibleRoom()?.snapshot ?? null
  const viewEpisodeId = useSyncViewStore(
    (state) => state.view?.room?.episode.cowatchEpisodeId ?? null,
  )
  // 싱크 화면 모델의 방 칸은 더 새 위치 상태를 받은 뒤 전체 상태가 올 때까지 잠깐 빈다(재연결 등 —
  // SPEC-FDH-233-sync-engine SD-17). 그사이에 입장 때의 스냅샷 회차로 물러나면 탭이 잠겼다 풀리며 챗봇
  // 본문이 내려갈 수 있어, 마지막으로 본 방 회차를 쥐고 있는다.
  const [lastViewEpisodeId, setLastViewEpisodeId] = useState(viewEpisodeId)
  if (viewEpisodeId !== null && viewEpisodeId !== lastViewEpisodeId) {
    setLastViewEpisodeId(viewEpisodeId)
  }
  const parsed = chatbotRoomSnapshotSchema.safeParse(snapshot)
  const anime = parsed.success ? parsed.data.anime : null
  const animeId = anime?.animeId ?? null
  const title = useQuery(
    {
      ...cowatchTitleQueryOptions(anime?.cowatchTitleId ?? 0),
      enabled: animeId !== null,
      staleTime: Infinity,
    },
    chatbotQueryClient,
  )
  const guide = useQuery(
    {
      ...episodesQueryOptions(animeId ?? 0, language),
      enabled: animeId !== null,
      staleTime: Infinity,
      // 패널 언어만 바뀌었으면(조회 키의 언어 칸) 새 응답이 올 때까지 앞 언어의 응답으로 판정한다 —
      // 판정은 언어와 무관한 회차 ID · 번호만 본다. 탭이 잠겼다 풀리며 챗봇 본문이 내려가지 않는다.
      placeholderData: (previous, previousQuery) =>
        previousQuery?.queryKey[2] === animeId ? previous : undefined,
    },
    chatbotQueryClient,
  )

  if (snapshot === null) return { status: 'loading' }
  if (!parsed.success) return { status: 'error' }
  if (anime === null || animeId === null) return { status: 'no-guide' }
  // 싱크 화면 모델의 방 회차가 먼저다. 한 번도 받지 못했으면 방 스냅샷의 회차를 쓴다.
  const cowatchEpisodeId =
    viewEpisodeId ??
    lastViewEpisodeId ??
    parsed.data.sync?.episode.cowatchEpisodeId ??
    null
  if (title.data && guide.data && cowatchEpisodeId !== null) {
    const current = resolveGuideEpisode(
      title.data,
      guide.data,
      cowatchEpisodeId,
    )
    if (current === null) return { status: 'no-episode' }
    const { ko, en } = anime.title
    const animeTitle = (language === 'ko' ? (ko ?? en) : (en ?? ko)) ?? ''
    return { status: 'ready', animeId, current, animeTitle }
  }
  if (title.isError || guide.isError) return { status: 'error' }
  return { status: 'loading' }
}
