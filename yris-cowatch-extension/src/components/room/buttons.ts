/**
 * Figma `Button` 44px(높이 44 · 모서리 12 · 17 Medium) — P29 「같이보기 목록으로」.
 * 확인 창(P28)의 두 버튼은 채팅 `KickConfirmModal`이 같은 모양으로 그린다.
 */
const BUTTON =
  'flex h-11 shrink-0 items-center justify-center rounded-[12px] px-4 text-[17px] leading-[24px] font-medium whitespace-nowrap'

/** 테두리·색 — 흰 바탕 + 1px `color/border`, 올리면 `color/background/body`. */
const SECONDARY_SKIN =
  'border-border bg-surface text-primary hover:bg-body border'

/** 채움 — 바탕 `color/accent`. */
export const PRIMARY_BUTTON = `${BUTTON} bg-accent-bg text-on-accent`

/**
 * 작은 테두리 버튼(높이 32 · 모서리 8 · 13 Medium) — P27 줄 「내보내기」·P30 종료 띠 「같이보기 목록으로」.
 * 둘 다 작게(사용자 지시 — P27은 이슈 #32), Figma P27b·P30은 44px.
 */
export const SECONDARY_BUTTON_SMALL = `flex h-8 shrink-0 items-center justify-center rounded-[8px] px-3 text-[13px] leading-[16px] font-medium whitespace-nowrap ${SECONDARY_SKIN}`
