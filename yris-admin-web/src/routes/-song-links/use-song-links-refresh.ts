import { useQueryClient } from '@tanstack/react-query'
import { songLinkListQueryOptions } from '@/api/song-links'

/**
 * 쓰기 성공(또는 화면이 낡은 실패) 뒤 그 작품의 곡 목록을 무효화한다.
 *
 * **낙관적 업데이트를 두지 않는다** — 곡 층은 계약이 거부할 수 있는 즉시 쓰기이고 링크 층은
 * 애초에 즉시 반영이 아니다. 앞질러 그리면 어드민이 「반영됐다」로 읽는다(ARCH §3).
 */
export function useSongLinksRefresh(animeId: string) {
  const queryClient = useQueryClient()

  return () => {
    void queryClient.invalidateQueries({
      queryKey: songLinkListQueryOptions(animeId).queryKey,
    })
  }
}
