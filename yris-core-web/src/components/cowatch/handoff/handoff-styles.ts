/**
 * 설치 안내 셋의 버튼 모양 — 동작은 Astryx `Button`, 이동은 링크(`<Link>`·`<a>`)라 링크에도 같은 모양을
 * 입힌다. 폭은 내용만큼이고 좌우 여백은 시안대로 20이다.
 */

/** Astryx 버튼에 얹는 크기·모양. */
export const HANDOFF_BUTTON = 'h-11 rounded-md px-5 text-base font-bold'

const LINK_BASE =
  'inline-flex h-11 items-center justify-center rounded-md px-5 text-base font-bold'

/** 주 동작 모양의 링크. */
export const PRIMARY_LINK = `${LINK_BASE} bg-accent text-on-accent hover:opacity-90`

/** 보조 동작 모양의 링크. */
export const SECONDARY_LINK = `${LINK_BASE} border border-border bg-surface text-primary hover:bg-overlay-hover`
