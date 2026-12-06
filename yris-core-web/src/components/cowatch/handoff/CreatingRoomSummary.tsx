import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import type { TFunction } from 'i18next'
import { cowatchTitleDetailQueryOptions } from '@/api/cowatch-titles'
import { useAnimeTitle } from '@/lib/anime-title'
import type { CreateDraft } from '@/lib/cowatch-create-draft'
import { formatEpisodeRange } from '@/lib/cowatch-room-labels'
import type { CowatchTitleDetail, EpisodeRef } from '@/schemas/cowatch'
import { HandoffTargetSlot } from './TargetRoomCard'

const NO_TITLE = { ko: null, en: null }

/**
 * 만들던 방 칸 — 방 제목, 작품명, 회차 범위.
 *
 * 입력값에는 회차 ID만 있어 범위는 작품 상세를 한 번 받아 번호로 바꾼다. 작품·회차 ID가 비었거나 상세를
 * 받지 못했거나 회차가 상세에 없으면 범위 줄만 뺀다. 입력값은 읽기만 한다.
 */
export function CreatingRoomSummary({ draft }: { draft: CreateDraft }) {
  const { t } = useTranslation()
  const animeTitle = useAnimeTitle(draft.animeTitle ?? NO_TITLE)
  const { cowatchTitleId, startCowatchEpisodeId, endCowatchEpisodeId } = draft
  const hasRangeIds =
    cowatchTitleId !== null &&
    startCowatchEpisodeId !== null &&
    endCowatchEpisodeId !== null
  const detail = useQuery({
    ...cowatchTitleDetailQueryOptions(cowatchTitleId ?? 0),
    enabled: hasRangeIds,
  })
  const range =
    hasRangeIds && detail.data !== undefined
      ? rangeLine(detail.data, startCowatchEpisodeId, endCowatchEpisodeId, t)
      : null

  return (
    <HandoffTargetSlot label={t('cowatch.handoffTarget.creating')}>
      <div className="border-border bg-surface flex flex-col gap-1.5 rounded-lg border p-4">
        {draft.title.trim() !== '' && (
          <p className="text-primary text-[15px] font-bold">{draft.title}</p>
        )}
        <p className="text-primary text-sm">{animeTitle}</p>
        {range !== null && <p className="text-secondary text-sm">{range}</p>}
      </div>
    </HandoffTargetSlot>
  )
}

function episodeRefOf(
  detail: CowatchTitleDetail,
  cowatchEpisodeId: number,
): EpisodeRef | null {
  for (const season of detail.seasons) {
    const episode = season.episodes.find(
      (candidate) => candidate.cowatchEpisodeId === cowatchEpisodeId,
    )
    if (episode !== undefined) {
      return {
        cowatchEpisodeId,
        season: season.number,
        episode: episode.number,
      }
    }
  }
  return null
}

/** 두 회차가 모두 상세에 있을 때만 범위 문구 — 하나라도 없으면 null. */
function rangeLine(
  detail: CowatchTitleDetail,
  startId: number,
  endId: number,
  t: TFunction,
): string | null {
  const start = episodeRefOf(detail, startId)
  const end = episodeRefOf(detail, endId)
  return start === null || end === null
    ? null
    : formatEpisodeRange({ start, end }, t)
}
