import type { TradeCharacter } from './trade-characters'
import type { Mood } from './trade-engine'
import type { TradeOutcome } from './trade-result'

/**
 * 게임 그림 — 『FX 전사 쿠루미』 TMDB 회차 스틸에서 얼굴·상반신만 자른 webp(출처·자른 범위:
 * `temp/urgent-1028/tmdb/kurumi/SOURCES-v4-trade.md`). 대체 글은 locales `event.kurumi.trade.art.<이름>`.
 */
const BASE = '/images/event/kurumi/trade'

export const MOOD_ART: Record<Mood, string> = {
  jackpot: `${BASE}/face-1-jackpot.webp`,
  hopeful: `${BASE}/face-2-hopeful.webp`,
  uneasy: `${BASE}/face-3-uneasy.webp`,
  horrified: `${BASE}/face-4-horrified.webp`,
  meltdown: `${BASE}/face-5-meltdown.webp`,
}

export const RESULT_ART: Record<TradeOutcome, string> = {
  liquidated: `${BASE}/result-liquidated.webp`,
  rich: `${BASE}/result-rich.webp`,
}

export const INTRO_ART = `${BASE}/intro.webp`
/** 1000배 「쿠루미 모드」 보기 — 차트 앞에서 눈이 빛나는 얼굴. */
export const MODE_ART = `${BASE}/leverage-1000.webp`
export const DAD_ART = `${BASE}/dad-alert.webp`

/** 거래 화면에서 바뀌는 그림 — 판을 시작할 때 미리 받아 표정이 바뀔 때 깜빡이지 않게 한다. */
export const PRELOAD_ART = [...Object.values(MOOD_ART), DAD_ART]

/**
 * 인물 얼굴 한 장 — 쿠루미 말고는 표정 그림이 한 장뿐이라(성향 테스트 결과 얼굴, 320 정사각형) 표정은 딱지 글로
 * 보인다. 쿠루미는 이 값을 인물 고르기 카드에만 쓴다(거래 화면은 `MOOD_ART`). 다른 인물은 고르기 카드·레버리지
 * 보기·거래 화면 얼굴·1000배 띠 모두 이 한 장이다.
 */
export const CHARACTER_FACE_ART: Record<TradeCharacter, string> = {
  kurumi: '/images/event/kurumi/quiz/kurumi.webp',
  mochiko: '/images/event/kurumi/quiz/mochiko.webp',
  mebuki: '/images/event/kurumi/quiz/mebuki.webp',
  yasuko: '/images/event/kurumi/quiz/yasuko.webp',
}

/** 끼어들기에 나오는 인물 얼굴 — 쿠루미 판은 아빠(`DAD_ART`). */
export const INTERRUPT_ART: Record<TradeCharacter, string> = {
  kurumi: DAD_ART,
  mochiko: CHARACTER_FACE_ART.kurumi,
  mebuki: CHARACTER_FACE_ART.yasuko,
  yasuko: CHARACTER_FACE_ART.mebuki,
}

/** 결과 그림 — 쿠루미는 기존 멘붕·활짝 그림, 다른 인물은 얼굴 한 장(청산이면 화면이 흑백으로 그린다). */
export function resultArtOf(
  character: TradeCharacter,
  outcome: TradeOutcome,
): string {
  return character === 'kurumi'
    ? RESULT_ART[outcome]
    : CHARACTER_FACE_ART[character]
}

/** 판을 시작할 때 미리 받을 그림 — 쿠루미는 표정 다섯·아빠, 다른 인물은 얼굴 한 장과 끼어드는 인물 얼굴. */
export function preloadArtOf(character: TradeCharacter): readonly string[] {
  if (character === 'kurumi') return PRELOAD_ART
  return [CHARACTER_FACE_ART[character], INTERRUPT_ART[character]]
}
