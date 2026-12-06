import { useEffect, useState } from 'react'

const TICK_MS = 30_000

/**
 * 30초마다 바뀌는 「지금」(ms) — 시작 전/후로 갈리는 표시(「21:00 시작」 → 「LIVE」, 지난 칸 회색)가
 * 다시 그려지게 한다. 렌더 중에 시계를 직접 읽지 않고 이 값을 기준으로 삼는다.
 */
export function useMinuteNow(): number {
  const [now, setNow] = useState(() => Date.now())

  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), TICK_MS)
    return () => clearInterval(id)
  }, [])

  return now
}
