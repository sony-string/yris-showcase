import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  invalidateAfterEpisodeVisibility,
  setEpisodeVisibility,
} from '@/api/publish'
import type { VisibilityStatus } from '@/schemas/publish'
import { describeFailure } from './messages'

/**
 * 회차 공개 토글 — **두 입구가 한 값을 쓴다**(SD-10).
 *
 * 게시 자리의 「이 회차 가리기」와 공개 축 목록의 줄 클릭이 같은 `PUT`을 부르고 같은 캐시
 * 3벌을 무효화한다. 훅으로 묶는 이유가 그것이다: 무효화 집합이 두 벌이 되면 한쪽 입구로
 * 여닫았을 때만 다른 자리의 표시가 낡는다.
 *
 * 낙관적 갱신을 두지 않는다 — 두 입구가 캐시 3벌을 건드려 손으로 맞출 곳이 셋이 되고,
 * `conventions.md` §6이 `setQueryData`를 예외 수단으로 둔다(§2 공개 13-1항).
 */
export function useEpisodeVisibility(animeId: number) {
  const queryClient = useQueryClient()
  const [failure, setFailure] = useState<string | null>(null)

  const toggle = useMutation({
    mutationFn: ({
      episodeId,
      status,
    }: {
      episodeId: number
      status: VisibilityStatus
    }) => setEpisodeVisibility(animeId, episodeId, status),
    onSuccess: async () => {
      setFailure(null)
      // 공개 축 · 게시 축 · 회차 목록 셋 다 — 재조회 지도 그대로다.
      await invalidateAfterEpisodeVisibility(queryClient, animeId)
    },
    onError: (error: unknown) => setFailure(describeFailure(error)),
  })

  return {
    failure,
    isPending: toggle.isPending,
    /** 진행 중인 회차 — 목록에서 누른 줄만 잠그기 위해 필요하다. */
    pendingEpisodeId: toggle.isPending ? toggle.variables.episodeId : null,
    toggleEpisode: (episodeId: number, status: VisibilityStatus) =>
      toggle.mutate({ episodeId, status }),
  }
}
