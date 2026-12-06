/**
 * 이 탭의 버튼·칩 조형 — 형제 탭(`routes/-glossary/controls.ts`)과 같은 값이다.
 *
 * Astryx `Button` 대신 클래스로 두는 이유도 같다: 시안 버튼은 12px 글자에 `py-[7px]`이라
 * Astryx `size="sm"`과 조형이 어긋나고 표 안에서 행 높이를 밀어 올린다.
 */

/** 되돌릴 수 있는 조작 — 펼침·폼 닫기·회수·반려. */
export const OUTLINE_BUTTON =
  'border-border bg-surface text-primary rounded-[8px] border px-[14px] py-[7px] text-[12px] whitespace-nowrap disabled:opacity-60'

/** 값을 확정해 보내는 조작 — 곡 저장·승인·수기 등록. */
export const SOLID_BUTTON =
  'bg-accent text-on-accent rounded-[8px] px-[14px] py-[7px] text-[12px] font-bold whitespace-nowrap disabled:opacity-50'

/** 좁히기 칩 — 눌린 상태는 `aria-pressed`가 지고 조형은 이 두 값이 진다. */
export const CHIP_ON =
  'bg-accent text-on-accent rounded-full px-[14px] py-[6px] text-[12px] font-bold'

export const CHIP_OFF =
  'border-border bg-surface text-secondary rounded-full border px-[14px] py-[6px] text-[12px]'

/** 표 안의 한 줄 입력칸. */
export const TEXT_INPUT =
  'border-border bg-surface text-primary rounded-[8px] border px-[12px] py-[7px] text-[12.5px]'

/** 상태 배지 — 자리 5상태·행 배지가 함께 쓰는 조형이다. */
export const BADGE =
  'border-border bg-muted text-secondary rounded-full border px-[10px] py-[2px] text-[11px] whitespace-nowrap'

/** 주의 배지 — 기한 지남·원본 삭제됨처럼 눈에 걸려야 하는 상태. */
export const ALERT_BADGE =
  'border-brand-coral-soft bg-brand-coral-tint text-brand-coral rounded-full border px-[10px] py-[2px] text-[11px] font-bold whitespace-nowrap'
