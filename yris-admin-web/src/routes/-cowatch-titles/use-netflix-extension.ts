import { useCallback, useEffect, useRef, useState } from 'react'
import { queryOptions, useQueryClient } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import {
  netflixConfigQueryOptions,
  tvingConfigQueryOptions,
} from '@/api/cowatch-titles'
import {
  collectCoupangPlayTitle,
  collectNetflixTitle,
  collectTvingTitle,
  fetchTvingBundle,
  isExtensionDisabled,
  lookupNetflixVideos,
  probeNetflixExtension,
  resolveCoupangPlayVideo,
  resolveNetflixVideo,
  resolveTvingVideo,
  searchTving,
} from '@/lib/netflix-extension'
import type {
  CoupangPlayResolved,
  NetflixVideo,
  TvingBundle,
  TvingResolved,
  TvingSearchItem,
} from '@/lib/netflix-extension'
import type {
  CollectedTitle,
  CoupangPlayCollectedTitle,
  TvingCollectedTitle,
  TvingConfig,
  VideosQuery,
} from '@/schemas/netflix-extension'

/**
 * 작품 화면의 어드민 넷플릭스 확장 — 설치 상태·확장 버전·진행(SPEC-FDH-230-web §3.1·§5).
 *
 * 쓰기 훅처럼 **작품 화면 라우트가** 든다. 단계를 옮겨도 진행 중인 확장 작업은 이어지고, 화면을
 * 떠나면(라우트 언마운트) 포트를 닫아 작업을 버린다 — 그 결과는 서버에 올라가지 않는다(FR-13).
 *
 * 설치 확인(`hello`)은 ②에 처음 들어설 때 한 번과 「다시 확인」 때뿐이다. 작품 화면 진입·①↔② 이동·창
 * 포커스로는 확장에 묻지 않는다(NFR-1). 확장 작업이 `extension-disabled`로 끝나면(관리자가 팝업에서
 * 끔, SD-29) 그 자리에서 꺼짐으로 바꾼다. 다시 켜도 확장은 먼저 알리지 않으므로 「다시 확인」을 기다린다.
 */

/**
 * `unchecked` ②에 아직 안 들어옴 · `checking` 확인 중 · `ready` · `missing` 없음 · `outdated` 업데이트 필요 ·
 * `disabled` 툴바 팝업에서 꺼짐
 */
export type NetflixExtensionStatus =
  'unchecked' | 'checking' | 'ready' | 'missing' | 'outdated' | 'disabled'

/**
 * 진행 표시가 붙는 자리 — 미리 모으기(주소칸 아래)와 다시 수집(버튼 옆), TVING 미리보기(묶음 아래),
 * 쿠팡플레이 미리보기(주소칸 아래). OTT 미리보기는 자리를 따로 둬 서로 끊지 않는다.
 */
export type CollectSlot =
  'preview' | 'refresh' | 'tving-preview' | 'coupang-play-preview'

/** 제목 조회 한 줄 — 확장이 답한 ID마다. 넷플릭스 제목이 없으면 null. */
export interface NetflixVideoTitle {
  netflixVideoId: number
  title: string | null
}

/** 등록 쿼리(LD-4) — admin-api 설정을 받아 확장 요청 모양으로 바꾼다. */
async function videosQueryOf(queryClient: QueryClient): Promise<VideosQuery> {
  const config = await queryClient.ensureQueryData(netflixConfigQueryOptions())
  return { id: config.videosQueryId, version: config.videosQueryVersion }
}

/** TVING 공개 설정(T1, LD-15) — 확장 TVING 작업이 처음 쓸 때 받는다. 규약 스키마로 이미 검사했다. */
function tvingConfigOf(queryClient: QueryClient): Promise<TvingConfig> {
  return queryClient.ensureQueryData(tvingConfigQueryOptions())
}

export function toVideoTitles(
  videos: readonly NetflixVideo[],
): NetflixVideoTitle[] {
  return videos.map((video) => ({
    netflixVideoId: video.videoId,
    title: video.title,
  }))
}

export function netflixVideoTitlesKey(
  cowatchTitleId: number,
  videoIds: readonly number[],
) {
  return ['cowatch-netflix-video-titles', cowatchTitleId, videoIds] as const
}

/**
 * 넷플릭스 제목 — 저장하지 않는 값이라(LD-3) 화면이 확장 `lookup`으로 직접 묻는다. 키에 물을 ID 목록을
 * 둔다(링크가 바뀌면 키도 바뀐다). 신선도 무한·창 포커스·자동 재시도 없음. 켜는 조건(②·붙은 작품
 * 있음·확장 준비됨)은 호출부가 준다. 쓰기 훅은 새 키를 미리 채워 확장에 다시 묻지 않게 한다(§3.2).
 */
export function netflixVideoTitlesQueryOptions(
  cowatchTitleId: number,
  videoIds: readonly number[],
) {
  return queryOptions({
    queryKey: netflixVideoTitlesKey(cowatchTitleId, videoIds),
    queryFn: async ({ signal, client }) =>
      toVideoTitles(
        await lookupNetflixVideos(videoIds, await videosQueryOf(client), {
          signal,
        }),
      ),
    staleTime: Infinity,
    retry: false,
    refetchOnWindowFocus: false,
  })
}

export function useNetflixExtension() {
  const queryClient = useQueryClient()
  const [status, setStatus] = useState<NetflixExtensionStatus>('unchecked')
  const [progress, setProgress] = useState<Record<CollectSlot, number | null>>({
    preview: null,
    refresh: null,
    'tving-preview': null,
    'coupang-play-preview': null,
  })
  /** 확인 때 받은 `hello.version` — 올리기 본문의 `extensionVersion`. */
  const version = useRef<string | null>(null)
  /** 같은 값을 화면에 그린다(정기 갱신 확장 칩 「확장 연결됨 · v{version}」). */
  const [readyVersion, setReadyVersion] = useState<string | null>(null)
  const hasChecked = useRef(false)
  /** 늦게 온 확인 결과가 「다시 확인」의 결과를 덮지 않게 한다. */
  const probeRun = useRef(0)
  /** 이 화면의 확장 작업 전부 — 화면을 떠나면 끊는다. */
  const controller = useRef<AbortController | null>(null)
  /** 자리마다 진행 중인 수집 — 같은 자리에 새 수집이 오거나 자리를 비우면 끊는다. */
  const slotJobs = useRef<Record<CollectSlot, AbortController | null>>({
    preview: null,
    refresh: null,
    'tving-preview': null,
    'coupang-play-preview': null,
  })

  useEffect(
    () => () => {
      controller.current?.abort()
      controller.current = null
    },
    [],
  )

  function signal() {
    controller.current ??= new AbortController()
    return controller.current.signal
  }

  const check = useCallback(() => {
    probeRun.current += 1
    const run = probeRun.current
    setStatus('checking')
    void probeNetflixExtension().then((result) => {
      if (run !== probeRun.current) return
      version.current = result.status === 'ready' ? result.version : null
      setReadyVersion(version.current)
      setStatus(result.status)
    })
  }, [])

  /** ②에 처음 들어설 때 한 번만 확인한다. */
  const ensureChecked = useCallback(() => {
    if (hasChecked.current) return
    hasChecked.current = true
    check()
  }, [check])

  /** 관리자가 팝업에서 확장을 껐다 — 꺼짐 안내를 보이고 넷플릭스 버튼을 끈다(SD-29). */
  const markDisabled = useCallback(() => {
    // 늦게 온 설치 확인 결과가 꺼짐을 덮지 않게 한다.
    probeRun.current += 1
    version.current = null
    setReadyVersion(null)
    setStatus('disabled')
  }, [])

  /** 확장 작업의 실패를 지나 보내며, 꺼짐이면 상태를 바꾼다. */
  async function watchDisabled<T>(job: Promise<T>): Promise<T> {
    try {
      return await job
    } catch (error) {
      if (isExtensionDisabled(error)) markDisabled()
      throw error
    }
  }

  /** 준비된 확장의 버전. 준비 전에 부르면 던진다 — 넷플릭스 버튼은 그동안 꺼져 있다. */
  function requireVersion(): string {
    if (version.current === null) {
      throw new Error('어드민 확장이 준비되지 않았다')
    }
    return version.current
  }

  /**
   * 그 자리의 수집 하나. 자리의 진행 칸은 하나라 그 자리의 앞 수집은 끊는다 — 버린 작업이 진행을 섞거나
   * 결과를 늦게 올리지 않는다.
   */
  async function collect(
    netflixTitleId: number,
    slot: CollectSlot,
  ): Promise<CollectedTitle> {
    cancelCollect(slot)
    const job = new AbortController()
    slotJobs.current[slot] = job
    try {
      const query = await videosQueryOf(queryClient)
      if (slotJobs.current[slot] === job) {
        setProgress((previous) => ({ ...previous, [slot]: 0 }))
      }
      return await watchDisabled(
        collectNetflixTitle(netflixTitleId, query, {
          signal: AbortSignal.any([signal(), job.signal]),
          onProgress: (found) =>
            setProgress((previous) => ({ ...previous, [slot]: found })),
        }),
      )
    } finally {
      if (slotJobs.current[slot] === job) slotJobs.current[slot] = null
    }
  }

  /** 그 자리의 수집을 버린다 — 포트를 닫으므로 그 결과는 서버에 올라가지 않는다. */
  function cancelCollect(slot: CollectSlot) {
    slotJobs.current[slot]?.abort()
    slotJobs.current[slot] = null
  }

  async function lookup(videoIds: readonly number[]): Promise<NetflixVideo[]> {
    return watchDisabled(
      lookupNetflixVideos(videoIds, await videosQueryOf(queryClient), {
        signal: signal(),
      }),
    )
  }

  function resolve(videoId: number): Promise<number> {
    return watchDisabled(resolveNetflixVideo(videoId, { signal: signal() }))
  }

  /* TVING(규약 4, 영화 직접 넣기 포함) — 같은 확장·같은 포트 래퍼. 설정은 admin-api T1 값이다(SPEC-FDH-409-admin §3.9). */

  async function tvingSearch(keyword: string): Promise<TvingSearchItem[]> {
    return watchDisabled(
      searchTving(keyword, await tvingConfigOf(queryClient), {
        signal: signal(),
      }),
    )
  }

  async function tvingBundle(tvingTitleId: string): Promise<TvingBundle> {
    return watchDisabled(
      fetchTvingBundle(tvingTitleId, await tvingConfigOf(queryClient), {
        signal: signal(),
      }),
    )
  }

  /** 그 자리의 TVING 수집 하나 — 넷플릭스 수집과 같은 자리 규칙(앞 수집은 끊는다). */
  async function tvingCollect(
    tvingTitleId: string,
    slot: CollectSlot,
  ): Promise<TvingCollectedTitle> {
    cancelCollect(slot)
    const job = new AbortController()
    slotJobs.current[slot] = job
    try {
      const config = await tvingConfigOf(queryClient)
      return await watchDisabled(
        collectTvingTitle(tvingTitleId, config, {
          signal: AbortSignal.any([signal(), job.signal]),
        }),
      )
    } finally {
      if (slotJobs.current[slot] === job) slotJobs.current[slot] = null
    }
  }

  async function tvingResolve(videoId: string): Promise<TvingResolved> {
    return watchDisabled(
      resolveTvingVideo(videoId, await tvingConfigOf(queryClient), {
        signal: signal(),
      }),
    )
  }

  /* 쿠팡플레이(규약 4) — 같은 확장·같은 포트 래퍼. 키가 없어 설정을 받지 않는다(계약서 §5.1). */

  /** 그 자리의 쿠팡플레이 수집 하나 — 넷플릭스 수집과 같은 자리 규칙(앞 수집은 끊는다). */
  async function coupangPlayCollect(
    coupangPlayTitleId: string,
    slot: CollectSlot,
  ): Promise<CoupangPlayCollectedTitle> {
    cancelCollect(slot)
    const job = new AbortController()
    slotJobs.current[slot] = job
    try {
      return await watchDisabled(
        collectCoupangPlayTitle(coupangPlayTitleId, {
          signal: AbortSignal.any([signal(), job.signal]),
        }),
      )
    } finally {
      if (slotJobs.current[slot] === job) slotJobs.current[slot] = null
    }
  }

  /** 쿠팡플레이 회차 ID의 소속 작품과 길이(직접 넣기). */
  function coupangPlayResolve(videoId: string): Promise<CoupangPlayResolved> {
    return watchDisabled(resolveCoupangPlayVideo(videoId, { signal: signal() }))
  }

  return {
    status,
    isReady: status === 'ready',
    /** 준비된 확장의 버전 — 준비 전이면 null. */
    version: readyVersion,
    /** 자리마다 마지막 `progress.found` — 그 자리의 작업이 시작되면 0부터. */
    progress,
    ensureChecked,
    recheck: check,
    markDisabled,
    requireVersion,
    collect,
    cancelCollect,
    lookup,
    resolve,
    tvingSearch,
    tvingBundle,
    tvingCollect,
    tvingResolve,
    coupangPlayCollect,
    coupangPlayResolve,
  }
}

export type NetflixExtension = ReturnType<typeof useNetflixExtension>
