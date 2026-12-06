/** 좁은 화면 — 같이보기 로비의 모바일 안내(`md:hidden`, 768px 미만)와 같은 경계다. */
export const LANDING_NARROW_QUERY = '(max-width: 767.98px)'

/** 마우스 없이 터치로만 쓰는 기기 — 폭이 넓어도 크롬 확장을 설치할 수 없는 태블릿을 잡는다. */
export const LANDING_TOUCH_QUERY = '(hover: none) and (pointer: coarse)'

/** 랜딩이 그리는 구성 — 좁은 화면이거나 터치 전용 기기면 모바일이다. */
export type LandingLayout = 'pc' | 'mobile'

/**
 * 지금 랜딩이 그릴 구성 — 방문 분석이 이벤트를 보내는 순간에 읽는다. 화면은 같은 두 질의를 구독하는 `useLandingMobile`이
 * 정하므로 둘의 판정이 같다.
 */
export function landingLayout(): LandingLayout {
  const matches = (query: string) =>
    typeof window.matchMedia === 'function' && window.matchMedia(query).matches
  return matches(LANDING_NARROW_QUERY) || matches(LANDING_TOUCH_QUERY)
    ? 'mobile'
    : 'pc'
}
