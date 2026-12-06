import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { cowatchTitleDetailQueryOptions } from '@/api/cowatch-titles'
import type { CreateScheduleSlotInput } from '@/api/cowatch-schedule'
import {
  selectableSeasons,
  shownProvider,
  type PickedAnime,
} from '@/hooks/use-create-room-form'
import {
  hasLink,
  ottsWithLinks,
  runtimeOf,
  type OttProvider,
} from '@/lib/cowatch-ott'
import { nextSlotAfter } from '@/lib/cowatch-schedule-grid'
import {
  SCHEDULE_MAX_RUNTIME_SEC,
  toScheduleStartsAt,
} from '@/lib/cowatch-schedule-time'
import type {
  CowatchTitleDetail,
  EpisodeRange,
  EpisodeRef,
} from '@/schemas/cowatch'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'

/**
 * 회차 입력 — `undefined`는 손대지 않은 것(기본값을 보인다), `null`은 시즌을 바꿔 비운 것이다.
 */
interface RangeInput {
  startSeason: number | null
  startId: number | null | undefined
  endSeason: number | null
  endId: number | null | undefined
}

const UNTOUCHED: RangeInput = {
  startSeason: null,
  startId: undefined,
  endSeason: null,
  endId: undefined,
}

interface OrderedEpisode {
  season: number
  id: number
  /** 시즌 안 화 번호 — 편성하기 미리보기 「1~2화」에 쓴다. */
  number: number
  runtimeSec: number | null
  isSelectable: boolean
}

/** 상세의 회차를 (시즌, 화) 순으로 — 고를 수 있는지와 길이는 편성 OTT 링크 기준이다. OTT가 없으면 다 못 고른다. */
function orderedEpisodes(
  detail: CowatchTitleDetail,
  provider: OttProvider | null,
): OrderedEpisode[] {
  return detail.seasons.flatMap((season) =>
    season.episodes.map((episode) => ({
      season: season.number,
      id: episode.cowatchEpisodeId,
      number: episode.number,
      runtimeSec: provider === null ? null : runtimeOf(episode, provider),
      isSelectable: provider !== null && hasLink(episode, provider),
    })),
  )
}

/** 편성 응답의 회차 참조와 같은 꼴 — 편성표 블록과 같은 문구 규칙으로 「1~2화」를 쓴다. */
function refOf(episode: OrderedEpisode): EpisodeRef {
  return {
    cowatchEpisodeId: episode.id,
    season: episode.season,
    episode: episode.number,
  }
}

/**
 * 편성하기 폼 — 작품·회차 범위와, 고른 범위의 끝 시각·사전 검사. 방 만들기 폼과 칸은 같지만 입력값을
 * 보관하지 않고, 기본 범위가 시즌 전체가 아니라 고를 수 있는 첫 회차 하나다(편성 하나는 3시간까지). 끝
 * 회차를 손대지 않았으면 시작 회차를 따라간다.
 *
 * 볼 OTT는 방 만들기와 같은 카드·같은 규칙이다(SD-23) — 회차 거르기와 길이는 고른 OTT 링크로 보고, 본문에 OTT를
 * 싣는다. OTT를 바꾸면 범위를 기본값으로 돌린다.
 *
 * 끝 시각은 고른 칸 + 범위 회차 러닝타임 합이다. 러닝타임을 모르는 회차가 있으면 화면은 끝 시각을 모른다고
 * 보이고 사전 검사를 건너뛴다 — 서버는 TMDB 러닝타임으로 다시 계산해 판정한다.
 */
export function useScheduleSlotForm(
  startsAt: number,
  slots: readonly ScheduleSlot[],
) {
  const [anime, setAnime] = useState<PickedAnime | null>(null)
  const [pickedOtt, setPickedOtt] = useState<OttProvider | null>(null)
  const [rangeInput, setRange] = useState<RangeInput>(UNTOUCHED)
  const detail = useQuery({
    ...cowatchTitleDetailQueryOptions(anime?.cowatchTitleId ?? 0),
    enabled: anime !== null,
  })

  const available: OttProvider[] =
    anime !== null && detail.data !== undefined
      ? ottsWithLinks(detail.data)
      : []
  // 누른 OTT가 온 상세에 없으면 처음 고르기 규칙과 기본 범위로 돌린다(방 만들기와 같다).
  const isProviderStale =
    pickedOtt !== null &&
    anime !== null &&
    detail.data !== undefined &&
    !available.includes(pickedOtt)
  const provider = shownProvider(anime, pickedOtt, isProviderStale, available)
  const range = isProviderStale ? UNTOUCHED : rangeInput
  const episodes =
    detail.data === undefined ? [] : orderedEpisodes(detail.data, provider)
  const seasonNumbers =
    detail.data === undefined
      ? []
      : selectableSeasons(detail.data, provider).map((season) => season.number)
  const keep = (id: number | null) =>
    episodes.some((episode) => episode.id === id && episode.isSelectable)
      ? id
      : null
  const firstId = episodes.find((episode) => episode.isSelectable)?.id ?? null
  const startId =
    range.startId === undefined ? firstId : keep(range.startId ?? null)
  const endId = range.endId === undefined ? startId : keep(range.endId ?? null)
  const seasonOf = (chosen: number | null, id: number | null) => {
    if (chosen !== null && seasonNumbers.includes(chosen)) return chosen
    return (
      episodes.find((episode) => episode.id === id)?.season ??
      seasonNumbers[0] ??
      null
    )
  }
  const startSeason = seasonOf(range.startSeason, startId)
  const endSeason =
    range.endId === undefined && range.endSeason === null
      ? startSeason
      : seasonOf(range.endSeason, endId)

  const startIndex = episodes.findIndex((episode) => episode.id === startId)
  const endIndex = episodes.findIndex((episode) => episode.id === endId)
  const hasRange = startIndex !== -1 && endIndex !== -1
  const isReversed = hasRange && startIndex > endIndex
  const picked =
    hasRange && !isReversed ? episodes.slice(startIndex, endIndex + 1) : []
  const first = picked[0]
  const last = picked[picked.length - 1]
  const episodeRange: EpisodeRange | null =
    first === undefined || last === undefined
      ? null
      : { start: refOf(first), end: refOf(last) }
  const runtimeSec =
    picked.length === 0 || picked.some((episode) => episode.runtimeSec === null)
      ? null
      : picked.reduce((sum, episode) => sum + (episode.runtimeSec ?? 0), 0)
  const endsAt = runtimeSec === null ? null : startsAt + runtimeSec * 1000
  const nextSlot = nextSlotAfter(startsAt, slots)
  const isOverLimit =
    runtimeSec !== null && runtimeSec > SCHEDULE_MAX_RUNTIME_SEC
  const overlapsNext =
    endsAt !== null &&
    nextSlot !== undefined &&
    endsAt > Date.parse(nextSlot.startsAt)
  const isComplete =
    anime !== null &&
    provider !== null &&
    detail.isSuccess &&
    !detail.isFetching &&
    picked.length > 0 &&
    !isOverLimit &&
    !overlapsNext

  function toInput(): CreateScheduleSlotInput | null {
    if (
      !isComplete ||
      anime === null ||
      provider === null ||
      startId === null ||
      endId === null
    ) {
      return null
    }
    return {
      cowatchTitleId: anime.cowatchTitleId,
      startCowatchEpisodeId: startId,
      endCowatchEpisodeId: endId,
      startsAt: toScheduleStartsAt(startsAt),
      provider,
    }
  }

  return {
    anime,
    detail,
    /** 보이는 OTT — 누른 OTT, 없으면 링크 있는 OTT가 하나뿐일 때 그 OTT. */
    provider,
    /** 링크 있는 회차가 하나라도 있는 OTT — 상세가 없으면 빈 배열. */
    available,
    startSeason,
    startId,
    endSeason,
    endId,
    isReversed,
    /** 고른 범위(편성 응답과 같은 꼴) — 범위가 아직 없거나 거꾸로면 null. */
    episodeRange,
    endsAt,
    hasUnknownRuntime: picked.length > 0 && runtimeSec === null,
    isOverLimit,
    nextSlot: overlapsNext ? nextSlot : undefined,
    isComplete,
    /** 다른 작품이면 고른 OTT를 풀고 범위를 기본값으로 돌린다. */
    pickAnime: (next: PickedAnime | null) => {
      if (next?.cowatchTitleId !== anime?.cowatchTitleId) {
        setPickedOtt(null)
        setRange(UNTOUCHED)
      }
      setAnime(next)
    },
    /** 다른 OTT를 누르면 범위를 기본값으로 돌린다. 같은 카드를 다시 누르면 그대로다. */
    setProvider: (next: OttProvider) => {
      if (next === provider) return
      setPickedOtt(next)
      setRange(UNTOUCHED)
    },
    setStartSeason: (season: number) =>
      setRange((current) => ({
        ...current,
        startSeason: season,
        startId: null,
      })),
    setStart: (id: number | null) =>
      setRange((current) => ({ ...current, startId: id })),
    setEndSeason: (season: number) =>
      setRange((current) => ({ ...current, endSeason: season, endId: null })),
    setEnd: (id: number | null) =>
      setRange((current) => ({ ...current, endId: id })),
    toInput,
  }
}

export type ScheduleSlotForm = ReturnType<typeof useScheduleSlotForm>
