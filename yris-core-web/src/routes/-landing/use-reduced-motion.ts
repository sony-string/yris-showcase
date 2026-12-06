import { useMediaQuery } from '@astryxdesign/core/hooks'

/**
 * 사용자가 OS에서 움직임 줄이기를 켰는가 — 켰으면 랜딩의 루프·자동 재생을 멈추고 완성 상태를 보인다.
 *
 * jsdom의 `matchMedia` 스텁은 언제나 `false`라 테스트는 모션 정상 경로를 탄다(`src/test/setup.ts`).
 */
export function useReducedMotion(): boolean {
  return useMediaQuery('(prefers-reduced-motion: reduce)')
}
