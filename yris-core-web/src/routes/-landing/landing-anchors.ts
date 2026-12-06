/**
 * 랜딩(/landing) 섹션의 앵커 id — 화면에 놓이는 순서 그대로다.
 *
 * 섹션 루트(`LandingSection`의 `id`)가 이 값을 쓰고, 다른 곳에서 `#guide`처럼 바로 이동한다.
 * 섹션 소유 컴포넌트가 제각기 id를 짓지 않도록 여기 한 곳에 묶는다.
 *
 * 순서(2026-10-15 재구성): 표지 → 01 가이드 챕터 → 02 같이보기 챕터 → 마무리.
 * 작품 포스터는 마무리 두 갈래 안에 있다(따로 앵커를 두지 않는다).
 * 모바일 구성(`use-landing-mobile.ts`)은 같은 id를 쓰되 같이보기(`cowatch`)가 마무리 뒤 맨 끝 카드이고, 표지의
 * 같이보기 띠가 `#cowatch`로 내려간다.
 */
export const LANDING_ANCHORS = ['hero', 'guide', 'cowatch', 'closing'] as const

export type LandingAnchor = (typeof LANDING_ANCHORS)[number]

/**
 * 챕터 안에서 섹션을 더 나눌 때의 id — `guide-ai`·`cowatch-sync`처럼 챕터 앵커 뒤에 붙인다.
 * 이 목록을 고치지 않고 챕터 소유자가 정한다(페이지 골격 테스트는 위 목록의 순서만 본다).
 */
export type LandingSubAnchor = `${LandingAnchor}-${string}`

/** 기능 챕터 — 01 가이드(밝은 읽는 화면) · 02 같이보기(어두운 극장 화면). 챕터 id가 곧 앵커다. */
export type LandingChapter = Extract<LandingAnchor, 'guide' | 'cowatch'>
