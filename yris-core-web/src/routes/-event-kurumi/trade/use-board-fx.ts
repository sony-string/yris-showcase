import { useEffect, useEffectEvent, type RefObject } from 'react'
import { marginGaugeOf, type TradeGame } from './trade-engine'
import { play, shake, shakeLevelOf, vibrate } from './trade-fx'

/** 개부자 순간 — 화면이 톡 튀어 오른다. */
const JUMP: Keyframe[] = [
  { transform: 'translateY(0) scale(1)' },
  { transform: 'translateY(-12px) scale(1.02)', offset: 0.35 },
  { transform: 'translateY(0) scale(1)', offset: 0.7 },
  { transform: 'translateY(-4px) scale(1)', offset: 0.85 },
  { transform: 'translateY(0) scale(1)' },
]

/**
 * 거래 화면 전체(`boardRef`)를 흔드는 연출과 진동 — 엔진 상태가 바뀐 순간에만 건다(틱마다 다시 걸지 않는다).
 * - 값이 크게 튐: 속보 12px · 대형 속보 16px · 고용지표 발표 20px(살짝 기울기), 모치코 전화는 살짝
 * - 아빠 귀가: 10px
 * - 마진콜에 들어설 때: 짧은 진동 / 강제 청산: 도장이 내려앉을 때 흔들림 + 진동 / 개부자: 톡 튀어 오름
 *
 * 움직임 줄이기면 아무것도 안 건다(진동 포함).
 */
export function useBoardFx(
  boardRef: RefObject<HTMLElement | null>,
  game: TradeGame,
  isReducedMotion: boolean,
) {
  const shockTick = game.shock?.tick ?? null
  const status = game.status
  const isDadHere = status === 'running' && game.dad.state === 'active'
  const isMarginCall = status === 'running' && marginGaugeOf(game) === 'call'
  // 흔들림 세기는 튄 순간의 속보로 고른다 — 속보가 바뀌어도 다시 흔들지 않게 이벤트로 읽는다.
  const shakeForShock = useEffectEvent(() => {
    shake(boardRef.current, shakeLevelOf(game.headline?.id))
  })

  useEffect(() => {
    if (shockTick === null || isReducedMotion) return
    shakeForShock()
  }, [shockTick, isReducedMotion])

  useEffect(() => {
    if (!isDadHere || isReducedMotion) return
    shake(boardRef.current, 'dad')
  }, [boardRef, isDadHere, isReducedMotion])

  useEffect(() => {
    if (!isMarginCall || isReducedMotion) return
    vibrate([70, 40, 70])
  }, [isMarginCall, isReducedMotion])

  useEffect(() => {
    if (status === 'running' || isReducedMotion) return
    if (status === 'liquidated') {
      // 도장(0.1초 뒤 0.34초 동안 쾅)이 내려앉는 순간에 맞춘다.
      shake(boardRef.current, 'slam', 420)
      vibrate([60, 30, 200])
      return
    }
    play(boardRef.current, JUMP, { duration: 520, delay: 380 })
  }, [boardRef, status, isReducedMotion])
}
