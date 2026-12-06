import { useEffect, useRef, useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { tmdbBackdropsQueryOptions } from '@/api/cowatch-titles'
import { AUTO_POSTER_FAILED, AUTO_POSTER_NO_BACKDROP } from './messages'
import type { NoticeText } from './messages'
import {
  POSTER_FRAMES,
  centeredArea,
  exportPoster,
  readPosterSize,
} from '@/components/poster/poster-export'
import { fetchTmdbImage } from '@/components/poster/tmdb-image'
import { titleWriteKey } from './use-title-writes'
import type { TitleWrites } from './use-title-writes'

/**
 * 기본 포스터 한 번의 끝 — 다 만들었다 · 배경이 없었다 · 어느 단계에서 실패했다 · 화면을 떠나 이어서
 * 하지 않았다.
 */
interface AutoPosterOutcome {
  cowatchTitleId: number
  result: 'done' | 'no-backdrop' | 'failed' | 'stopped'
}

export interface AutoPosterNotice extends NoticeText {
  tone: 'info' | 'error'
}

interface UseAutoPosterOptions {
  /** 작품 추가가 넘긴 기본 포스터 표시(`HistoryState.cowatchAutoPoster`)가 지금 주소에 있다. */
  requested: boolean
  /** 그 표시를 기록에서 지운다 — 새로고침·뒤로 가기로 다시 만들지 않게. */
  clearRequest: () => void
}

/**
 * 기본 포스터(SPEC-FDH-230-web §3.5, SD-34) — 작품 추가 직후 작품 화면이 TMDB 배경 첫 장으로 목록
 * 포스터(16:9)와 메인 배너(5:2)를 가운데 잘라 한 번 올린다. 자르기 창은 띄우지 않는다.
 *
 * 1. 표시를 읽고 지운다 — 표시 없이 들어온 작품 화면(새로고침·목록·단계 이동)은 만들지 않는다.
 * 2. #27 — 배경이 없으면 멈추고 「배경 없음」 안내.
 * 3. 첫 장 원본을 받아 크기를 읽는다.
 * 4. 목록 칸: 가운데 16:9 → WebP → #18. 이어 배너 칸: 가운데 5:2 → WebP → #25.
 *
 * 쓰기는 파일 올리기와 같은 쓰기 훅(`writes.uploadCover`·`uploadBanner`)이고, 처음부터 끝까지 작품 쓰기
 * 키(`['cowatch-title-write', id]`)를 잡아 그동안 이 작품의 쓰기 버튼이 꺼진다. 어느 단계든 실패하면
 * 거기서 멈추고 안내를 한 번 보인다 — 이미 올린 칸과 작품은 그대로다. 화면을 떠나거나 다른 작품으로
 * 옮기면 이어서 하지 않는다(진행 중인 올리기는 서버가 끝까지 처리한다).
 */
export function useAutoPoster(
  cowatchTitleId: number,
  writes: TitleWrites,
  { requested, clearRequest }: UseAutoPosterOptions,
) {
  const queryClient = useQueryClient()
  /** 이미 만들기를 시작한 작품 — 한 작품에 한 번뿐이다. */
  const started = useRef(new Set<number>())
  /** 화면에 붙어 있고 지금 그 작품을 보고 있는가 — 단계 사이마다 본다. */
  const isMounted = useRef(false)
  const currentId = useRef(cowatchTitleId)
  /** 한 번이 도는 중이다 — 그 안의 올리기를 다른 쓰기와 가를 때 쓴다(`isActive`). */
  const isActive = useRef(false)
  /** 마지막으로 끝난 한 번 — 안내를 거두면 비운다. */
  const [outcome, setOutcome] = useState<AutoPosterOutcome | null>(null)

  useEffect(() => {
    currentId.current = cowatchTitleId
  }, [cowatchTitleId])

  useEffect(() => {
    isMounted.current = true
    return () => {
      isMounted.current = false
    }
  }, [])

  const run = useMutation({
    mutationKey: titleWriteKey(cowatchTitleId),
    mutationFn: async (id: number): Promise<AutoPosterOutcome> => {
      const isCurrent = () => isMounted.current && currentId.current === id
      const stopped: AutoPosterOutcome = {
        cowatchTitleId: id,
        result: 'stopped',
      }
      isActive.current = true
      try {
        const { backdrops } = await queryClient.fetchQuery(
          tmdbBackdropsQueryOptions(id),
        )
        if (!isCurrent()) return stopped
        const first = backdrops.at(0)
        if (first === undefined) {
          return { cowatchTitleId: id, result: 'no-backdrop' }
        }
        const source = await fetchTmdbImage(first)
        const size = await readPosterSize(source)
        for (const kind of ['cover', 'banner'] as const) {
          const area = centeredArea(size, POSTER_FRAMES[kind].aspect)
          const poster = await exportPoster(source, area, kind)
          // 올리기 함수는 지금 작품 번호로 보낸다 — 다른 작품으로 옮겼으면 여기서 멈춘다.
          if (!isCurrent()) return stopped
          const upload =
            kind === 'cover' ? writes.uploadCover : writes.uploadBanner
          await upload.mutateAsync(poster)
        }
        return { cowatchTitleId: id, result: 'done' }
      } catch {
        return isCurrent() ? { cowatchTitleId: id, result: 'failed' } : stopped
      } finally {
        isActive.current = false
      }
    },
    onSuccess: setOutcome,
  })
  const { mutate } = run

  useEffect(() => {
    if (!requested || started.current.has(cowatchTitleId)) return
    started.current.add(cowatchTitleId)
    clearRequest()
    mutate(cowatchTitleId)
  }, [requested, cowatchTitleId, clearRequest, mutate])

  const isRunning = run.isPending && run.variables === cowatchTitleId
  const result =
    outcome?.cowatchTitleId === cowatchTitleId ? outcome.result : null
  const notice: AutoPosterNotice | null =
    result === 'failed'
      ? { tone: 'error', ...AUTO_POSTER_FAILED }
      : result === 'no-backdrop'
        ? { tone: 'info', ...AUTO_POSTER_NO_BACKDROP }
        : null

  return {
    isRunning,
    notice,
    /**
     * 지금 시작되는 쓰기가 기본 포스터의 올리기인가 — 작품 화면은 그 올리기로 ② 미리 모은 결과를
     * 치우지 않는다(막 추가한 작품은 ②에서 짝 하나를 자동으로 미리 모으는 중일 수 있다).
     */
    isActive: () => isActive.current,
    /** 안내를 거둔다 — 어드민이 다른 쓰기나 포스터 고르기를 시작했다. 진행 중인 한 번은 그대로다. */
    dismiss: () => setOutcome(null),
  }
}

export type AutoPoster = ReturnType<typeof useAutoPoster>
