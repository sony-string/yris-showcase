import { useEffect, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { cowatchTitleDetailQueryOptions } from '@/api/cowatch-titles'
import type { CreateRoomInput } from '@/api/cowatch-rooms'
import { myProfileQueryOptions } from '@/api/users'
import { isApiError } from '@/lib/api-client'
import {
  readCreateDraft,
  saveCreateDraft,
  type CreateDraft,
} from '@/lib/cowatch-create-draft'
import { hasLink, ottsWithLinks, type OttProvider } from '@/lib/cowatch-ott'
import { isValidJoinCode, isValidRoomTitle } from '@/lib/cowatch-room-input'
import { ERROR_TYPES } from '@/schemas/problem-detail'
import type { AnimeTitle, CowatchTitleDetail } from '@/schemas/cowatch'
import { useAuthStore } from '@/stores/auth-store'

/** 고른 작품 — 자동완성 항목이나 복원한 입력값에서 온다. */
export interface PickedAnime {
  cowatchTitleId: number
  title: AnimeTitle
  /**
   * 목록용 포스터 — 자동완성 항목에서 고르면 그 항목의 값이다(편성하기 미리보기 썸네일). 복원한 입력값에는
   * 없다.
   */
  coverAssetUrl?: string | null
}

export type RoomVisibility = 'PUBLIC' | 'PRIVATE'

interface FormState {
  anime: PickedAnime | null
  /**
   * 볼 OTT — 입력값은 방장이 누른 OTT(처음·작품을 바꾼 뒤 null), 보이는 값은 파생값(누른 OTT, 없으면 링크 있는 OTT가
   * 하나뿐일 때 그 OTT, SPEC-FDH-409-web §3.4).
   */
  provider: OttProvider | null
  /** 고른 시즌 — 아직 고르지 않았으면 null(보이는 값은 회차가 속한 시즌 → 첫 시즌 순으로 채운다). */
  startSeason: number | null
  startId: number | null
  endSeason: number | null
  endId: number | null
  title: string
  visibility: RoomVisibility
  password: string
  /** 입장 알림 — 끄면 만든 직후 방 설정에 저장한다(SPEC-FDH-237-join-ui §3.4). */
  joinNotice: boolean
}

/** 입력값 원본 — 방 제목이 null이면 아직 손대지 않은 것이라 보이는 값은 「{닉네임}의 방」이다. */
interface InputState extends Omit<FormState, 'title'> {
  title: string | null
}

/** 회차 하나의 위치와 고를 수 있는지 — 순서 비교와 비활성 표시에 쓴다. */
export interface EpisodeSlot {
  season: number
  number: number
  isSelectable: boolean
}

function initialForm(): InputState {
  const draft = readCreateDraft()
  return {
    anime:
      draft?.cowatchTitleId == null
        ? null
        : {
            cowatchTitleId: draft.cowatchTitleId,
            title: draft.animeTitle ?? { ko: null, en: null },
          },
    provider: draft?.provider ?? null,
    startSeason: null,
    startId: draft?.startCowatchEpisodeId ?? null,
    endSeason: null,
    endId: draft?.endCowatchEpisodeId ?? null,
    // 빈 제목은 손대지 않은 것으로 본다 — 열 때마다 기본 제목을 채운다.
    title: draft?.title ? draft.title : null,
    visibility: draft?.visibility ?? 'PUBLIC',
    joinNotice: draft?.joinNotice ?? true,
    // 비밀번호는 보관하지 않는다.
    password: '',
  }
}

function toDraft(form: FormState): CreateDraft {
  return {
    cowatchTitleId: form.anime?.cowatchTitleId ?? null,
    animeTitle: form.anime?.title ?? null,
    startCowatchEpisodeId: form.startId,
    endCowatchEpisodeId: form.endId,
    title: form.title,
    visibility: form.visibility,
    joinNotice: form.joinNotice,
    provider: form.provider,
  }
}

function episodeSlots(
  detail: CowatchTitleDetail,
  provider: OttProvider | null,
): Map<number, EpisodeSlot> {
  const slots = new Map<number, EpisodeSlot>()
  for (const season of detail.seasons) {
    for (const episode of season.episodes) {
      slots.set(episode.cowatchEpisodeId, {
        season: season.number,
        number: episode.number,
        isSelectable: provider !== null && hasLink(episode, provider),
      })
    }
  }
  return slots
}

/**
 * 고를 수 있는(고른 OTT 링크가 있는) 회차만 남긴 시즌 — 그런 회차가 없는 시즌은 뺀다. 시즌·회차 칸의
 * 목록과 기본 범위가 같이 쓴다. OTT를 아직 고르지 않았으면(null) 고를 회차가 없다.
 */
export function selectableSeasons(
  detail: CowatchTitleDetail,
  provider: OttProvider | null,
): CowatchTitleDetail['seasons'] {
  if (provider === null) return []
  return detail.seasons
    .map((season) => ({
      ...season,
      episodes: season.episodes.filter((episode) => hasLink(episode, provider)),
    }))
    .filter((season) => season.episodes.length > 0)
}

/** 고를 수 있는 첫 회차와 끝 회차 — 상세는 (시즌, 화) 순이다. 고를 수 있는 회차가 없으면 null. */
function selectableEnds(
  detail: CowatchTitleDetail,
  provider: OttProvider | null,
): { first: number; last: number } | null {
  const ids = selectableSeasons(detail, provider).flatMap((season) =>
    season.episodes.map((episode) => episode.cowatchEpisodeId),
  )
  const first = ids[0]
  const last = ids.at(-1)
  return first === undefined || last === undefined ? null : { first, last }
}

/** (시즌, 화) 순서 — 시즌을 걸쳐도 비교된다. */
function isAfter(a: EpisodeSlot, b: EpisodeSlot): boolean {
  return a.season !== b.season ? a.season > b.season : a.number > b.number
}

/**
 * 방 만들기 폼 — 입력값, 작품 상세 조회, 같은 탭 보관.
 *
 * 볼 OTT는 상세가 오면 링크 있는 OTT로 정한다 — 누른 OTT가 상세에 없으면(복원·다시 받은 상세) 처음 고르기
 * 규칙과 기본 범위로 돌린다. 회차 칸은 고른 OTT 링크가 있는 회차만이다(SPEC-FDH-409-web §3.4).
 *
 * 작품 상세가 오면 그 안에 없거나 링크가 없는 회차 칸만 비워 보이고, 상세가 「지원 목록에서 빠진 작품」
 * 이면 작품과 회차 범위를 비워 보인다 — 저장한 값을 고치는 대신 보이는 값을 파생하고, 보관본은 그
 * 파생값으로 갱신한다. 입력이 바뀔 때마다 보관하고(비밀번호 제외) 여는 순간의 복원만으로는 쓰지 않는다
 * — 깨진 보관본을 지운 빈 폼이 곧바로 다시 저장되면 안 된다. 손대지 않은 방 제목과 보는 범위도 같은
 * 방식으로 기본값(「{닉네임}의 방」, 고를 수 있는 첫 회차~끝 회차)을 파생한다. 회원이 아니면 프로필을 받지
 * 않아 기본 제목이 비고, 로그인하고 돌아오면 채워진다.
 */
export function useCreateRoomForm() {
  const { t } = useTranslation()
  const [form, setForm] = useState(initialForm)
  const isMember = useAuthStore((state) => state.accessToken !== null)
  const profile = useQuery({ ...myProfileQueryOptions, enabled: isMember })
  const detail = useQuery({
    ...cowatchTitleDetailQueryOptions(form.anime?.cowatchTitleId ?? 0),
    enabled: form.anime !== null,
  })

  const isAnimeRemoved =
    form.anime !== null &&
    isApiError(detail.error) &&
    detail.error.type === ERROR_TYPES.cowatchTitleNotFound
  const anime = isAnimeRemoved ? null : form.anime
  const hasDetail = anime !== null && detail.data !== undefined
  const available: OttProvider[] =
    hasDetail && detail.data !== undefined ? ottsWithLinks(detail.data) : []
  // 누른 OTT가 온 상세에 없다 — 보관본에서 되살렸거나 다시 받은 상세에서 링크가 빠졌다.
  const isProviderStale =
    form.provider !== null && hasDetail && !available.includes(form.provider)
  const provider = shownProvider(
    anime,
    form.provider,
    isProviderStale,
    available,
  )
  const slots =
    anime !== null && detail.data !== undefined
      ? episodeSlots(detail.data, provider)
      : null
  const keepEpisode = (id: number | null) => {
    if (id === null || anime === null) return null
    if (slots === null) return id
    return slots.get(id)?.isSelectable === true ? id : null
  }
  // 한쪽 시즌·회차를 아직 고르지 않았으면 그쪽은 고를 수 있는 첫 회차·끝 회차다. 누른 OTT가 상세에 없으면 손대지
  // 않은 것으로 보고 기본 범위를 다시 채운다.
  const isStartUntouched =
    isProviderStale || (form.startSeason === null && form.startId === null)
  const isEndUntouched =
    isProviderStale || (form.endSeason === null && form.endId === null)
  const ends =
    anime !== null && detail.data !== undefined
      ? selectableEnds(detail.data, provider)
      : null
  const startId = isStartUntouched
    ? (ends?.first ?? null)
    : keepEpisode(form.startId)
  const endId = isEndUntouched ? (ends?.last ?? null) : keepEpisode(form.endId)
  // 시즌 칸 — 고른 시즌, 없으면 회차가 속한 시즌, 그것도 없으면 상세의 첫 시즌. 상세에 없는 시즌은
  // 첫 시즌으로 돌린다.
  // 시즌 칸은 고를 수 있는 회차가 있는 시즌만 다룬다 — 목록에 없는 시즌을 보이지 않게.
  const seasonNumbers =
    detail.data === undefined
      ? undefined
      : selectableSeasons(detail.data, provider).map((season) => season.number)
  const firstSeason = anime === null ? null : (seasonNumbers?.[0] ?? null)
  const seasonOf = (chosen: number | null, id: number | null) => {
    if (seasonNumbers === undefined || anime === null) return null
    if (chosen !== null && seasonNumbers.includes(chosen)) return chosen
    const slotSeason = id === null ? undefined : slots?.get(id)?.season
    return slotSeason ?? firstSeason
  }
  const nickname = isMember ? (profile.data?.nickname.trim() ?? '') : ''
  const defaultTitle =
    nickname === '' ? '' : t('cowatch.create.roomTitle.default', { nickname })
  const shown: FormState = {
    ...form,
    title: form.title ?? defaultTitle,
    anime,
    provider,
    startSeason: seasonOf(isStartUntouched ? null : form.startSeason, startId),
    startId,
    endSeason: seasonOf(isEndUntouched ? null : form.endSeason, endId),
    endId,
  }
  const startSlot =
    shown.startId === null ? undefined : slots?.get(shown.startId)
  const endSlot = shown.endId === null ? undefined : slots?.get(shown.endId)
  const isRangeReversed =
    startSlot !== undefined &&
    endSlot !== undefined &&
    isAfter(startSlot, endSlot)

  const isTitleValid = isValidRoomTitle(shown.title)
  const isPasswordValid =
    form.visibility === 'PUBLIC' || isValidJoinCode(form.password)
  const isComplete =
    anime !== null &&
    provider !== null &&
    detail.isSuccess &&
    // 다시 받는 중에는 직전 응답이 남아 있어도 판정하지 않는다 — 바뀐 회차로 보낼 수 있다.
    !detail.isFetching &&
    shown.startId !== null &&
    shown.endId !== null &&
    !isRangeReversed &&
    isTitleValid &&
    isPasswordValid

  // 기본값은 보관하지 않는다 — 다시 열 때 그때의 닉네임·상세로 다시 채운다. OTT도 누른 값만 보관한다(하나뿐이라
  // 저절로 골라진 값·상세에 없는 값은 담지 않는다).
  const draftKey = JSON.stringify(
    toDraft({
      ...shown,
      provider: isProviderStale ? null : form.provider,
      title: form.title ?? '',
      startId: isStartUntouched ? null : shown.startId,
      endId: isEndUntouched ? null : shown.endId,
    }),
  )
  const savedKey = useRef(draftKey)
  useEffect(() => {
    if (draftKey === savedKey.current) return
    savedKey.current = draftKey
    saveCreateDraft(JSON.parse(draftKey) as CreateDraft)
  }, [draftKey])

  function update(patch: Partial<InputState>) {
    setForm((current) => ({ ...current, ...patch }))
  }

  function toInput(): CreateRoomInput | null {
    if (!isComplete || anime === null || provider === null) return null
    if (shown.startId === null || shown.endId === null) return null
    // 보낸 값은 손댄 값으로 굳힌다 — 거절 뒤 상세를 다시 받아도 기본 범위가 다른 회차로 옮겨 가지 않는다.
    update({
      startSeason: shown.startSeason,
      startId: shown.startId,
      endSeason: shown.endSeason,
      endId: shown.endId,
      title: shown.title,
    })
    return {
      title: shown.title.trim(),
      visibility: form.visibility,
      cowatchTitleId: anime.cowatchTitleId,
      startCowatchEpisodeId: shown.startId,
      endCowatchEpisodeId: shown.endId,
      provider,
      ...(form.visibility === 'PRIVATE' ? { joinCode: form.password } : {}),
    }
  }

  return {
    form: shown,
    detail,
    /** 링크 있는 회차가 하나라도 있는 OTT — 상세가 없으면 빈 배열. */
    available,
    isAnimeRemoved,
    isRangeReversed,
    isComplete,
    /**
     * 다른 작품이면 고른 OTT를 풀고 범위를 비워 기본값으로 돌린다. 같은 작품을 다시 고르면 OTT·범위를 그대로
     * 둔다.
     */
    pickAnime: (picked: PickedAnime | null) =>
      update(
        picked !== null && picked.cowatchTitleId === anime?.cowatchTitleId
          ? { anime: picked }
          : {
              anime: picked,
              provider: null,
              startSeason: null,
              startId: null,
              endSeason: null,
              endId: null,
            },
      ),
    /** 다른 OTT를 누르면 범위를 그 OTT의 기본 범위로 되돌린다. 같은 카드를 다시 누르면 그대로다. */
    setProvider: (next: OttProvider) => {
      if (next === provider) return
      update({
        provider: next,
        startSeason: null,
        startId: null,
        endSeason: null,
        endId: null,
      })
    },
    /** 시즌을 바꾸면 같은 쪽 회차를 비운다. */
    setStartSeason: (startSeason: number) =>
      update({ startSeason, startId: null }),
    setEndSeason: (endSeason: number) => update({ endSeason, endId: null }),
    setStart: (startId: number | null) => update({ startId }),
    setEnd: (endId: number | null) => update({ endId }),
    setTitle: (title: string) => update({ title }),
    setVisibility: (visibility: RoomVisibility) => update({ visibility }),
    setPassword: (password: string) => update({ password }),
    setJoinNotice: (joinNotice: boolean) => update({ joinNotice }),
    toInput,
  }
}

export type CreateRoomForm = ReturnType<typeof useCreateRoomForm>

/**
 * 보이는 OTT — 작품이 없으면 null, 누른 OTT가 상세에 있으면(또는 상세를 받는 중이면) 그 값, 아니면 링크 있는
 * OTT가 하나뿐일 때 그 OTT, 둘이거나 없으면 null(안 고름).
 */
export function shownProvider(
  anime: PickedAnime | null,
  picked: OttProvider | null,
  isPickedStale: boolean,
  available: readonly OttProvider[],
): OttProvider | null {
  if (anime === null) return null
  if (picked !== null && !isPickedStale) return picked
  return available.length === 1 ? (available[0] ?? null) : null
}
