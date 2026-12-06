/**
 * 이 탭의 버튼·배지·입력칸 조형 — 형제 탭(`routes/-glossary/controls.ts`)과 같은 값이다.
 *
 * Astryx `Button` 대신 클래스로 두는 이유도 같다: 시안 버튼은 12px 글자에 `py-[7px]`이라
 * Astryx `size="sm"`과 조형이 어긋나고 카드 안에서 줄 높이를 밀어 올린다. 다이얼로그의 제출·
 * 닫기 버튼은 Astryx `Button` 그대로다(조형이 시안과 맞는 자리다).
 */

/** 되돌릴 수 있는 조작 — 취소·펼치기·쪽 이동. */
export const OUTLINE_BUTTON =
  'border-border bg-surface text-primary rounded-[8px] border px-[14px] py-[7px] text-[12px] disabled:opacity-60'

/** 값을 확정해 보내는 조작 — 승격. 카드에서 가장 진한 것 하나만 이 색을 쓴다. */
export const SOLID_BUTTON =
  'bg-accent text-on-accent rounded-[8px] px-[14px] py-[7px] text-[12px] font-bold disabled:opacity-50'

/** 되돌리기 어려운 조작 — 반려. */
export const DANGER_BUTTON =
  'border-brand-coral-soft bg-brand-coral-tint text-brand-coral rounded-[8px] border px-[14px] py-[7px] text-[12px] font-bold disabled:opacity-60'

/** 조건 통과 배지. */
export const BADGE_PASS =
  'border-border bg-muted text-secondary rounded-full border px-[10px] py-[3px] text-[11px]'

/** 조건 미통과 배지 — 이 후보가 사람에게 넘어온 이유다. */
export const BADGE_FAIL =
  'border-brand-coral-soft bg-brand-coral-tint text-brand-coral rounded-full border px-[10px] py-[3px] text-[11px] font-bold'

/** 반영 대기 배지. */
export const BADGE_PENDING =
  'bg-accent text-on-accent rounded-full px-[10px] py-[3px] text-[11px] font-bold'

/** 좁히기 줄의 드롭다운·숫자 입력칸. */
export const CONTROL_INPUT =
  'border-border bg-surface text-primary rounded-[8px] border px-[12px] py-[7px] text-[12.5px]'
