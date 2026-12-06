import type { CSSProperties } from 'react'
import './kurumi-fonts'

/**
 * 쿠루미 이벤트 A 「캔디 차트」의 색·글꼴·모양 — 이 페이지만 쓴다(값 정본 = Figma 변수 `Event/쿠루미/A 캔디 차트/*`).
 *
 * 학생회 이벤트(`-event/student-council/sc-theme.ts`)와 같은 방식이다 — 사이트 색 토큰(`styles.css`)에 얹지 않고
 * 페이지 맨 바깥 요소의 CSS 변수로만 단다. 다른 화면에 새지 않고, 이 이벤트를 내릴 때 이 폴더와 함께 걷힌다.
 * 화면 쪽은 Tailwind로 변수를 읽는다(`bg-(--ku-band)`). 색은 라이트만이다(기기 다크에서도 같은 연분홍).
 *
 * 페이지 밖으로 그려지는 확인 창(포털)은 이 변수를 물려받지 못하므로 같은 객체를 자기 `style`로 다시 단다.
 */
export const KURUMI_THEME = {
  '--ku-bg': '#fff0f6',
  '--ku-band': '#abe7e7',
  '--ku-stripe': '#ffd7e8',
  '--ku-surface': '#ffffff',
  '--ku-surface-tint': '#fff7c7',
  '--ku-ink': '#2b2230',
  '--ku-ink-soft': '#6b5a6e',
  '--ku-primary': '#ff78a6',
  '--ku-secondary': '#17bcc8',
  '--ku-highlight': '#ffd84d',
  '--ku-danger': '#e0245e',
  '--ku-success': '#0e8c96',
  // 시장 지수 등락 — 한국 관례대로 오르면 빨강, 내리면 파랑. 흰 바탕 위 글자로 4.5:1을 넘는다.
  '--ku-up': '#d7263d',
  '--ku-down': '#1f5fd1',
  // 번지지 않는 먹 그림자 — 칩·스탬프·알림 3,3 / 주 버튼 4,4 / 카드 5,5 / 확인 창 6,6.
  '--ku-shadow-3': '3px 3px 0 #2b2230',
  '--ku-shadow-4': '4px 4px 0 #2b2230',
  '--ku-shadow-5': '5px 5px 0 #2b2230',
  '--ku-shadow-6': '6px 6px 0 #2b2230',
  // 글꼴은 `kurumi-fonts.ts`가 단다 — 받기 전에는 뒤의 시스템 글꼴로 먼저 그린다.
  '--ku-font-display':
    "'Bagel Fat One', 'Apple SD Gothic Neo', 'Malgun Gothic', 'Noto Sans KR', sans-serif",
  '--ku-font-body':
    "'Gothic A1', 'Apple SD Gothic Neo', 'Malgun Gothic', 'Noto Sans KR', sans-serif",
} as CSSProperties

/**
 * 큰 제목 글꼴(Bagel Fat One) — 약 28px 이상의 화면 제목과 게임 1 연출 도장·카운트다운에만 쓴다. 한글이 뭉쳐
 * 보이는 장식 글꼴이라 작은 글(버튼·칩·꼬리표·작은 제목·숫자·보기)은 `STRONG_FONT`·`HEAVY_FONT`로 그린다.
 * 굵기가 하나(400)뿐이라 가짜 굵게가 얹히지 않게 400으로 두고, 자간을 조금 벌린다(0.02em).
 */
export const DISPLAY_FONT =
  'font-(family-name:--ku-font-display) font-normal tracking-[0.02em]'

/** 본문 글꼴(Gothic A1) — 굵기는 쓰는 쪽이 500·700·800·900 가운데 고른다. */
export const BODY_FONT = 'font-(family-name:--ku-font-body)'

/** 강조 글꼴(Gothic A1 ExtraBold 800) — 작은 버튼·칩·꼬리표. */
export const STRONG_FONT = `${BODY_FONT} font-extrabold`

/** 더 센 강조(Gothic A1 Black 900) — 작은 제목·주 버튼·보기·잔고와 기록 숫자(숫자는 `tabular-nums`를 같이 단다). */
export const HEAVY_FONT = `${BODY_FONT} font-black`

/** 포커스 표시 — 시안에 포커스 상태가 없어 굵은 먹 테두리 바깥에 청록 선을 띄운다. */
export const FOCUS_RING =
  'outline-none focus-visible:outline-3 focus-visible:outline-offset-2 focus-visible:outline-(--ku-secondary)'

/** 누르면 살짝 내려앉는다 — 번지지 않는 그림자를 쓰는 버튼·보기가 같이 쓴다. */
export const PRESS =
  'transition-transform duration-100 enabled:active:translate-x-px enabled:active:translate-y-px motion-reduce:transition-none'

/** 버튼처럼 생긴 링크의 누름 — 링크는 `:enabled`가 없어 `PRESS` 대신 이것을 단다. */
export const LINK_PRESS =
  'transition-transform duration-100 active:translate-x-px active:translate-y-px motion-reduce:transition-none'

/** 스티커 카드 — 흰 바탕, 2.5 먹 테두리, 반경 20, 5,5 그림자. 여백은 쓰는 쪽이 덧붙인다. */
export const CARD =
  'rounded-[20px] border-[2.5px] border-(--ku-ink) bg-(--ku-surface) text-(--ku-ink) shadow-(--ku-shadow-5)'

/** 크림 상자 — 성향 결과의 한 줄 독설. */
export const CREAM_BOX =
  'rounded-[14px] border-2 border-(--ku-ink) bg-(--ku-surface-tint)'

/** 구역 안 작은 라벨 — 「나의 결과」·「친구의 결과」·「오늘의 시장」 등. */
export const CAPTION = `${BODY_FONT} text-xs leading-[1.4] font-extrabold text-(--ku-ink-soft)`

/**
 * 입력 칸 — 44 높이, 2 먹 테두리, 반경 14. 포커스는 3 핑크, 오류는 2.5 위험색이다. 굵어지는 만큼은 테두리 대신
 * 바깥 그림자로 더해 글자 자리가 흔들리지 않게 한다. 폭·높이·값 굵기는 쓰는 쪽이 준다.
 */
export const INPUT = `${BODY_FONT} block min-w-0 rounded-[14px] border-2 border-(--ku-ink) bg-(--ku-surface) px-3.5 text-sm leading-normal text-(--ku-ink) outline-none placeholder:font-medium placeholder:text-(--ku-ink-soft) focus:border-(--ku-primary) focus:shadow-[0_0_0_1px_var(--ku-primary)] aria-invalid:border-(--ku-danger) aria-invalid:shadow-[0_0_0_0.5px_var(--ku-danger)] aria-invalid:focus:shadow-[0_0_0_1px_var(--ku-danger)]`

/** 시안 A/Snackbar — 흰 바탕 2 먹 테두리 반경 16, 3,3 그림자, 폭 358, 굵은 14 글자(공용 알림 막대의 모양만 바꾼다). */
export const SNACKBAR_BAR =
  'w-full max-w-[358px] gap-2.5 rounded-2xl border-2 border-(--ku-ink) bg-(--ku-surface) py-2.5 pr-2.5 pl-3.5 text-(--ku-ink) shadow-(--ku-shadow-3) [&_p]:leading-[1.45] [&_p]:font-bold'
