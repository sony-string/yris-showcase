import type { CSSProperties } from 'react'
import type { HeroineId } from './quiz-data'

/**
 * 학생회 이벤트 A 「학생회실 만화 팝」의 색·글꼴 — 이 페이지만 쓴다(값 정본 = Figma 변수 `Event/학생회 A/*`).
 *
 * 사이트 색 토큰(`styles.css`)에 얹지 않고 페이지 맨 바깥 요소의 CSS 변수로만 단다 — 다른 화면에 새지 않고,
 * 이 이벤트를 내릴 때 이 파일과 함께 걷히게. 화면 쪽은 Tailwind로 변수를 읽는다(`bg-(--sc-pink)`).
 * 색은 라이트만이다(기기 다크에서도 같은 종이색).
 */
export const STUDENT_COUNCIL_THEME = {
  '--sc-pink': '#e8175d',
  '--sc-teal': '#19c3b1',
  '--sc-yellow': '#ffc61a',
  '--sc-blue': '#1f9bde',
  '--sc-purple': '#a06cd5',
  '--sc-ink': '#1b1030',
  '--sc-paper': '#ffffff',
  '--sc-ink-dim': '#1b103080',
  '--sc-pink-mist': '#e8175d29',
  '--sc-teal-mist': '#19c3b138',
  '--sc-yellow-mist': '#ffc61a42',
  '--sc-purple-mist': '#a06cd533',
  // 글꼴은 `use-student-council-fonts.ts`가 이 이름으로 단다 — 받기 전에는 뒤의 시스템 글꼴로 먼저 그린다.
  // Black Han Sans에는 ` · … → ✔ 「 」 『 』`가 없어 바로 뒤에 Gothic A1을 둔다(그 글자만 Gothic A1로 그린다).
  '--sc-font-display':
    "'SC Black Han Sans', 'SC Gothic A1', 'Apple SD Gothic Neo', 'Malgun Gothic', 'Noto Sans KR', sans-serif",
  '--sc-font-body':
    "'SC Gothic A1', 'Apple SD Gothic Neo', 'Malgun Gothic', 'Noto Sans KR', sans-serif",
} as CSSProperties

/** 히로인 색 — 육각형 틀의 바깥 띠. Tailwind가 읽을 수 있게 클래스 이름을 통째로 둔다. */
export const HEROINE_FILL: Record<HeroineId, string> = {
  hisako: 'fill-(--sc-yellow)',
  arisu: 'fill-(--sc-blue)',
  komaro: 'fill-(--sc-pink)',
  satomi: 'fill-(--sc-purple)',
  tan: 'fill-(--sc-teal)',
}

/** 제목·버튼·숫자 글꼴(Black Han Sans). 굵기는 받기 전 시스템 글꼴도 두껍게 그리려고 900으로 둔다. */
export const DISPLAY_FONT = 'font-(family-name:--sc-font-display) font-black'

/** 본문 글꼴(Gothic A1) — 굵기는 쓰는 쪽이 900·700·500 가운데 고른다. */
export const BODY_FONT = 'font-(family-name:--sc-font-body)'

/** 포커스 표시 — 굵은 테두리 위에서도 보이게 파란 바깥선을 띄운다. */
export const FOCUS_RING =
  'outline-none focus-visible:outline-3 focus-visible:outline-offset-3 focus-visible:outline-(--sc-blue)'

/** 누르면 그림자만큼 내려앉는다 — 번지지 않는 그림자를 쓰는 버튼·보기가 같이 쓴다. */
export const PRESS =
  'transition-transform duration-100 active:translate-x-0.5 active:translate-y-0.5 motion-reduce:transition-none'

/** 시안의 버튼 두 가지 — 분홍(「시작하기」)·흰색(「다시 하기」). 크기(높이·좌우 여백)는 쓰는 쪽이 덧붙인다. */
const BUTTON_BASE = `inline-flex items-center justify-center rounded-[14px] border-3 border-(--sc-ink) text-center text-[22px] leading-[1.2] shadow-[5px_5px_0_var(--sc-ink)] ${DISPLAY_FONT} ${FOCUS_RING} ${PRESS}`

export const BUTTON = {
  primary: `${BUTTON_BASE} bg-(--sc-pink) text-(--sc-paper)`,
  secondary: `${BUTTON_BASE} bg-(--sc-paper) text-(--sc-ink)`,
} as const

/** 흰 카드 — 굵은 먹 테두리와 번지지 않는 색 그림자(색·크기·여백은 쓰는 쪽이 덧붙인다). */
export const CARD =
  'rounded-[14px] border-3 border-(--sc-ink) bg-(--sc-paper) text-(--sc-ink)'

/** 「✔」 — 뒤의 변이 선택자(U+FE0E)가 그림 글자(이모지)가 아니라 글자 모양으로 그리게 한다. */
export const CHECK = '\u2714\uFE0E'
