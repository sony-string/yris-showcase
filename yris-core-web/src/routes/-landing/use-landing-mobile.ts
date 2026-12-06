import { useMediaQuery } from '@astryxdesign/core/hooks'
import { LANDING_NARROW_QUERY, LANDING_TOUCH_QUERY } from '@/lib/landing-layout'

/**
 * 랜딩을 모바일 구성으로 그릴 기기인가 — 좁은 화면이거나 터치 전용 기기면 참이다.
 *
 * 같이보기의 영상 싱크는 PC 크롬 확장이 있어야 해서 모바일에서는 채팅만 할 수 있다. 그래서 모바일 랜딩은
 * 가이드만 앞세우고 같이보기는 맨 끝 카드로 둔다(`landing.tsx`). 첫 렌더부터 맞는 값이 나오고(`useSyncExternalStore`)
 * 창 크기가 경계를 넘으면 다시 그린다.
 *
 * 방문 분석이 랜딩 이벤트에 싣는 `layout`도 같은 두 질의로 정한다(`@/lib/landing-layout`).
 *
 * jsdom의 `matchMedia` 스텁은 언제나 `false`라 테스트는 PC 구성을 탄다(`src/test/setup.ts`).
 */
export function useLandingMobile(): boolean {
  const isNarrow = useMediaQuery(LANDING_NARROW_QUERY)
  const isTouchOnly = useMediaQuery(LANDING_TOUCH_QUERY)
  return isNarrow || isTouchOnly
}
