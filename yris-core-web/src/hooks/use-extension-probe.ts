import { useCallback, useEffect, useRef, useState } from 'react'
import { probeExtension, type ProbeResult } from '@/lib/cowatch-extension'

/**
 * 화면이 뜰 때 확장을 한 번 확인하고 결과를 그 화면 수명 동안 들고 있는다.
 *
 * 클릭 때는 들고 있는 결과를 쓰고, 확인이 아직 진행 중이면(최대 1초) 그것을 기다린다. 결과는 메모리에만
 * 둔다 — 다른 화면에서 다시 뜨면 다시 확인한다. `enabled`가 거짓인 동안은 확인하지 않는다(세션이
 * 미확정인 로비 등).
 *
 * @return `result` 지금까지의 결과(진행 중이면 null), `awaitResult` 진행 중 확인까지 기다린 결과
 */
export function useExtensionProbe(enabled = true): {
  result: ProbeResult | null
  awaitResult: () => Promise<ProbeResult>
} {
  const [result, setResult] = useState<ProbeResult | null>(null)
  const pending = useRef<Promise<ProbeResult> | null>(null)

  useEffect(() => {
    if (!enabled) return
    let isActive = true
    const probe = probeExtension()
    pending.current = probe
    void probe.then((next) => {
      if (isActive) setResult(next)
    })
    return () => {
      isActive = false
    }
  }, [enabled])

  const awaitResult = useCallback(() => {
    pending.current ??= probeExtension()
    return pending.current
  }, [])

  return { result, awaitResult }
}
