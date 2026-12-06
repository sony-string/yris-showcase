import { useCallback } from 'react'
import { useNavigate, useRouterState } from '@tanstack/react-router'
import { ensureBootSession } from '@/lib/boot-session'
import { saveLoginReturn } from '@/lib/login-return'
import { pickLobbySearch } from '@/routes/-cowatch-lobby-search'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useAuthStore } from '@/stores/auth-store'

/** 비회원이 로그인 뒤 돌아올 편성표 모달 주소. */
export const SCHEDULE_MODAL_PATH = '/cowatch?schedule=1'

/**
 * 로비의 「편성표」 — 지금 로비 조건을 둔 채 편성표 모달 주소로 간다(뒤로 가기로 닫힌다). 보기는 비회원도
 * 되므로 로그인 확인 없이 연다.
 */
export function useOpenScheduleModal(): () => void {
  const navigate = useNavigate()

  return useCallback(() => {
    void navigate({
      to: '/cowatch',
      search: (prev) => ({ ...pickLobbySearch(prev), schedule: 1 as const }),
      state: { cowatchFromLobby: true },
      resetScroll: false,
    })
  }, [navigate])
}

/**
 * 편성하기 로그인 창 — 편성표 맥락 문구(「로그인하고 편성해 보세요」)로 열고, 로그인 뒤 편성표로 돌아오게
 * 복귀 기록을 남긴다. 방문 분석의 진입점은 전처럼 같이보기로 센다.
 */
export function promptScheduleLogin(): void {
  saveLoginReturn(SCHEDULE_MODAL_PATH)
  useAuthModalStore
    .getState()
    .open({ context: 'cowatchSchedule', entry: 'cowatch' })
}

/**
 * 편성하기 전 회원 확인 — 세션이 미확정이면 기다리고, 비회원이면 로그인 창을 열어 로그인 뒤 편성표로
 * 돌아오게 한다. 회원이면 참이다.
 */
export async function ensureScheduleMember(): Promise<boolean> {
  if (!useAuthStore.getState().isSessionResolved) {
    await ensureBootSession(true)
  }
  if (useAuthStore.getState().accessToken !== null) return true
  promptScheduleLogin()
  return false
}

/**
 * 편성표의 LIVE·입장 가능 편성 → 그 방 주소 모달. 로비 비번방 카드처럼 로비 조건과 로비에서 열었다는 표시를
 * 싣는다 — 방 모달을 닫으면 뒤로 가기로 편성표가 다시 열린다.
 */
export function useOpenScheduledRoom(): (roomId: string) => void {
  const navigate = useNavigate()
  const search = useRouterState({ select: (state) => state.location.search })

  return useCallback(
    (roomId: string) => {
      void navigate({
        to: '/cowatch/rooms/$roomId',
        params: { roomId },
        search: pickLobbySearch(search),
        state: { cowatchFromLobby: true },
        resetScroll: false,
      })
    },
    [navigate, search],
  )
}
