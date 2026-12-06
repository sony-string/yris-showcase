import { useEffect } from 'react'
import { useRouterState, useSearch } from '@tanstack/react-router'
import { useDismissedOnce } from '@/hooks/use-dismissed-once'
import { STORAGE_KEYS } from '@/lib/storage'

/**
 * 편성표 안내 말풍선(core-web #180) — 같이보기 로비의 「편성표」 버튼을 강조하고 그 아래에 안내를 띄운다.
 *
 * 대상은 이 브라우저에서 안내를 닫은 적이 없는 모두다(회원·비회원, PC·휴대폰 — `yris.scheduleCoachmark`가 없음).
 * 닫기 전까지는 로비에 올 때마다 뜬다. 닫는 길은 셋뿐이다 — 닫기 버튼, Esc, 편성표 열기(「편성표」 버튼 · 방송 띠의
 * 「편성 n개 더 보기」 · `schedule=1` 주소 어느 길이든). 바깥을 누르거나 시간이 지나도 닫히지 않는다.
 *
 * 로비 위에 모달(편성표·방 만들기·방 주소)이 떠 있는 동안은 숨기만 한다 — 닫은 것으로 치지 않는다(편성표는 여는
 * 순간 닫힌다).
 */
export function useScheduleCoachmark(): {
  isShown: boolean
  dismiss: () => void
} {
  const { schedule, create } = useSearch({ from: '/cowatch' })
  const isLobbyOnly = useRouterState({
    select: (state) => state.location.pathname === '/cowatch',
  })
  // 편성표가 열리면(어느 길로든) 닫은 것으로 친다.
  const { isDone, dismiss } = useDismissedOnce(
    STORAGE_KEYS.scheduleCoachmark,
    schedule === 1,
  )
  const isShown = !isDone && isLobbyOnly && schedule !== 1 && create !== 1

  // 초점이 어디에 있든 Esc로 닫는다 — 다른 부품(선택 목록 등)이 먼저 처리한 Esc는 넘긴다.
  useEffect(() => {
    if (!isShown) return
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape' && !event.defaultPrevented) dismiss()
    }
    document.addEventListener('keydown', handleKeyDown)
    return () => document.removeEventListener('keydown', handleKeyDown)
  }, [isShown, dismiss])

  return { isShown, dismiss }
}
