import { useSyncExternalStore } from 'react'

function subscribe(onChange: () => void): () => void {
  document.addEventListener('visibilitychange', onChange)
  return () => document.removeEventListener('visibilitychange', onChange)
}

// `hidden`만 숨김으로 본다 — jsdom처럼 화면이 없는 환경은 `prerender` 등을 돌려줄 수 있다.
function getSnapshot(): boolean {
  return document.visibilityState !== 'hidden'
}

/**
 * 탭이 보이는가 — 다른 탭으로 가거나 창을 내리면 거짓이다.
 *
 * IntersectionObserver는 탭이 숨어도 「밖」을 알리지 않아, 목업 타이머가 숨은 탭에서 계속 돈다.
 * 루프 타이머(`useLoopStep`)가 이 값으로 숨은 동안 멈춘다.
 */
export function usePageVisible(): boolean {
  return useSyncExternalStore(subscribe, getSnapshot, () => true)
}
