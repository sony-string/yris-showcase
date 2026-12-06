import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { previewTvingTitles } from '@/api/cowatch-titles'
import type { TvingTitleInput } from '@/api/cowatch-titles'
import type { TvingPreview } from '@/schemas/cowatch-titles'
import type { TvingCollectedTitle } from '@/schemas/netflix-extension'
import type { NetflixExtension } from './use-netflix-extension'

/**
 * ② TVING 탭의 검색·묶음·미리보기 — 작품 화면 **라우트가** 들고 있어 탭·단계를 옮겨도 남는다
 * (SPEC-FDH-409-admin §3.11·§5.8).
 *
 * 상태: `idle` → `collecting`(n/m) → `previewing` → `ready`(모은 결과·응답 보관) → `attaching` → `idle`.
 * 실패면 `error`. 작품·판·시작을 바꾸면 `idle`로 돌아간다. 미리보기는 쓰기가 없고, 「붙이기」는
 * 미리보기에 쓴 모은 결과(`inputs`)를 그대로 올린다 — 확장을 다시 부르지 않는다(W8).
 */

export type TvingVersion = 'SUB' | 'DUB'

export type TvingPreviewPhase =
  'idle' | 'collecting' | 'previewing' | 'ready' | 'attaching' | 'error'

/** 고른 작품 하나 — 고른 순서가 배열 순서다(W3). */
export interface TvingSelection {
  tvingTitleId: string
  startCowatchEpisodeId: number | null
}

export interface TvingPreviewResult {
  response: TvingPreview
  /** 미리보기에 쓴 본문 — 「붙이기」가 그대로 올린다. */
  inputs: TvingTitleInput[]
}

export function useTvingPreview(
  cowatchTitleId: number,
  extension: NetflixExtension,
) {
  /** 「작품 더 찾기」를 눌렀거나 붙은 작품이 없을 때 검색칸을 보인다. */
  const [isFinding, setIsFinding] = useState(false)
  const search = useMutation({
    mutationFn: (keyword: string) => extension.tvingSearch(keyword),
  })
  const bundle = useMutation({
    mutationFn: (tvingTitleId: string) => extension.tvingBundle(tvingTitleId),
  })
  /** 체크한 작품 코드 — 체크한 순서(해제하면 번호를 당긴다). */
  const [checked, setChecked] = useState<string[]>([])
  /** 어드민이 고친 시작 회차. 없으면 기본값(첫 작품은 빈 맨 앞, 둘째부터 「앞 작품 다음」). */
  const [starts, setStarts] = useState<Record<string, number | null>>({})
  const [version, setVersionValue] = useState<TvingVersion | null>(null)
  /** 모은 작품 수 / 고른 작품 수. 모으기 전이면 null. */
  const [progress, setProgress] = useState<{
    done: number
    total: number
  } | null>(null)

  const preview = useMutation({
    mutationFn: async ({
      selections,
      version: chosen,
    }: {
      selections: TvingSelection[]
      version: TvingVersion
    }): Promise<TvingPreviewResult> => {
      setProgress({ done: 0, total: selections.length })
      const collected: TvingCollectedTitle[] = []
      // 고른 순서대로 하나씩 모은다 — 앞 작품 결과가 뒤 작품의 시작을 정한다(§5.2).
      for (const [index, selection] of selections.entries()) {
        collected.push(
          await extension.tvingCollect(selection.tvingTitleId, 'tving-preview'),
        )
        setProgress({ done: index + 1, total: selections.length })
      }
      const inputs: TvingTitleInput[] = selections.map((selection, index) => ({
        collected: collected[index],
        version: chosen,
        startCowatchEpisodeId: selection.startCowatchEpisodeId,
      }))
      const response = await previewTvingTitles(cowatchTitleId, {
        titles: inputs,
        extensionVersion: extension.requireVersion(),
      })
      return { response, inputs }
    },
  })

  /** 미리보기를 치운다 — 모으는 중이면 그 확장 작업도 끊는다(그만두기·고른 것 바꾸기). */
  function reset() {
    extension.cancelCollect('tving-preview')
    preview.reset()
    setProgress(null)
  }

  function runSearch(keyword: string) {
    const trimmed = keyword.trim()
    if (trimmed === '') return
    reset()
    bundle.reset()
    setChecked([])
    setStarts({})
    search.mutate(trimmed)
  }

  /** 검색 결과 하나를 고른다 — 그 작품의 묶음을 받는다. */
  function pick(tvingTitleId: string) {
    reset()
    setChecked([])
    setStarts({})
    bundle.mutate(tvingTitleId)
  }

  function toggle(tvingTitleId: string) {
    reset()
    setChecked((previous) =>
      previous.includes(tvingTitleId)
        ? previous.filter((id) => id !== tvingTitleId)
        : [...previous, tvingTitleId],
    )
  }

  function setStart(tvingTitleId: string, value: number | null) {
    reset()
    setStarts((previous) => ({ ...previous, [tvingTitleId]: value }))
  }

  function setVersion(next: TvingVersion) {
    reset()
    setVersionValue(next)
  }

  function startFinding() {
    setIsFinding(true)
  }

  /** 붙이기가 성공했다 — 고른 것·묶음·미리보기를 비우고 붙은 작품 줄로 돌아간다. */
  function finish() {
    reset()
    search.reset()
    bundle.reset()
    setChecked([])
    setStarts({})
    setIsFinding(false)
  }

  return {
    isFinding,
    startFinding,
    search,
    runSearch,
    bundle,
    pick,
    checked,
    toggle,
    starts,
    setStart,
    version,
    setVersion,
    progress,
    preview,
    reset,
    finish,
  }
}

export type TvingPreviewState = ReturnType<typeof useTvingPreview>

/** 미리보기 상태(§5.8) — `attaching`은 쓰기 훅의 붙이기가 진행 중일 때다. */
export function tvingPreviewPhase(
  state: Pick<TvingPreviewState, 'preview' | 'progress'>,
  isAttaching: boolean,
): TvingPreviewPhase {
  if (isAttaching) return 'attaching'
  const { preview, progress } = state
  if (preview.isPending) {
    return progress !== null && progress.done < progress.total
      ? 'collecting'
      : 'previewing'
  }
  if (preview.isError) return 'error'
  if (preview.isSuccess) return 'ready'
  return 'idle'
}
