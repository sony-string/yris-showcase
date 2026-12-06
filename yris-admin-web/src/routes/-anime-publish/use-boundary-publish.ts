import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { invalidateAfterBoundaryPublish, publishBoundary } from '@/api/publish'
import type { BoundaryPublishResult } from '@/schemas/publish'
import { describeFailure, isStaleScreenFailure } from './messages'

/**
 * 경계 블록 게시 실행 (FR-9·12).
 *
 * ⚠ **성공·부분 실패를 상태 코드로 가르지 않는다** — 부분 실패도 200이라 `onError`에 오지
 * 않는다(SD-4 · ARCH §5.1). 그래서 이 훅의 `result`는 «200 응답»이고, 가름은 그 안의
 * `failed[]` 길이로 화면이 한다.
 *
 * 실패가 섞여도 재조회한다 — 성공분이 표에 반영돼야 하기 때문이다(§2 블록 19항).
 */
export function useBoundaryPublish(animeId: number) {
  const queryClient = useQueryClient()
  const [result, setResult] = useState<BoundaryPublishResult | null>(null)
  const [failure, setFailure] = useState<string | null>(null)

  const publish = useMutation({
    mutationFn: (boundary: number) => publishBoundary(animeId, boundary),
    onSuccess: async (published) => {
      setFailure(null)
      setResult(published)
      await invalidateAfterBoundaryPublish(queryClient, animeId)
    },
    onError: async (error: unknown) => {
      setResult(null)
      setFailure(describeFailure(error))
      // 문구에 재조회를 적었으면 실제로도 다시 읽는다(§3.5 3항).
      if (isStaleScreenFailure(error)) {
        await invalidateAfterBoundaryPublish(queryClient, animeId)
      }
    },
  })

  return {
    result,
    failure,
    isPending: publish.isPending,
    run: (boundary: number) => publish.mutate(boundary),
  }
}
