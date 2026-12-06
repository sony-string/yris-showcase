import { useCallback } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { pickLobbySearch } from '@/routes/-cowatch-lobby-search'

/** 비회원이 로그인 뒤 돌아올 만들기 모달 주소. */
export const CREATE_MODAL_PATH = '/cowatch?create=1'

/**
 * 로비의 「방 만들기」 — 누구나 지금 로비 조건을 둔 채 만들기 모달 주소로 간다(뒤로 가기로 닫힌다). 로그인은
 * 모달 안 「방 만들기」를 누를 때 묻는다(`useCreateRoomFlow`).
 */
export function useOpenCreateModal(): () => void {
  const navigate = useNavigate()

  return useCallback(() => {
    void navigate({
      to: '/cowatch',
      search: (prev) => ({ ...pickLobbySearch(prev), create: 1 as const }),
      state: { cowatchFromLobby: true },
      resetScroll: false,
    })
  }, [navigate])
}
