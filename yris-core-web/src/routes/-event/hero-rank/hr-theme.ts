import type { CSSProperties } from 'react'

/**
 * 「히어로 협회 등급 판정」의 색·글꼴 — 이 페이지만 쓴다. 만화 효과선 느낌의 노랑·빨강·먹 세 색이다.
 *
 * 사이트 색 토큰에 얹지 않고 페이지 맨 바깥 요소의 CSS 변수로만 단다 — 다른 화면에 새지 않고, 이벤트를 내릴 때
 * 이 파일과 함께 걷히게(학생회·쿠루미와 같은 방식). 글꼴은 `index.html`이 받는 Gothic A1이다.
 */
export const HERO_RANK_THEME = {
  '--hr-yellow': '#ffd23f',
  '--hr-red': '#e63946',
  '--hr-sky': '#2f6fed',
  '--hr-ink': '#1d1d1f',
  '--hr-ink-soft': '#5c5c66',
  '--hr-paper': '#fffaf0',
  '--hr-card': '#ffffff',
  '--hr-font':
    "'Gothic A1', 'Apple SD Gothic Neo', 'Malgun Gothic', 'Noto Sans KR', sans-serif",
} as CSSProperties

export const FONT = 'font-(family-name:--hr-font)'

/**
 * 페이지 바탕 — 종이색 위에 만화 망점(작은 먹 점)을 깔고, 위쪽에 노란 집중선을 퍼뜨린다. 그림은 CSS로만 그린다.
 */
export const PAGE_BACKGROUND = {
  backgroundColor: 'var(--hr-paper)',
  backgroundImage: [
    // 집중선이 아래쪽에서 뚝 끊기지 않게 종이색으로 흐리는 막을 맨 위에 덮는다.
    'linear-gradient(to bottom, transparent 35%, var(--hr-paper) 100%)',
    'radial-gradient(circle at 50% -10%, rgba(255, 210, 63, 0.55), transparent 55%)',
    'repeating-conic-gradient(from 0deg at 50% -10%, rgba(255, 210, 63, 0.28) 0deg 5deg, transparent 5deg 12deg)',
    'radial-gradient(rgba(29, 29, 31, 0.09) 1.2px, transparent 1.6px)',
  ].join(', '),
  backgroundSize: '100% 760px, 100% 760px, 100% 760px, 14px 14px',
  backgroundRepeat: 'no-repeat, no-repeat, no-repeat, repeat',
} as const

/** 카드 안 망점 — 시험 화면처럼 흰 카드 위에 옅게 깐다. */
export const DOTS = {
  backgroundImage:
    'radial-gradient(rgba(29, 29, 31, 0.07) 1px, transparent 1.4px)',
  backgroundSize: '10px 10px',
} as const

export const FOCUS_RING =
  'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-(--hr-sky)'

/** 큰 버튼 — 먹 테두리와 번지지 않는 먹 그림자, 누르면 그림자 속으로 내려앉는다. */
const BUTTON_BASE = `inline-flex h-14 w-full items-center justify-center gap-2 rounded-full border-[3px] border-(--hr-ink) px-6 text-lg font-black shadow-[4px_4px_0_var(--hr-ink)] transition-transform duration-100 active:translate-x-0.5 active:translate-y-0.5 active:shadow-[2px_2px_0_var(--hr-ink)] motion-reduce:transition-none ${FOCUS_RING}`

export const BUTTON_PRIMARY = `${BUTTON_BASE} bg-(--hr-red) text-white`
export const BUTTON_SECONDARY = `${BUTTON_BASE} bg-(--hr-card) text-(--hr-ink)`

/** 흰 카드 — 먹 테두리와 먹 그림자. */
export const CARD =
  'rounded-3xl border-[3px] border-(--hr-ink) bg-(--hr-card) shadow-[6px_6px_0_var(--hr-ink)]'

/** 작은 알약 꼬리표 — 시험 순서·등급 같은 것. */
export const CHIP =
  'inline-flex items-center rounded-full border-2 border-(--hr-ink) bg-(--hr-yellow) px-3 py-1 text-xs font-black text-(--hr-ink)'
