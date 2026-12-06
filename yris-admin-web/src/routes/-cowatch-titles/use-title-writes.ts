import { useState } from 'react'
import {
  useIsMutating,
  useMutation,
  useQueryClient,
} from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import {
  addEpisode,
  attachCoupangPlayTitles,
  attachNetflixTitle,
  attachTvingTitles,
  clearCoupangPlayLink,
  clearNetflixLink,
  clearTvingLink,
  cowatchTitleQueryOptions,
  deleteCowatchBanner,
  deleteCowatchCover,
  deleteCowatchTitle,
  deleteEpisode,
  detachCoupangPlayTitle,
  detachNetflixTitle,
  detachTvingTitle,
  refreshTmdb,
  saveEpisodeLinks,
  setCoupangPlayLink,
  setNetflixLink,
  setPublication,
  setTmdbEpisodeGroup,
  setTvingLink,
  updateEpisodeNumber,
  updateRuntime,
  uploadCowatchBanner,
  uploadCowatchCover,
} from '@/api/cowatch-titles'
import type {
  CoupangPlayTitleInput,
  EpisodeAddInput,
  EpisodeNumberInput,
  TvingTitleInput,
} from '@/api/cowatch-titles'
import {
  CoupangPlayInputError,
  requireCoupangPlayVideoId,
} from '@/lib/coupang-play-input'
import { NetflixExtensionError, isAbortError } from '@/lib/netflix-extension'
import { NetflixInputError, requireNetflixId } from '@/lib/netflix-input'
import { TvingInputError, requireTvingVideoId } from '@/lib/tving-input'
import type {
  CoupangPlayCollect,
  CowatchTitle,
  CowatchTitleWrite,
  EpisodeAdd,
  FoundBy,
  NetflixCollect,
  NumberConflict,
  TmdbRefresh,
  TvingCollect,
} from '@/schemas/cowatch-titles'
import type { CollectedTitle } from '@/schemas/netflix-extension'
import {
  assertCollectedKind,
  formatRanges,
  isMovie,
  netflixVideoIdsOf,
  numberConflictsOf,
  publishedNotice,
  seasonEpisodeCode,
  titleName,
} from './display'
import {
  KNOWN_SLUGS,
  TitleKindError,
  describeFailure,
  slugOf,
} from './messages'
import type { FailureContext } from './messages'
import {
  ReportedRefreshFailure,
  refreshCoupangPlayOnce,
  refreshNetflixOnce,
  refreshTvingOnce,
} from './refresh-flow'
import type {
  CoupangPlayRefreshDone,
  NetflixRefreshDone,
  TvingRefreshDone,
} from './refresh-flow'
import { netflixVideoTitlesKey, toVideoTitles } from './use-netflix-extension'
import type {
  NetflixExtension,
  NetflixVideoTitle,
} from './use-netflix-extension'

/**
 * 작품 화면의 쓰기 훅 — 라우트(작품 화면)가 한 번 들고 단계 패널에 내려준다(SPEC-FDH-230-web
 * §3.2). 단계를 옮겨도 이 훅은 살아 있어, 수집이 끝나면 응답으로 캐시와 요약을 갱신한다(§5).
 *
 * - 쓰기는 전부 `['cowatch-title-write', id]` 한 키다 — 진행 중이면 이 작품의 다른 쓰기 버튼을
 *   모두 끈다(`useIsMutating`). 스테퍼와 화면 떠나기는 막지 않는다.
 * - 성공하면 작품 조회를 다시 부르지 않고 응답 `result`로 그린다(낙관적 표시 없음).
 * - 실패하면 §3.4 문구를 남기고, §3.4가 정한 실패면 작품이나 연결안을 다시 받는다.
 * - 넷플릭스 쓰기는 어드민 확장 작업부터 서버 응답까지가 한 mutation이다. 확장 실패는 서버에 올리지
 *   않는다 — 다시 수집만 그 실패를 보고해 마지막 수집 실패로 남긴다(LD-10).
 * - 모은 결과가 작품 종류와 맞지 않으면(영화 모양, SD-32) 올리지도 보고하지도 않는다. 영화 작품에서
 *   옛 확장이 영화를 거부한 실패도 보고하지 않는다(ARCH LD-14).
 */

export type WriteKind =
  | 'runtime'
  | 'tmdb-refresh'
  | 'netflix-attach'
  | 'netflix-refresh'
  | 'netflix-detach'
  | 'link-set'
  | 'link-clear'
  | 'links-save'
  /** 목록 포스터 올리기·지우기. */
  | 'cover'
  /** 메인 배너 올리기·지우기. */
  | 'banner'
  | 'publication'
  | 'delete'
  /** 시즌 나누기 — 그룹 정하기·풀기(#29, SD-35). */
  | 'episode-group'
  /** 번호 고치기·되돌리기(#30, SD-36). */
  | 'episode-number'
  /** 회차 직접 추가(#31, SD-37). */
  | 'episode-add'
  /** 직접 추가한 회차 지우기(#32, SD-37). */
  | 'episode-delete'
  /** TVING 작품 붙이기·다시 수집·떼기(T3·T4·T8, SPEC-FDH-409-admin). */
  | 'tving-attach'
  | 'tving-refresh'
  | 'tving-detach'
  /** TVING 링크 직접 넣기·떼기(T6·T7). */
  | 'tving-link-set'
  | 'tving-link-clear'
  /** 쿠팡플레이 작품 붙이기·다시 수집·떼기, 링크 직접 넣기·떼기(cowatch-extension#66). */
  | 'coupang-play-attach'
  | 'coupang-play-refresh'
  | 'coupang-play-detach'
  | 'coupang-play-link-set'
  | 'coupang-play-link-clear'

export interface WriteFeedback {
  kind: WriteKind
  /** 행 단위 쓰기(러닝타임·링크·번호)의 같이보기 회차 번호 — 문구를 그 행에 붙인다. */
  cowatchEpisodeId?: number
  tone: 'error' | 'info'
  text: string
  /** 409 `cowatch-episode-number-conflict`의 겹침 목록(SD-38) — 문구 아래 목록으로 그린다. */
  conflicts?: NumberConflict[]
}

export function titleWriteKey(cowatchTitleId: number) {
  return ['cowatch-title-write', cowatchTitleId] as const
}

/** 작품을 다시 읽는 슬러그(§3.4). 모르는 슬러그·슬러그 없음도 다시 읽는다. */
const REFETCH_TITLE_SLUGS = [
  'cowatch-episode-not-found',
  'cowatch-title-published',
  'netflix-episode-in-use',
  'netflix-title-not-attached',
  'tving-episode-in-use',
  'tving-title-not-attached',
  'coupang-play-episode-in-use',
  'coupang-play-title-not-attached',
  'collect-timeout',
  'cowatch-episode-not-deletable',
]

function shouldRefetchTitle(kind: WriteKind, error: unknown): boolean {
  // 화면이 못 읽은 입력·종류 어긋남은 아무것도 올리지 않았다.
  if (error instanceof NetflixInputError) return false
  if (error instanceof TvingInputError) return false
  if (error instanceof CoupangPlayInputError) return false
  if (error instanceof TitleKindError) return false
  // 확장 실패는 서버를 부르기 전이다 — 다시 수집 안에서만 작품을 다시 읽는다(§3.4).
  if (error instanceof NetflixExtensionError) {
    return (
      kind === 'netflix-refresh' ||
      kind === 'tving-refresh' ||
      kind === 'coupang-play-refresh'
    )
  }
  // 수집의 실패는 결과를 모르므로 무엇이든 다시 읽어 그린다.
  if (
    kind === 'tmdb-refresh' ||
    kind === 'netflix-refresh' ||
    kind === 'tving-refresh' ||
    kind === 'coupang-play-refresh'
  ) {
    return true
  }
  const slug = slugOf(error)
  if (slug === null) return true
  return REFETCH_TITLE_SLUGS.includes(slug) || !KNOWN_SLUGS.includes(slug)
}

function shouldRefetchSuggestions(kind: WriteKind, slug: string | null) {
  if (slug === 'episode-link-conflict' || slug === 'anime-not-found')
    return true
  return kind === 'links-save' && slug === 'invalid-request'
}

export function tmdbSummaryText(summary: {
  added: number[]
  tmdbMissing: number[]
  returned: number[]
}): string {
  return `새 회차 ${formatRanges(summary.added)} · TMDB에서 빠짐 ${formatRanges(summary.tmdbMissing)} · 돌아옴 ${formatRanges(summary.returned)}`
}

export function tvingSummaryText(summary: TvingCollect['summary']): string {
  return `새로 끼움 ${summary.linked} · 사라짐 ${formatRanges(summary.gone)} · 돌아옴 ${formatRanges(summary.returned)} · 남는 회차 ${summary.leftover} · 다른 같이보기 작품이 쓰는 회차 ${summary.inUseSkipped}개 건너뜀`
}

export function coupangPlaySummaryText(
  summary: CoupangPlayCollect['summary'],
): string {
  return `새로 끼움 ${summary.linked} · 사라짐 ${formatRanges(summary.gone)} · 돌아옴 ${formatRanges(summary.returned)} · 남는 회차 ${summary.leftover} · 다른 같이보기 작품이 쓰는 회차 ${summary.inUseSkipped}개 건너뜀`
}

export function netflixSummaryText(summary: NetflixCollect['summary']): string {
  return `새로 끼움 ${summary.linked} · 사라짐 ${formatRanges(summary.gone)} · 돌아옴 ${formatRanges(summary.returned)} · 남는 넷플릭스 회차 ${summary.leftover} · 다른 같이보기 작품이 쓰는 회차 ${summary.inUseSkipped}개 건너뜀`
}

interface WriteSpec<V, R> {
  kind: WriteKind
  mutationFn: (variables: V) => Promise<R>
  onSuccess: (response: R, variables: V) => void | Promise<void>
  cowatchEpisodeId?: (variables: V) => number
  context?: FailureContext
}

interface WriteContext {
  cowatchTitleId: number
  queryClient: QueryClient
  setFeedback: (feedback: WriteFeedback | null) => void
  onWriteStart: (kind: WriteKind) => void
  onTitleGone: () => void
  applyResult: (result: CowatchTitle) => void
}

function useTitleWrite<V, R>(context: WriteContext, spec: WriteSpec<V, R>) {
  const { cowatchTitleId, queryClient } = context
  return useMutation({
    mutationKey: titleWriteKey(cowatchTitleId),
    mutationFn: spec.mutationFn,
    onMutate: () => {
      context.setFeedback(null)
      context.onWriteStart(spec.kind)
    },
    onSuccess: async (response, variables) => {
      await spec.onSuccess(response, variables)
      void queryClient.invalidateQueries({ queryKey: ['cowatch-titles'] })
      void queryClient.invalidateQueries({ queryKey: ['cowatch-history'] })
    },
    onError: async (error, variables) => {
      // 화면을 떠나 버린 확장 작업이다 — 아무것도 올라가지 않았고 보일 자리도 없다.
      if (isAbortError(error)) return
      // 실패도 이력에 남을 수 있다(수집 실패 줄) — 이력은 실패 뒤에도 무효화한다.
      void queryClient.invalidateQueries({ queryKey: ['cowatch-history'] })
      const failureContext = spec.context ?? 'other'
      if (error instanceof ReportedRefreshFailure) {
        context.applyResult(error.result)
        context.setFeedback({
          kind: spec.kind,
          tone: 'error',
          text: describeFailure(error.failure, failureContext),
        })
        return
      }
      const slug = slugOf(error)
      if (slug === 'cowatch-title-not-found') {
        context.onTitleGone()
        return
      }
      context.setFeedback({
        kind: spec.kind,
        cowatchEpisodeId: spec.cowatchEpisodeId?.(variables),
        tone: 'error',
        text: describeFailure(error, failureContext),
        conflicts: numberConflictsOf(error) ?? undefined,
      })
      if (shouldRefetchSuggestions(spec.kind, slug)) {
        void queryClient.invalidateQueries({
          queryKey: ['cowatch-link-suggestions', cowatchTitleId],
        })
      }
      if (shouldRefetchTitle(spec.kind, error)) {
        await queryClient.invalidateQueries({
          queryKey: cowatchTitleQueryOptions(cowatchTitleId).queryKey,
        })
      }
    },
  })
}

interface UseTitleWritesOptions {
  /** 작품 화면이 든 어드민 넷플릭스 확장 — 넷플릭스 쓰기가 이것으로 모으고 묻는다. */
  extension: NetflixExtension
  /** 쓰기가 시작될 때 — 작품 화면은 여기서 지난 미리 모으기 결과를 치운다. */
  onWriteStart?: (kind: WriteKind) => void
  /** 끼우기가 성공했을 때 — 끼운 미리 모으기 결과는 더 쓸 데가 없다. */
  onAttached?: () => void
  /** TVING 붙이기가 성공했을 때 — TVING 미리보기를 비운다(§5.8). */
  onTvingAttached?: () => void
  /** 쿠팡플레이 붙이기가 성공했을 때 — 쿠팡플레이 미리보기를 비운다. */
  onCoupangPlayAttached?: () => void
}

export function useTitleWrites(
  cowatchTitleId: number,
  options: UseTitleWritesOptions,
) {
  const { extension } = options
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [feedback, setFeedback] = useState<WriteFeedback | null>(null)
  const isWriting =
    useIsMutating({ mutationKey: titleWriteKey(cowatchTitleId) }) > 0

  const titleKey = cowatchTitleQueryOptions(cowatchTitleId).queryKey

  /**
   * 응답으로 바뀔 넷플릭스 제목 키를 미리 채운다 — 작품 캐시보다 **먼저**. 제목 조회 키가 링크 ID
   * 목록이라 링크가 바뀌면 키가 바뀌고, 비어 있으면 표가 확장에 다시 묻는다(§3.2).
   *
   * 그 키의 지금 값(없으면 이전 키의 값)에 `known`(이번 쓰기가 받은 제목)을 덮어, 새 키의 ID를 **전부**
   * 알 때만 채운다. 모르는 ID가 있으면 비워 둬 표가 묻게 한다 — 떼기처럼 ID가 줄기만 하는 쓰기는 늘
   * 채워진다.
   */
  function seedNetflixTitles(
    next: CowatchTitle,
    known: readonly NetflixVideoTitle[] = [],
  ) {
    const nextIds = netflixVideoIdsOf(next)
    if (nextIds.length === 0) return
    const nextKey = netflixVideoTitlesKey(cowatchTitleId, nextIds)
    const current = queryClient.getQueryData<NetflixVideoTitle[]>(nextKey)
    if (current !== undefined && known.length === 0) return
    const previous = queryClient.getQueryData<CowatchTitle>(titleKey)
    const base =
      current ??
      (previous === undefined
        ? undefined
        : queryClient.getQueryData<NetflixVideoTitle[]>(
            netflixVideoTitlesKey(cowatchTitleId, netflixVideoIdsOf(previous)),
          ))
    const titles = new Map<number, string | null>()
    for (const row of [...(base ?? []), ...known]) {
      titles.set(row.netflixVideoId, row.title)
    }
    if (nextIds.some((videoId) => !titles.has(videoId))) return
    queryClient.setQueryData<NetflixVideoTitle[]>(
      nextKey,
      nextIds.map((videoId) => ({
        netflixVideoId: videoId,
        title: titles.get(videoId) ?? null,
      })),
    )
  }

  function applyResult(
    result: CowatchTitle,
    known?: readonly NetflixVideoTitle[],
  ) {
    seedNetflixTitles(result, known)
    queryClient.setQueryData(titleKey, result)
  }

  function leaveToList(state: {
    cowatchTitleNotFound?: boolean
    cowatchTitleDeleted?: string
  }) {
    void queryClient.invalidateQueries({ queryKey: ['cowatch-titles'] })
    // 떠날 때 확인(③)을 묻지 않는다 — 작품이 이미 없다.
    // 작품 캐시는 **옮긴 뒤에** 지운다. 먼저 지우면 아직 붙어 있는 작품 화면의 조회가 다시 나가
    // 404를 받고, 그 404가 「찾을 수 없다」 이동으로 이 이동(「지웠다」)을 덮는다(실측).
    void navigate({
      to: '/cowatch/titles',
      search: { page: 1 },
      replace: true,
      state,
      ignoreBlocker: true,
    }).then(() => queryClient.removeQueries({ queryKey: titleKey }))
  }

  const context: WriteContext = {
    cowatchTitleId,
    queryClient,
    setFeedback,
    onWriteStart: (kind) => options.onWriteStart?.(kind),
    onTitleGone: () => leaveToList({ cowatchTitleNotFound: true }),
    applyResult: (result) => applyResult(result),
  }

  const saveRuntime = useTitleWrite(context, {
    kind: 'runtime',
    mutationFn: ({
      cowatchEpisodeId,
      runtimeSec,
    }: {
      cowatchEpisodeId: number
      runtimeSec: number | null
    }) => updateRuntime(cowatchTitleId, cowatchEpisodeId, runtimeSec),
    cowatchEpisodeId: (variables) => variables.cowatchEpisodeId,
    onSuccess: ({ result }) => applyResult(result),
  })

  const refreshTmdbTitle = useTitleWrite<undefined, TmdbRefresh>(context, {
    kind: 'tmdb-refresh',
    mutationFn: () => refreshTmdb(cowatchTitleId),
    onSuccess: ({ result, summary }) => {
      applyResult(result)
      setFeedback({
        kind: 'tmdb-refresh',
        tone: 'info',
        text: tmdbSummaryText(summary),
      })
    },
  })

  const setEpisodeGroup = useTitleWrite<
    { groupId: string | null; name: string | null },
    TmdbRefresh
  >(context, {
    kind: 'episode-group',
    mutationFn: ({ groupId }) => setTmdbEpisodeGroup(cowatchTitleId, groupId),
    onSuccess: ({ result, summary }, { groupId, name }) => {
      applyResult(result)
      const done =
        groupId === null
          ? '그룹을 풀어 TMDB 시즌·화로 되돌렸다'
          : `「${name ?? groupId}」 그룹으로 시즌을 나눴다`
      setFeedback({
        kind: 'episode-group',
        tone: 'info',
        text: `${done} · ${tmdbSummaryText(summary)}`,
      })
    },
  })

  const saveEpisodeNumber = useTitleWrite(context, {
    kind: 'episode-number',
    mutationFn: ({
      cowatchEpisodeId,
      input,
    }: {
      cowatchEpisodeId: number
      input: EpisodeNumberInput
    }) => updateEpisodeNumber(cowatchTitleId, cowatchEpisodeId, input),
    cowatchEpisodeId: (variables) => variables.cowatchEpisodeId,
    onSuccess: ({ result }) => applyResult(result),
  })

  const addTitleEpisode = useTitleWrite<EpisodeAddInput, EpisodeAdd>(context, {
    kind: 'episode-add',
    mutationFn: (input) => addEpisode(cowatchTitleId, input),
    onSuccess: ({ result }, input) => {
      applyResult(result)
      setFeedback({
        kind: 'episode-add',
        tone: 'info',
        text: `${seasonEpisodeCode(input.seasonNumber, input.episodeNumber)} 회차를 직접 추가했다`,
      })
    },
  })

  const deleteTitleEpisode = useTitleWrite(context, {
    kind: 'episode-delete',
    mutationFn: ({
      cowatchEpisodeId,
    }: {
      cowatchEpisodeId: number
      code: string
    }) => deleteEpisode(cowatchTitleId, cowatchEpisodeId),
    cowatchEpisodeId: (variables) => variables.cowatchEpisodeId,
    onSuccess: ({ result }, { code }) => {
      applyResult(result)
      setFeedback({
        kind: 'episode-delete',
        tone: 'info',
        text: `직접 추가한 ${code} 회차를 지웠다`,
      })
    },
  })

  const attachNetflix = useTitleWrite(context, {
    kind: 'netflix-attach',
    mutationFn: ({
      collected,
      foundBy,
    }: {
      collected: CollectedTitle
      foundBy: FoundBy
    }) => {
      const title = queryClient.getQueryData<CowatchTitle>(titleKey)
      if (title) assertCollectedKind(title, collected)
      return attachNetflixTitle(cowatchTitleId, {
        collected,
        foundBy,
        extensionVersion: extension.requireVersion(),
      })
    },
    onSuccess: ({ result, summary, netflixEpisodeTitles }, { collected }) => {
      // 새로 붙인 작품 회차는 응답 제목으로 안다(제목이 없는 회차도 「없음」으로 안다).
      const titles = new Map(
        netflixEpisodeTitles.map((row) => [row.netflixVideoId, row.title]),
      )
      applyResult(
        result,
        collected.episodes.map((episode) => ({
          netflixVideoId: episode.videoId,
          title: titles.get(episode.videoId) ?? null,
        })),
      )
      options.onAttached?.()
      setFeedback({
        kind: 'netflix-attach',
        tone: 'info',
        text: netflixSummaryText(summary),
      })
    },
  })

  const refreshNetflixTitle = useTitleWrite<undefined, NetflixRefreshDone>(
    context,
    {
      kind: 'netflix-refresh',
      context: 'netflix-refresh',
      // 정기 갱신 화면과 같은 함수다(ARCH LD-20) — 확장 실패면 보고하고, 떼어진 작품의 보고 거절은 확장
      // 실패로 바꿔 던진다. 확장 실패라 작품을 다시 읽어 지금 상태를 그린다(§3.4).
      mutationFn: async () => {
        const title = queryClient.getQueryData<CowatchTitle>(titleKey)
        if (!title) throw new Error('작품 조회가 없다')
        return refreshNetflixOnce(cowatchTitleId, title, extension)
      },
      onSuccess: ({ response, collected, videos }) => {
        // 올린 회차는 응답 제목으로, 직접 링크 확인 대상은 lookup 답으로 안다(§3.2).
        const titles = new Map(
          response.netflixEpisodeTitles.map((row) => [
            row.netflixVideoId,
            row.title,
          ]),
        )
        applyResult(response.result, [
          ...collected.flatMap((one) =>
            one.episodes.map((episode) => ({
              netflixVideoId: episode.videoId,
              title: titles.get(episode.videoId) ?? null,
            })),
          ),
          ...toVideoTitles(videos),
        ])
        setFeedback({
          kind: 'netflix-refresh',
          tone: 'info',
          text: netflixSummaryText(response.summary),
        })
      },
    },
  )

  const attachTving = useTitleWrite(context, {
    kind: 'tving-attach',
    // 미리보기에 쓴 모은 결과 그대로 올린다 — 확장을 다시 부르지 않는다(SPEC-FDH-409-admin W8).
    mutationFn: (titles: TvingTitleInput[]) =>
      attachTvingTitles(cowatchTitleId, {
        titles,
        extensionVersion: extension.requireVersion(),
      }),
    onSuccess: ({ result, summary }) => {
      applyResult(result)
      options.onTvingAttached?.()
      setFeedback({
        kind: 'tving-attach',
        tone: 'info',
        text: tvingSummaryText(summary),
      })
    },
  })

  const refreshTvingTitle = useTitleWrite<undefined, TvingRefreshDone>(
    context,
    {
      kind: 'tving-refresh',
      context: 'tving-refresh',
      // 정기 갱신 화면과 같은 함수다(§3.11) — 확장 실패면 보고하고 작품을 다시 읽는다.
      mutationFn: async () => {
        const title = queryClient.getQueryData<CowatchTitle>(titleKey)
        if (!title) throw new Error('작품 조회가 없다')
        return refreshTvingOnce(cowatchTitleId, title, extension)
      },
      onSuccess: ({ response }) => {
        applyResult(response.result)
        setFeedback({
          kind: 'tving-refresh',
          tone: 'info',
          text: tvingSummaryText(response.summary),
        })
      },
    },
  )

  const detachTving = useTitleWrite(context, {
    kind: 'tving-detach',
    mutationFn: (tvingTitleId: string) =>
      detachTvingTitle(cowatchTitleId, tvingTitleId),
    onSuccess: ({ result }) => applyResult(result),
  })

  const setTvingLinkWrite = useTitleWrite(context, {
    kind: 'tving-link-set',
    mutationFn: async ({
      cowatchEpisodeId,
      input,
    }: {
      cowatchEpisodeId: number
      input: string
    }) => {
      // 영화 작품은 영화 코드만, TV 작품은 회차 코드만 받는다(SD-40, W29). 못 읽는 입력(작품 코드 포함)은
      // 확장·서버를 부르지 않는다(§3.11).
      const title = queryClient.getQueryData<CowatchTitle>(titleKey)
      const movie = title !== undefined && isMovie(title)
      const videoId = requireTvingVideoId(input, movie ? 'movie' : 'episode')
      const extensionVersion = extension.requireVersion()
      // 확장이 소속 작품·길이·구간(영화는 길이·판)을 확인한다(W10) — 그 값을 그대로 올린다.
      const resolved = await extension.tvingResolve(videoId)
      return setTvingLink(cowatchTitleId, cowatchEpisodeId, {
        videoId,
        ownerTvingTitleId: resolved.tvingTitleId,
        runtimeSec: resolved.runtimeSec,
        openingSec: resolved.openingSec,
        recapSec: resolved.recapSec,
        // 판은 영화만 싣는다 — TV 작품의 T6에 판이 있으면 400이다(SD-41).
        ...(resolved.version === null ? {} : { version: resolved.version }),
        extensionVersion,
      })
    },
    cowatchEpisodeId: (variables) => variables.cowatchEpisodeId,
    onSuccess: ({ result }) => applyResult(result),
  })

  const clearTvingLinkWrite = useTitleWrite(context, {
    kind: 'tving-link-clear',
    mutationFn: (cowatchEpisodeId: number) =>
      clearTvingLink(cowatchTitleId, cowatchEpisodeId),
    cowatchEpisodeId: (cowatchEpisodeId) => cowatchEpisodeId,
    onSuccess: ({ result }) => applyResult(result),
  })

  const attachCoupangPlay = useTitleWrite(context, {
    kind: 'coupang-play-attach',
    // 미리보기에 쓴 모은 결과 그대로 올린다 — 확장을 다시 부르지 않는다.
    mutationFn: (titles: CoupangPlayTitleInput[]) =>
      attachCoupangPlayTitles(cowatchTitleId, {
        titles,
        extensionVersion: extension.requireVersion(),
      }),
    onSuccess: ({ result, summary }) => {
      applyResult(result)
      options.onCoupangPlayAttached?.()
      setFeedback({
        kind: 'coupang-play-attach',
        tone: 'info',
        text: coupangPlaySummaryText(summary),
      })
    },
  })

  const refreshCoupangPlayTitle = useTitleWrite<
    undefined,
    CoupangPlayRefreshDone
  >(context, {
    kind: 'coupang-play-refresh',
    context: 'coupang-play-refresh',
    // 정기 갱신 화면과 같은 함수다 — 확장 실패면 보고하고 작품을 다시 읽는다.
    mutationFn: async () => {
      const title = queryClient.getQueryData<CowatchTitle>(titleKey)
      if (!title) throw new Error('작품 조회가 없다')
      return refreshCoupangPlayOnce(cowatchTitleId, title, extension)
    },
    onSuccess: ({ response }) => {
      applyResult(response.result)
      setFeedback({
        kind: 'coupang-play-refresh',
        tone: 'info',
        text: coupangPlaySummaryText(response.summary),
      })
    },
  })

  const detachCoupangPlay = useTitleWrite(context, {
    kind: 'coupang-play-detach',
    mutationFn: (coupangPlayTitleId: string) =>
      detachCoupangPlayTitle(cowatchTitleId, coupangPlayTitleId),
    onSuccess: ({ result }) => applyResult(result),
  })

  const setCoupangPlayLinkWrite = useTitleWrite(context, {
    kind: 'coupang-play-link-set',
    mutationFn: async ({
      cowatchEpisodeId,
      input,
    }: {
      cowatchEpisodeId: number
      input: string
    }) => {
      // 영화 작품은 영화 ID·주소를, TV 작품은 회차 ID·재생 주소를 받는다(계약서 §14). 못 읽는 입력(TV
      // 작품의 작품 주소 포함)은 확장·서버를 부르지 않는다.
      const title = queryClient.getQueryData<CowatchTitle>(titleKey)
      const movie = title !== undefined && isMovie(title)
      const videoId = requireCoupangPlayVideoId(
        input,
        movie ? 'movie' : 'episode',
      )
      const extensionVersion = extension.requireVersion()
      // 확장이 소속 작품·길이를 확인한다(규약 6, 영화는 소속 작품 = 그 영화) — 그 값을 그대로 올린다.
      const resolved = await extension.coupangPlayResolve(videoId)
      return setCoupangPlayLink(cowatchTitleId, cowatchEpisodeId, {
        videoId,
        ownerCoupangPlayTitleId: resolved.coupangPlayTitleId,
        runtimeSec: resolved.runtimeSec,
        extensionVersion,
      })
    },
    cowatchEpisodeId: (variables) => variables.cowatchEpisodeId,
    onSuccess: ({ result }) => applyResult(result),
  })

  const clearCoupangPlayLinkWrite = useTitleWrite(context, {
    kind: 'coupang-play-link-clear',
    mutationFn: (cowatchEpisodeId: number) =>
      clearCoupangPlayLink(cowatchTitleId, cowatchEpisodeId),
    cowatchEpisodeId: (cowatchEpisodeId) => cowatchEpisodeId,
    onSuccess: ({ result }) => applyResult(result),
  })

  const detachNetflix = useTitleWrite(context, {
    kind: 'netflix-detach',
    mutationFn: (netflixTitleId: number) =>
      detachNetflixTitle(cowatchTitleId, netflixTitleId),
    onSuccess: ({ result }) => applyResult(result),
  })

  const setLink = useTitleWrite(context, {
    kind: 'link-set',
    mutationFn: async ({
      cowatchEpisodeId,
      input,
      autoVideoId,
    }: {
      cowatchEpisodeId: number
      input: string
      /** 그 행의 자동 ID(사라진 링크 ID) — 같으면 소속을 묻지 않는다. */
      autoVideoId: number | null
    }) => {
      const netflixVideoId = requireNetflixId(input)
      const extensionVersion = extension.requireVersion()
      const ownerNetflixTitleId =
        netflixVideoId === autoVideoId
          ? null
          : await extension.resolve(netflixVideoId)
      const write = await setNetflixLink(cowatchTitleId, cowatchEpisodeId, {
        netflixVideoId,
        ownerNetflixTitleId,
        extensionVersion,
      })
      // 넣은 줄의 넷플릭스 제목을 바로 보이려고 그 ID 하나만 묻는다(NFR-1 허용 1회). 링크는 이미
      // 저장됐으므로 이 조회가 실패해도 쓰기는 성공이다 — 그때는 표가 새 키로 다시 묻는다.
      const known = await extension
        .lookup([netflixVideoId])
        .then(toVideoTitles)
        .catch(() => [])
      return { write, known }
    },
    cowatchEpisodeId: (variables) => variables.cowatchEpisodeId,
    onSuccess: ({ write, known }) => applyResult(write.result, known),
  })

  const clearLink = useTitleWrite(context, {
    kind: 'link-clear',
    mutationFn: (cowatchEpisodeId: number) =>
      clearNetflixLink(cowatchTitleId, cowatchEpisodeId),
    cowatchEpisodeId: (cowatchEpisodeId) => cowatchEpisodeId,
    onSuccess: ({ result }) => applyResult(result),
  })

  const saveLinks = useTitleWrite(context, {
    kind: 'links-save',
    mutationFn: (input: {
      animeId: number | null
      links: { cowatchEpisodeId: number; episodeId: number }[]
    }) => saveEpisodeLinks(cowatchTitleId, input),
    context: 'link-save',
    onSuccess: async ({ result }) => {
      applyResult(result)
      await queryClient.invalidateQueries({
        queryKey: ['cowatch-link-suggestions', cowatchTitleId],
      })
    },
  })

  const uploadCover = useTitleWrite(context, {
    kind: 'cover',
    mutationFn: (file: File) => uploadCowatchCover(cowatchTitleId, file),
    onSuccess: ({ result }) => applyResult(result),
  })

  const deleteCover = useTitleWrite<undefined, CowatchTitleWrite>(context, {
    kind: 'cover',
    mutationFn: () => deleteCowatchCover(cowatchTitleId),
    onSuccess: ({ result }) => applyResult(result),
  })

  const uploadBanner = useTitleWrite(context, {
    kind: 'banner',
    mutationFn: (file: File) => uploadCowatchBanner(cowatchTitleId, file),
    onSuccess: ({ result }) => applyResult(result),
  })

  const deleteBanner = useTitleWrite<undefined, CowatchTitleWrite>(context, {
    kind: 'banner',
    mutationFn: () => deleteCowatchBanner(cowatchTitleId),
    onSuccess: ({ result }) => applyResult(result),
  })

  const publication = useTitleWrite(context, {
    kind: 'publication',
    mutationFn: (published: boolean) =>
      setPublication(cowatchTitleId, published),
    onSuccess: ({ result, unselectableEpisodes }, published) => {
      applyResult(result)
      if (published) {
        setFeedback({
          kind: 'publication',
          tone: 'info',
          text: publishedNotice(unselectableEpisodes),
        })
      }
    },
  })

  const deleteTitle = useTitleWrite(context, {
    kind: 'delete',
    mutationFn: (name: string) =>
      deleteCowatchTitle(cowatchTitleId).then(() => name),
    onSuccess: (name) => leaveToList({ cowatchTitleDeleted: name }),
  })

  return {
    isWriting,
    feedback,
    saveRuntime,
    refreshTmdb: refreshTmdbTitle,
    setEpisodeGroup,
    saveEpisodeNumber,
    addEpisode: addTitleEpisode,
    deleteEpisode: deleteTitleEpisode,
    attachNetflix,
    refreshNetflix: refreshNetflixTitle,
    detachNetflix,
    attachTving,
    refreshTving: refreshTvingTitle,
    detachTving,
    setTvingLink: setTvingLinkWrite,
    clearTvingLink: clearTvingLinkWrite,
    attachCoupangPlay,
    refreshCoupangPlay: refreshCoupangPlayTitle,
    detachCoupangPlay,
    setCoupangPlayLink: setCoupangPlayLinkWrite,
    clearCoupangPlayLink: clearCoupangPlayLinkWrite,
    setLink,
    clearLink,
    saveLinks,
    uploadCover,
    deleteCover,
    uploadBanner,
    deleteBanner,
    publication,
    deleteTitle,
  }
}

export type TitleWrites = ReturnType<typeof useTitleWrites>

/** 삭제 뒤 목록 배너에 싣는 이름. */
export function deletedName(title: CowatchTitle) {
  return titleName(title)
}
