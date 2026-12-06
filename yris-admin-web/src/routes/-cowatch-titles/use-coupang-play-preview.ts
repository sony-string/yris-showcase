import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { previewCoupangPlayTitles } from '@/api/cowatch-titles'
import type { CoupangPlayTitleInput } from '@/api/cowatch-titles'
import type { CoupangPlayPreview } from '@/schemas/cowatch-titles'
import type { NetflixExtension } from './use-netflix-extension'

/**
 * ② 쿠팡플레이 탭의 모으기·미리보기 — 작품 화면 **라우트가** 들고 있어 탭·단계를 옮겨도 남는다
 * (TVING `use-tving-preview`와 같은 규칙, cowatch-extension#66 계약서 §5.4).
 *
 * 상태: `idle` → `collecting` → `previewing` → `ready`(모은 결과·응답 보관) → `attaching` → `idle`.
 * 실패면 `error`. 검색·묶음·판이 없다 — 어드민이 작품 주소나 ID를 붙여 넣고 시작 회차를 고른다.
 * 미리보기는 쓰기가 없고, 「붙이기」는 미리보기에 쓴 모은 결과(`inputs`)를 그대로 올린다.
 */

export type CoupangPlayPreviewPhase =
  'idle' | 'collecting' | 'previewing' | 'ready' | 'attaching' | 'error'

/** 고른 작품 하나와 시작 회차. */
export interface CoupangPlaySelection {
  coupangPlayTitleId: string
  startCowatchEpisodeId: number | null
}

export interface CoupangPlayPreviewResult {
  response: CoupangPlayPreview
  /** 미리보기에 쓴 본문 — 「붙이기」가 그대로 올린다. */
  inputs: CoupangPlayTitleInput[]
}

export function useCoupangPlayPreview(
  cowatchTitleId: number,
  extension: NetflixExtension,
) {
  /** 「작품 더 붙이기」를 눌렀거나 붙은 작품이 없을 때 입력칸을 보인다. */
  const [isFinding, setIsFinding] = useState(false)
  /** 모으는 중인가 — 모으기가 끝나면 미리보기를 받는 중이다. */
  const [isCollecting, setIsCollecting] = useState(false)

  const preview = useMutation({
    mutationFn: async (
      selection: CoupangPlaySelection,
    ): Promise<CoupangPlayPreviewResult> => {
      setIsCollecting(true)
      let collected
      try {
        collected = await extension.coupangPlayCollect(
          selection.coupangPlayTitleId,
          'coupang-play-preview',
        )
      } finally {
        setIsCollecting(false)
      }
      const inputs: CoupangPlayTitleInput[] = [
        {
          collected,
          startCowatchEpisodeId: selection.startCowatchEpisodeId,
        },
      ]
      const response = await previewCoupangPlayTitles(cowatchTitleId, {
        titles: inputs,
        extensionVersion: extension.requireVersion(),
      })
      return { response, inputs }
    },
  })

  /** 미리보기를 치운다 — 모으는 중이면 그 확장 작업도 끊는다(그만두기·고른 것 바꾸기). */
  function reset() {
    extension.cancelCollect('coupang-play-preview')
    preview.reset()
    setIsCollecting(false)
  }

  function startFinding() {
    setIsFinding(true)
  }

  /** 붙이기가 성공했다 — 미리보기를 비우고 붙은 작품 줄로 돌아간다. */
  function finish() {
    reset()
    setIsFinding(false)
  }

  return {
    isFinding,
    startFinding,
    isCollecting,
    preview,
    reset,
    finish,
  }
}

export type CoupangPlayPreviewState = ReturnType<typeof useCoupangPlayPreview>

/** 미리보기 상태 — `attaching`은 쓰기 훅의 붙이기가 진행 중일 때다. */
export function coupangPlayPreviewPhase(
  state: Pick<CoupangPlayPreviewState, 'preview' | 'isCollecting'>,
  isAttaching: boolean,
): CoupangPlayPreviewPhase {
  if (isAttaching) return 'attaching'
  const { preview, isCollecting } = state
  if (preview.isPending) return isCollecting ? 'collecting' : 'previewing'
  if (preview.isError) return 'error'
  if (preview.isSuccess) return 'ready'
  return 'idle'
}
