import { useEffect, useRef } from 'react'
import { track, type LandingDemoMethod } from '@/lib/analytics'
import { useLandingDemo } from './landing-demo'

/**
 * 경계 데모 회차 도달 — 데모가 어떤 회차에 처음 서면 `landing_demo_step`을 데모 작품 id와 함께 한 번 보낸다.
 *
 * 한 번 열람(마운트)에 회차마다 한 번이다. 같은 회차면 다시 보내지 않는다. 처음 서 있는 회차(`initialEpisode` —
 * 1화, 움직임 줄이기면 3화)는 데모를 본 것이 아니라 놓인 것이라 보내지 않는다.
 * 저절로 연 2·3화는 `auto`, 방문자가 직접 연 회차는 `manual`이다(`method`).
 * 화면이 그 회차로 바뀐 뒤(효과)에 보내고, 보낸 회차를 ref에 담아 StrictMode가 효과를 두 번 돌려도 한 번만 나간다.
 */
export function useDemoStepTracking(
  episode: number,
  method: LandingDemoMethod,
  initialEpisode: number,
): void {
  const { animeId } = useLandingDemo()
  const sent = useRef<Set<number> | null>(null)
  if (sent.current === null) sent.current = new Set([initialEpisode])

  useEffect(() => {
    const seen = sent.current
    if (seen === null || seen.has(episode)) return
    seen.add(episode)
    track('landing_demo_step', {
      episode,
      select_method: method,
      anime_id: animeId,
    })
  }, [episode, method, animeId])
}
