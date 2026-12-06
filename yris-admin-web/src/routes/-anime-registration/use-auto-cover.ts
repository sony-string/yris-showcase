import { useEffect, useRef, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import {
  animePresentationQueryOptions,
  tmdbPostersQueryOptions,
  uploadAnimeCover,
} from '@/api/anime'
import {
  POSTER_FRAMES,
  centeredArea,
  exportPoster,
  readPosterSize,
} from '@/components/poster/poster-export'
import { fetchTmdbImage } from '@/components/poster/tmdb-image'

/** 기본 커버 한 번의 끝 — 다 만들었다 · 포스터가 없었다 · 어느 단계에서 실패했다 · 화면을 떠났다. */
type AutoCoverResult = 'done' | 'no-poster' | 'failed' | 'stopped'

export interface AutoCoverNotice {
  tone: 'info' | 'error'
  title: string
  detail: string
}

const NOTICES: Partial<Record<AutoCoverResult, AutoCoverNotice>> = {
  failed: {
    tone: 'error',
    title: 'TMDB 포스터로 기본 커버를 만들지 못했습니다',
    detail: '커버 칸에서 TMDB 포스터나 파일로 넣어 주세요.',
  },
  'no-poster': {
    tone: 'info',
    title: 'TMDB에 고를 포스터가 없어 기본 커버를 만들지 않았습니다',
    detail: '커버 칸에서 파일로 넣어 주세요.',
  },
}

interface UseAutoCoverOptions {
  /** 등록이 넘긴 기본 커버 표시(`HistoryState.animeAutoCover`)가 지금 주소에 있다. */
  requested: boolean
  /** 그 표시를 기록에서 지운다 — 새로고침·뒤로 가기로 다시 만들지 않게. */
  clearRequest: () => void
}

/**
 * 기본 커버(SPEC-FDH-135-form 기본 커버, SD-4) — 등록 직후 편집 화면이 TMDB 포스터 첫 장을 가운데
 * 2:3으로 잘라 WebP로 만들어 한 번 올린다. 자르기 창은 띄우지 않는다. 같이보기 기본 포스터
 * (`-cowatch-titles/use-auto-poster.ts`)와 같은 흐름이다.
 *
 * 1. 표시를 읽고 지운다 — 표시 없이 들어온 편집 화면(새로고침·직접 진입)은 만들지 않는다.
 * 2. 포스터 목록 — 비었으면 멈추고 「포스터 없음」 안내.
 * 3. 첫 장 원본을 받아 크기를 읽고, 가운데 2:3 → WebP → 커버 업로드.
 * 4. 올렸으면 프리필을 다시 받아 커버 칸이 새 커버를 그린다.
 *
 * 어느 단계든 실패하면 거기서 멈추고 안내를 한 번 보인다 — 작품과 등록 설정은 그대로다. 화면을
 * 떠나면 이어서 하지 않는다.
 */
export function useAutoCover(
  animeId: number,
  { requested, clearRequest }: UseAutoCoverOptions,
) {
  const queryClient = useQueryClient()
  /** 이미 만들기를 시작한 작품 — 한 작품에 한 번뿐이다. */
  const started = useRef(new Set<number>())
  const isMounted = useRef(false)
  const [isRunning, setRunning] = useState(false)
  const [result, setResult] = useState<AutoCoverResult | null>(null)

  useEffect(() => {
    isMounted.current = true
    return () => {
      isMounted.current = false
    }
  }, [])

  useEffect(() => {
    if (!requested || started.current.has(animeId)) return
    started.current.add(animeId)
    clearRequest()

    async function run(): Promise<AutoCoverResult> {
      try {
        const { posters } = await queryClient.fetchQuery(
          tmdbPostersQueryOptions(animeId),
        )
        const first = posters.at(0)
        if (first === undefined) return 'no-poster'
        const source = await fetchTmdbImage(first)
        const size = await readPosterSize(source)
        const area = centeredArea(size, POSTER_FRAMES['anime-cover'].aspect)
        const cover = await exportPoster(source, area, 'anime-cover')
        if (!isMounted.current) return 'stopped'
        await uploadAnimeCover(animeId, cover)
        await Promise.all([
          queryClient.invalidateQueries({
            queryKey: ['anime-registration', animeId],
          }),
          // 편집 화면의 현재 커버는 표시 정보에서 그린다.
          queryClient.invalidateQueries({
            queryKey: animePresentationQueryOptions(animeId).queryKey,
          }),
        ])
        return 'done'
      } catch {
        return isMounted.current ? 'failed' : 'stopped'
      }
    }

    setRunning(true)
    setResult(null)
    void run().then((outcome) => {
      if (!isMounted.current) return
      setRunning(false)
      setResult(outcome)
    })
  }, [requested, animeId, clearRequest, queryClient])

  return {
    isRunning,
    notice: result === null ? null : (NOTICES[result] ?? null),
  }
}
