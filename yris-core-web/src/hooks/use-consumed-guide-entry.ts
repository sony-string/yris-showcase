import { useEffect, useRef } from 'react'
import { useNavigate, useRouter, useRouterState } from '@tanstack/react-router'
import { readGuideEntry, type GuideEntry } from '@/lib/guide-entry'

/** 방문자가 골라 다른 회차로 옮긴 진입 — 회차 페이저 · 회차 목록 창. 새 회차는 맨 위에서 시작한다. */
const EPISODE_MOVE_ENTRIES: ReadonlySet<GuideEntry> = new Set([
  'pager_prev',
  'pager_next',
  'picker_list',
  'picker_finder',
])

/**
 * 가이드에 들어온 방법(`guideEntry`)을 같은 주소의 기록에서 지운다 — 가이드 화면과 오류 화면이
 * 그려지면 부른다. 두 화면은 요청이 끝난 뒤에만 그려지므로 지우는 시점은 늘 요청 뒤다.
 *
 * 지우지 않으면 새로고침·뒤로/앞으로가 같은 기록 항목을 다시 열 때 값이 다시 실린다. 교체 이동이라
 * 기록이 늘지 않고, 스크롤과 다른 상태 값(신고 맥락 등)은 그대로 둔다.
 *
 * 페이저·회차 목록으로 다른 회차에 왔으면 지운 뒤 맨 위로 부드럽게 올린다(움직임 줄이기면 바로). 가이드 화면은
 * 회차가 바뀌어도 그대로 있어, 라우터의 맨 위로 보내기가 이 교체 이동(`resetScroll: false`)에 덮여 스크롤
 * 깊이가 남기 때문이다. 교체 이동이 그려지고 라우터의 스크롤 복원이 끝난 뒤에 올려야 복원이 되돌리지 않는다.
 */
export function useConsumedGuideEntry(): void {
  const navigate = useNavigate()
  const router = useRouter()
  // 이동이 끝나 이 화면이 새 주소를 그린 뒤에만 지운다. 다른 회차로 가는 중(옛 화면이 아직 떠 있다)에
  // 지우면 그 이동을 새 이동이 덮어 들어온 방법을 싣기 전에 사라진다.
  const entry = useRouterState({
    select: (state) =>
      state.isLoading ? undefined : readGuideEntry(state.location.state),
  })

  // 걸어 둔 렌더 알림 구독 — 진입 경로가 지워지며 다시 그려져도 끊지 않고, 알림을 받거나 화면이 사라질 때 끊는다.
  const unsubscribeRef = useRef<(() => void) | null>(null)

  useEffect(() => () => unsubscribeRef.current?.(), [])

  useEffect(() => {
    if (entry === undefined) return
    unsubscribeRef.current?.()
    unsubscribeRef.current = null
    if (EPISODE_MOVE_ENTRIES.has(entry)) {
      // 진입 경로가 지워진 주소가 그려진 때 — 앞선 이동(진입 경로가 실린 주소)의 렌더 알림은 건너뛴다.
      const unsubscribe = router.subscribe('onRendered', ({ toLocation }) => {
        if (readGuideEntry(toLocation.state) !== undefined) return
        unsubscribe()
        unsubscribeRef.current = null
        const isReduced = window.matchMedia(
          '(prefers-reduced-motion: reduce)',
        ).matches
        window.scrollTo({ top: 0, behavior: isReduced ? 'instant' : 'smooth' })
      })
      unsubscribeRef.current = unsubscribe
    }
    void navigate({
      to: '.',
      search: (prev) => prev,
      state: (prev) => ({ ...prev, guideEntry: undefined }),
      replace: true,
      resetScroll: false,
    })
  }, [entry, navigate, router])
}
