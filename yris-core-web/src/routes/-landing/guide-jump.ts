import { createContext, useContext, useEffect, useRef } from 'react'

type GuideJumpListener = (episode: number) => void

/**
 * 표지 가이드 그림 → 경계 데모 통로 — 표지 그림의 회차 칸을 누르면 경계 데모가 그 회차로 내려와 1화부터 다시 연다.
 *
 * 두 부품은 페이지 안 형제라 상태를 끌어올리는 대신 알림만 흘린다 — 누를 때 페이지 전체를 다시 그리지 않고,
 * 구성(PC·모바일)이 바뀌어 데모를 새로 그려도 지난 요청이 되살아나지 않는다.
 */
export interface GuideJumpChannel {
  request: (episode: number) => void
  subscribe: (listener: GuideJumpListener) => () => void
}

export function createGuideJumpChannel(): GuideJumpChannel {
  const listeners = new Set<GuideJumpListener>()
  return {
    request: (episode) => listeners.forEach((listener) => listener(episode)),
    subscribe: (listener) => {
      listeners.add(listener)
      return () => {
        listeners.delete(listener)
      }
    },
  }
}

const GuideJumpContext = createContext<GuideJumpChannel | null>(null)

export const GuideJumpProvider = GuideJumpContext.Provider

/** 표지 그림 쪽 — 그 회차로 데모를 부른다. 감싼 쪽이 없으면 `null`(칸을 누를 수 없게 그린다). */
export function useGuideJump(): GuideJumpChannel['request'] | null {
  return useContext(GuideJumpContext)?.request ?? null
}

/** 경계 데모 쪽 — 표지 그림이 부른 회차를 받는다. 마지막으로 넘긴 함수를 부른다(다시 구독하지 않는다). */
export function useGuideJumpListener(listener: GuideJumpListener): void {
  const channel = useContext(GuideJumpContext)
  const listenerRef = useRef(listener)

  useEffect(() => {
    listenerRef.current = listener
  })

  useEffect(
    () => channel?.subscribe((episode) => listenerRef.current(episode)),
    [channel],
  )
}
