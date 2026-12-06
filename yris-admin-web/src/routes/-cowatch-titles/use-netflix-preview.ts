import { useRef } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  cowatchTitleQueryOptions,
  previewNetflixTitle,
} from '@/api/cowatch-titles'
import { requireNetflixId } from '@/lib/netflix-input'
import type { FoundBy } from '@/schemas/cowatch-titles'
import { assertCollectedKind, kindAwareCollectFailure } from './display'
import type { NetflixExtension } from './use-netflix-extension'

/**
 * ② 미리 모으기 — 작품 화면(라우트)이 들고 있어 단계를 옮겨도 결과가 남는다(§5 지역 상태).
 *
 * 입력을 읽고 → 어드민 확장이 그 작품을 모으고 → 그 결과(`collected`)를 서버에 올려 끼웠을 때의
 * 개수를 받는다. 저장하지 않는다. 그래서 작품 쓰기 키 밖에 두고 무효화도 하지 않는다. 모은 `collected`는
 * 결과와 함께 들고 있다가 「빈 회차에 끼우기」가 그대로 올린다(LD-3).
 *
 * 못 읽는 입력과 확장 실패는 서버에 아무것도 보내지 않는다. 찾은 방법은 요청과 함께 기억한다 — 짝의
 * 「불러오기」·자동 미리 모으기면 `WIKIDATA`, 주소칸이면 번호가 짝과 같아도 `MANUAL`이다(§3.5, SC-5).
 *
 * 모은 결과의 모양이 작품 종류와 다르면(TV 작품에 영화, 영화 작품에 시리즈) 올리지 않는다. 영화
 * 작품에서 옛 확장이 영화를 거부하면 새 버전으로 다시 로드하라고 한다(SD-32·ARCH LD-14).
 */
export function useNetflixPreview(
  cowatchTitleId: number,
  extension: NetflixExtension,
) {
  /** 짝 하나의 자동 미리 모으기는 화면에 들어와 한 번뿐이다 — ①↔② 이동으로 다시 나가지 않는다. */
  const autoPreviewed = useRef(false)
  const queryClient = useQueryClient()
  const mutation = useMutation({
    mutationFn: async ({ input }: { input: string; foundBy: FoundBy }) => {
      const netflixTitleId = requireNetflixId(input)
      // 작품 종류는 바뀌지 않는 칸이다 — 작품 화면이 이미 받아 둔 조회에서 읽는다. 없으면 TV로 본다.
      const title = queryClient.getQueryData(
        cowatchTitleQueryOptions(cowatchTitleId).queryKey,
      ) ?? { kind: 'TV' }
      const collected = await extension
        .collect(netflixTitleId, 'preview')
        .catch((error: unknown) => {
          throw kindAwareCollectFailure(title, error)
        })
      assertCollectedKind(title, collected)
      const preview = await previewNetflixTitle(cowatchTitleId, {
        collected,
        extensionVersion: extension.requireVersion(),
      })
      return { preview, collected }
    },
  })
  /**
   * 미리 모으기를 치운다. 모으는 중이면 그 확장 작업도 끊는다 — 쓰기 키 밖이라 그동안 다른 쓰기가
   * 시작될 수 있고, 치운 뒤 「불러오기」가 다시 켜진다.
   */
  function reset() {
    extension.cancelCollect('preview')
    mutation.reset()
  }

  /** 짝이 하나뿐이면 한 번만 미리 모은다. 이미 했으면 아무것도 하지 않는다. */
  function autoPreviewOnce(netflixTitleId: number) {
    if (autoPreviewed.current) return
    autoPreviewed.current = true
    mutation.mutate({
      input: String(netflixTitleId),
      foundBy: 'WIKIDATA',
    })
  }

  return { mutation, reset, autoPreviewOnce }
}

export type NetflixPreviewState = ReturnType<typeof useNetflixPreview>
