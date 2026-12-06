import { useQueryClient } from '@tanstack/react-query'
import {
  glossaryListQueryOptions,
  manualTermListQueryOptions,
} from '@/api/glossary'

/**
 * 쓰기 성공 뒤 그 작품의 조회 2종을 무효화한다.
 *
 * **낙관적 업데이트를 두지 않는다** — 다섯 조작이 전부 계약이 판정하는 쓰기이고 그중 교정은
 * 즉시 반영조차 아니다. 앞질러 그리면 어드민이 「반영됐다」로 읽는다(ARCH §3).
 *
 * 둘을 함께 무효화하는 것은 한 조작이 두 목록에 걸릴 수 있기 때문이다 — 수기 사전 등재는 다음
 * 잡에서 등재 표기를 바꾸고, 등재 철회는 그 표면을 사전이 다시 다룰지 판단하게 만든다.
 */
export function useGlossaryRefresh(animeId: string) {
  const queryClient = useQueryClient()

  return () => {
    const keys = [
      glossaryListQueryOptions(animeId).queryKey,
      manualTermListQueryOptions(animeId).queryKey,
    ]
    for (const queryKey of keys) {
      void queryClient.invalidateQueries({ queryKey })
    }
  }
}
