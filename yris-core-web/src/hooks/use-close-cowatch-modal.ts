import { useCallback } from 'react'
import { useNavigate, useRouter, useRouterState } from '@tanstack/react-router'
import { pickLobbySearch } from '@/routes/-cowatch-lobby-search'

/**
 * 로비 위 같이보기 모달 닫기 — 로비에서 열었으면 뒤로 가기(조건·스크롤 그대로), 주소로 직접
 * 들어왔으면 지금 로비 조건을 둔 로비로 교체한다.
 */
export function useCloseCowatchModal(): () => void {
  const router = useRouter()
  const navigate = useNavigate()
  const isFromLobby = useRouterState({
    select: (state) => state.location.state.cowatchFromLobby === true,
  })
  const search = useRouterState({ select: (state) => state.location.search })

  return useCallback(() => {
    if (isFromLobby) {
      router.history.back()
      return
    }
    void navigate({
      to: '/cowatch',
      search: pickLobbySearch(search),
      replace: true,
      resetScroll: false,
    })
  }, [isFromLobby, navigate, router, search])
}
