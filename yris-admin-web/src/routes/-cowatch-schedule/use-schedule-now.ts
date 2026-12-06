import { useEffect, useState } from 'react'

/**
 * 편성표 시계 — 칸 판정(5분 넘게 남음)·지우기 마감·지금 줄(1분 = 1px)이 읽는다. 칸이 300개 넘게 다시
 * 그려지므로 1초가 아니라 15초마다 바꾼다 — 판정이 늦어도 서버가 최종 판정한다.
 */
export function useScheduleNow(): number {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 15_000)
    return () => clearInterval(timer)
  }, [])
  return now
}
