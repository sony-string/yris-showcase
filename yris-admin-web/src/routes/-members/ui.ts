/**
 * 회원 화면의 겉모양 클래스 — 값 정본은 Figma `💻 FDH-294 어드민 회원 관리`(node 4518:2).
 *
 * 시안의 어드민 팔레트를 **토큰으로만** 옮긴다(design-system.md §2 — hex 금지). Astryx 버튼에는
 * 시안의 「흰 바탕 + 테두리」 모양이 없어 버튼은 이 클래스 묶음을 쓴다 — 약관·처리방침·같이보기
 * 화면과 같은 방식이다(`-policies/ui.tsx`·`-cowatch-titles/ui.tsx`).
 */

export const BUTTON = {
  /** 진한 주 버튼 — 「검색」·「저장」·「다시 불러오기」. 꺼지면 회색 바탕이 된다(시안 3C). */
  dark: 'bg-accent text-on-accent disabled:bg-accent/10 disabled:text-secondary/70 inline-flex items-center justify-center rounded-[10px] px-4 py-[11px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed',
  /** 흰 바탕 테두리 버튼 — 「취소」·「검색 초기화」·「회원 목록으로」·「닉네임 바꾸기」. */
  outline:
    'border-border bg-surface text-primary inline-flex items-center justify-center rounded-[10px] border px-4 py-[11px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50',
  /** 표 행의 작은 버튼 — 「열기」. */
  small:
    'border-border bg-surface text-primary inline-flex items-center justify-center rounded-[8px] border px-[10px] py-[6px] text-[11px] leading-none font-bold whitespace-nowrap',
} as const

/** 흰 카드 — 회원 정보·변경 기록·닉네임 바꾸기·목록 표가 같은 면에 선다. */
export const CARD =
  'border-border bg-surface flex flex-col rounded-[16px] border'

/**
 * 입력 칸 — 높이 42 · 둥글기 10(시안 field). 오류면 테두리만 오류색으로 바꾼다.
 * 폭은 부르는 자리가 정한다 — 여기서 정하면 같은 성질의 폭 클래스 둘이 겹쳐 순서 싸움이 된다.
 */
export function fieldClass(isInvalid = false) {
  return `bg-surface text-primary placeholder:text-secondary/70 rounded-[10px] border px-3.5 py-[11px] text-[13px] outline-none focus:border-primary disabled:opacity-60 ${
    isInvalid ? 'border-error' : 'border-border'
  }`
}
