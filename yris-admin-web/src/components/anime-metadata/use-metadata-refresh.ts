import { useQueryClient } from '@tanstack/react-query'
import {
  animeMetadataSummaryQueryOptions,
  episodeMetadataListQueryOptions,
  sourceMappingListQueryOptions,
} from '@/api/anime-metadata'

/**
 * 쓰기 성공 뒤 그 작품의 조회 3종을 무효화한다.
 *
 * **낙관적 업데이트를 두지 않는다** — 이 화면의 쓰기가 두 저장소에 걸쳐 있어 「성공한 줄 알았는데
 * 한쪽만 됐다」가 가능하기 때문이다. 화면에 뜬 값은 항상 서버가 마지막으로 준 값이어야 갈린 상태가
 * 드러난다(NFR-2).
 *
 * 셋을 함께 무효화하는 것은 한 번의 쓰기가 세 조회에 모두 걸리기 때문이다 — 제목 교정은 잔량과
 * 회차 행을, 확정은 잔량과 소스 매핑 행을 바꾼다.
 */
export function useMetadataRefresh(animeId: string) {
  const queryClient = useQueryClient()

  return () => {
    const keys = [
      animeMetadataSummaryQueryOptions(animeId).queryKey,
      episodeMetadataListQueryOptions(animeId).queryKey,
      sourceMappingListQueryOptions(animeId).queryKey,
    ]
    for (const queryKey of keys) {
      void queryClient.invalidateQueries({ queryKey })
    }
  }
}
