import { useEffect, useState } from 'react'

/**
 * 1초 시계 — 위치 외삽(§3.3)이 쓴다. `isActive`가 거짓이면 멈춰 다시 그리지 않는다.
 */
export function useNow(isActive: boolean): number {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    if (!isActive) return
    const timer = setInterval(() => setNow(Date.now()), 1_000)
    return () => clearInterval(timer)
  }, [isActive])
  return now
}
