/**
 * 랜딩(/landing) 본문 틀 — 섹션마다 바탕은 창 끝까지 칠하고 본문 폭은 셸과 같게(최대 1440 · 좌우 16/48) 다시 세운다.
 *
 * `LandingSection`과 틀을 직접 세우는 히어로가 같은 값을 쓴다. Tailwind가 찾을 수 있게 통째로 적는다.
 */
export const LANDING_CONTAINER = 'mx-auto w-full max-w-360 px-4 lg:px-12'

/** 글·조작이 놓이는 바탕 — 셸 면(`default`) · 어두운 화면 목업 면(`screen`). 바탕마다 글자색이 갈린다. */
export type LandingSurface = 'default' | 'screen'

/**
 * 오른쪽 블리드 — 본문 열 안의 요소를 창 오른쪽 끝까지 늘린다(회차 띠·히어로 장면).
 *
 * 좁은 화면은 본문 여백(16)만큼, 넓은 화면은 본문 여백(48)에 본문 최대 폭(90rem) 밖 여백까지 더한다.
 * 창 폭(`100vw`)에 세로 스크롤바가 들어가는 환경이 있어, 쓰는 섹션은 `overflow-x-clip`으로 넘침을 자른다.
 */
export const LANDING_BLEED_RIGHT =
  '-mr-4 lg:-mr-[calc(max(0px,(100vw_-_90rem)/2)_+_3rem)]'

/**
 * 서리 — 아직 안 본 회차를 덮는 면. 회색 면 위에 가는 빗금이고, 그림이 비치지 않게 불투명하다.
 * 회차 띠의 칸과 표지 가이드 문의 잠긴 칸이 같이 쓴다.
 */
export const LANDING_FROST =
  'bg-body bg-[repeating-linear-gradient(135deg,color-mix(in_oklab,var(--color-border-emphasized)_45%,transparent)_0_1px,transparent_1px_7px)]'
