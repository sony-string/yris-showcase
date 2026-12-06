import type { Grade } from './hero-rank-data'

/** 회원증 사진 칸에 넣는 히어로 — 『원펀맨』 공식 그림(TMDB)에서 잘라 낸 얼굴. 출처는 화면 맨 아래 출처 줄에 있다. */
export type PortraitHero = 'tatsumaki' | 'amai' | 'fubuki' | 'mumen' | 'saitama'

/**
 * 회원증 사진 — 등급마다 그 등급 맨 위 히어로 한 명으로 정해 둔다. S급은 타츠마키(S급 2위 — 1위 블래스트는 얼굴이
 * 나오지 않는다), A급은 아마이 마스크(A급 1위), B급은 후부키(B급 1위), C급은 무면허 라이더(C급 1위). 불합격은
 * 71점으로 겨우 붙은 사이타마다.
 */
const PORTRAIT_BY_GRADE: Record<Grade, PortraitHero> = {
  S: 'tatsumaki',
  A: 'amai',
  B: 'fubuki',
  C: 'mumen',
  fail: 'saitama',
}

export function portraitOf(grade: Grade): PortraitHero {
  return PORTRAIT_BY_GRADE[grade]
}

export function portraitSrc(hero: PortraitHero): string {
  return `/images/event/hero-rank/hero-${hero}.webp`
}
