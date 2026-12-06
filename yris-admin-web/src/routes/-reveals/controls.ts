/**
 * 이 탭의 버튼·칩·입력 조형 — 형제 탭(`-glossary/controls.ts`)과 같은 값이다.
 *
 * Astryx `Button` 대신 클래스로 두는 이유도 같다: 시안 버튼은 12px 글자에 `py-[7px]`이라
 * Astryx `size="sm"`과 조형이 어긋나고 표 안에서 행 높이를 밀어 올린다.
 */

/** 되돌릴 수 있는 조작 — 수정 열기·취소. */
export const OUTLINE_BUTTON =
  'border-border bg-surface text-primary rounded-[8px] border px-[14px] py-[7px] text-[12px] disabled:opacity-60'

/** 값을 확정해 보내는 조작 — 저장. 화면에서 가장 진한 것 하나만 이 색을 쓴다. */
export const SOLID_BUTTON =
  'bg-accent text-on-accent rounded-[8px] px-[14px] py-[7px] text-[12px] font-bold disabled:opacity-50'

/** 글자만 있는 조작 — 자동값으로·줄 되돌리기. */
export const TEXT_BUTTON =
  'text-brand-coral text-[12px] font-bold disabled:opacity-50'

/** 한 줄 입력칸. */
export const TEXT_INPUT =
  'border-border bg-surface text-primary rounded-[8px] border px-[12px] py-[7px] text-[12.5px]'

/** 가림 칩·끝까지 가림 칩 — 이름이 가려지고 있다는 표시. */
export const CORAL_CHIP =
  'bg-brand-coral-tint text-brand-coral rounded-full px-[10px] py-[2px] text-[12px] font-bold whitespace-nowrap'

/** 종류·역할 이름표. */
export const NEUTRAL_CHIP =
  'bg-muted text-secondary rounded-full px-[8px] py-[1px] text-[11px]'
