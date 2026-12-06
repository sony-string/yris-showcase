/**
 * 이 탭의 버튼 조형 — 시안 `Button/*`(Figma `04.1A`)에는 두 종류뿐이다.
 *
 * Astryx `Button` 대신 클래스로 두는 이유는 크기다 — 시안 버튼은 12px 글자에 `py-[7px]`이라
 * Astryx `size="sm"`(더 크고 배경이 회색)과 조형이 어긋나고, 표 안에서 행 높이를 밀어 올린다.
 * 값의 정본은 Figma다(`design-system.md` §2).
 */

/** 되돌릴 수 있는 조작 — 교정·취소·반영 실행·쪽 이동. */
export const OUTLINE_BUTTON =
  'border-border bg-surface text-primary rounded-[8px] border px-[14px] py-[7px] text-[12px] disabled:opacity-60'

/** 값을 확정해 보내는 조작 — 저장·확정. 화면에서 가장 진한 것 하나만 이 색을 쓴다. */
export const SOLID_BUTTON =
  'bg-accent text-on-accent rounded-[8px] px-[14px] py-[7px] text-[12px] font-bold disabled:opacity-50'
