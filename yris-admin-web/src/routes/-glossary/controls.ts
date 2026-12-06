/**
 * 이 탭의 버튼·칩 조형 — 형제 탭(`components/anime-metadata/controls.ts`)과 같은 값이다.
 *
 * Astryx `Button` 대신 클래스로 두는 이유도 같다: 시안 버튼은 12px 글자에 `py-[7px]`이라
 * Astryx `size="sm"`과 조형이 어긋나고 표 안에서 행 높이를 밀어 올린다.
 */

/** 되돌릴 수 있는 조작 — 교정 열기·취소·회수·쪽 이동. */
export const OUTLINE_BUTTON =
  'border-border bg-surface text-primary rounded-[8px] border px-[14px] py-[7px] text-[12px] disabled:opacity-60'

/** 값을 확정해 보내는 조작 — 저장·등재. 화면에서 가장 진한 것 하나만 이 색을 쓴다. */
export const SOLID_BUTTON =
  'bg-accent text-on-accent rounded-[8px] px-[14px] py-[7px] text-[12px] font-bold disabled:opacity-50'

/** 되돌리기 어려운 조작 — 등재 철회·수기 사전 철회. */
export const DANGER_BUTTON =
  'border-brand-coral-soft bg-brand-coral-tint text-brand-coral rounded-[8px] border px-[14px] py-[7px] text-[12px] font-bold disabled:opacity-60'

/** 좁히기 칩 — 눌린 상태는 `aria-pressed`가 지고 조형은 이 두 값이 진다. */
export const CHIP_ON =
  'bg-accent text-on-accent rounded-full px-[14px] py-[6px] text-[12px] font-bold'

export const CHIP_OFF =
  'border-border bg-surface text-secondary rounded-full border px-[14px] py-[6px] text-[12px]'

/** 표 안의 한 줄 입력칸. */
export const TEXT_INPUT =
  'border-border bg-surface text-primary rounded-[8px] border px-[12px] py-[7px] text-[12.5px]'
