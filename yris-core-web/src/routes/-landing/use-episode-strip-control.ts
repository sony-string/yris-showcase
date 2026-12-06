import {
  useState,
  type KeyboardEvent,
  type PointerEvent,
  type RefObject,
} from 'react'
import {
  clampEpisode,
  episodeAtX,
  type EpisodeStripGeometry,
} from './episode-strip-geometry'
import type { EpisodeStripHandleControl } from './EpisodeStripHandle'

interface UseEpisodeStripControlOptions {
  /** 지금 손잡이 회차(1~max로 맞춘 값). */
  current: number
  max: number
  geometry: EpisodeStripGeometry
  /** 띠(트랙) 요소 — 포인터 x를 띠 좌표로 바꾼다. */
  trackRef: RefObject<HTMLDivElement | null>
  onEpisodeChange?: (episode: number) => void
}

export interface EpisodeStripControlState {
  /** 방문자가 띠를 직접 옮겨 닿은 가장 먼 회차(아직 없으면 0). 스틸 공개 범위를 넓힌다. */
  userReach: number
  isDragging: boolean
  /** 그 회차까지 본 것으로 옮긴다(프레임 누르기·키·끌기가 모두 여기로 온다). */
  select: (episode: number) => void
  /** 손잡이에 넘길 키보드·포인터 조작. */
  control: EpisodeStripHandleControl
}

const KEY_STEP: Record<string, number> = {
  ArrowRight: 1,
  ArrowUp: 1,
  ArrowLeft: -1,
  ArrowDown: -1,
  PageUp: 5,
  PageDown: -5,
}

/**
 * 회차 띠 조작 — ← → ↑ ↓ 한 화씩, PageUp/PageDown 다섯 화씩, Home/End 처음·끝, 손잡이 끌기.
 *
 * 방문자가 직접 옮긴 회차는 `userReach`로 기억한다 — 자동 진행(쓰는 쪽이 `episode`를 바꾸는 것)은
 * 여기를 지나지 않으므로 공개 범위를 넓히지 못한다(저절로 보이는 건 3화까지라는 규칙의 안전장치).
 */
export function useEpisodeStripControl({
  current,
  max,
  geometry,
  trackRef,
  onEpisodeChange,
}: UseEpisodeStripControlOptions): EpisodeStripControlState {
  const [userReach, setUserReach] = useState(0)
  const [isDragging, setIsDragging] = useState(false)

  function select(next: number) {
    const target = clampEpisode(next, max)
    setUserReach((previous) => Math.max(previous, target))
    if (target !== current) onEpisodeChange?.(target)
  }

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const step = KEY_STEP[event.key]
    const next =
      event.key === 'Home'
        ? 1
        : event.key === 'End'
          ? max
          : step === undefined
            ? null
            : current + step
    if (next === null) return
    event.preventDefault()
    select(next)
  }

  function handlePointerDown(event: PointerEvent<HTMLDivElement>) {
    event.currentTarget.setPointerCapture?.(event.pointerId)
    setIsDragging(true)
  }

  function handlePointerMove(event: PointerEvent<HTMLDivElement>) {
    if (!isDragging) return
    const left = trackRef.current?.getBoundingClientRect().left ?? 0
    select(episodeAtX(geometry, event.clientX - left, max))
  }

  function handlePointerUp() {
    setIsDragging(false)
  }

  return {
    userReach,
    isDragging,
    select,
    control: {
      onKeyDown: handleKeyDown,
      onPointerDown: handlePointerDown,
      onPointerMove: handlePointerMove,
      onPointerUp: handlePointerUp,
      isDragging,
    },
  }
}
