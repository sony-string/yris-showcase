import { useEffect, useLayoutEffect, useRef } from 'react'
import { play } from './trade-fx'

/**
 * 붙을 때 한 번 움직이는 연출 — 반환한 ref를 단 요소가 마운트되면 애니메이션을 건다(다시 걸려면 부르는 쪽이
 * `key`를 바꿔 새로 붙인다). 움직임 줄이기면 걸지 않아 요소는 멈춘 모양 그대로 보인다.
 *
 * `keyframes`·`options`는 `trade-fx.ts`의 모듈 상수를 넘긴다 — 렌더마다 새 객체를 넘기면 틱마다 다시 걸린다.
 */
export function useEnterAnimation<T extends Element>(
  keyframes: Keyframe[],
  options: KeyframeAnimationOptions,
  isReducedMotion: boolean,
) {
  const ref = useRef<T>(null)
  useEffect(() => {
    if (isReducedMotion) return
    const animation = play(ref.current, keyframes, options)
    return () => animation?.cancel()
  }, [keyframes, options, isReducedMotion])
  return ref
}

/** 켜져 있는 동안 끝없이 되풀이하는 연출(경광등·떨림·통통). `keyframes`가 null이면 멈춘다. */
export function useLoopAnimation<T extends Element>(
  keyframes: Keyframe[] | null,
  options: KeyframeAnimationOptions,
  isReducedMotion: boolean,
) {
  const ref = useRef<T>(null)
  useEffect(() => {
    if (keyframes === null || isReducedMotion) return
    const animation = play(ref.current, keyframes, {
      ...options,
      iterations: Infinity,
    })
    return () => animation?.cancel()
  }, [keyframes, options, isReducedMotion])
  return ref
}

/**
 * 숫자가 굴러가며 바뀐다 — 화면 글자는 React가 그린 최종 값이고, 그리기 직전에 지금 보이던 값으로 되돌린 뒤
 * 화면 갱신마다 글자 마디(`Text`) 하나만 고쳐 최종 값까지 굴린다(React 다시 그리기 없음). 크게 바뀌면 천천히
 * (0.6초), 평소엔 짧게(0.18초) 굴린다. 움직임 줄이기면 바로 바뀐다.
 */
export function useRollingNumber<T extends HTMLElement>(
  value: number,
  toText: (value: number) => string,
  isReducedMotion: boolean,
) {
  const ref = useRef<T>(null)
  const shown = useRef(value)

  useLayoutEffect(() => {
    const node = ref.current?.firstChild ?? null
    const from = shown.current
    if (
      isReducedMotion ||
      !(node instanceof Text) ||
      typeof requestAnimationFrame !== 'function' ||
      from === value
    ) {
      shown.current = value
      if (node instanceof Text) node.nodeValue = toText(value)
      return
    }
    node.nodeValue = toText(from)
    const duration =
      Math.abs(value - from) > Math.max(Math.abs(from), 1) * 0.1 ? 600 : 180
    const startedAt = performance.now()
    let frame = requestAnimationFrame(function roll(now: number) {
      const progress = Math.min(Math.max((now - startedAt) / duration, 0), 1)
      const current = from + (value - from) * (1 - (1 - progress) ** 3)
      shown.current = progress === 1 ? value : current
      node.nodeValue = toText(shown.current)
      if (progress < 1) frame = requestAnimationFrame(roll)
    })
    return () => cancelAnimationFrame(frame)
  }, [value, toText, isReducedMotion])

  return ref
}
