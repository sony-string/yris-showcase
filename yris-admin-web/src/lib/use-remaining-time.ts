import { useEffect, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { adminSessionQueryOptions } from '@/api/auth'
import { endSession } from './session-end'

/**
 * 남은 시간 훅 (SPEC-FDH-133-auth-fe §3.4 · ARCH-FDH-133 §6 D-4).
 *
 * 입력은 서버가 준 만료 시각 하나다. 표시의 정본은 서버이고, 클라이언트 시계가 틀리면
 * 표시가 어긋난다 — 실동작을 맞추는 것은 서버 401이다(NFR-4).
 */

/** 갱신 주기는 1초 고정이다(ARCH §6 D-4 — 만료 전환 지연 상한이 1초가 된다). */
const TICK_INTERVAL_MS = 1_000

/**
 * 0에 닿은 뒤 서버에 다시 묻는 간격.
 *
 * ⚠ 만료 시각은 발급 후 바뀌지 않으므로(ARCH §4 불변식) 200을 받아도 잔여는 계속 0 이하다 —
 * 간격을 벌리지 않으면 **매 초 확인 요청이 나가는 루프**가 된다.
 */
const EXPIRED_RECHECK_INTERVAL_MS = 5_000

/**
 * 표시 문구 — `세션 23시간 12분 남음` · 한 시간 미만이면 `세션 18분 남음`.
 *
 * 정본은 Figma `Admin / Sidebar / Account Footer`(node 1353:9)와 DETAIL 프레임(1360:29)의
 * 세 예시(`23시간 12분` · `6시간 41분` · `18분`)다.
 *
 * ⚠ SPEC §3.4는 `시:분:초` 0 패딩(`23:45:12`)을 적고 있어 **시안과 어긋난다.** 시안을 따랐고
 * SPEC 쪽이 역반영 대상이다. 갱신 주기 1초는 ARCH §6 D-4가 정한 값이라 그대로 두었다 —
 * 표시가 분 단위로 바뀌어도 0 도달 감지의 지연 상한을 1초로 유지하는 것이 그 결정의 이유다.
 */
function formatRemaining(milliseconds: number): string {
  // 음수를 그리지 않는다(US-5 AC4). 0 이하는 `세션 0분 남음`으로 고정된다.
  const totalMinutes = Math.max(0, Math.floor(milliseconds / 60_000))
  const hours = Math.floor(totalMinutes / 60)
  const minutes = totalMinutes % 60

  if (hours === 0) return `세션 ${minutes}분 남음`

  return `세션 ${hours}시간 ${minutes}분 남음`
}

export function useRemainingTime(expiresAt: string): string {
  const queryClient = useQueryClient()
  // 상태로 두는 것은 **현재 시각 하나**다. 잔여는 그때그때 빼서 얻으므로 경과분을 누적하지
  // 않고, 탭이 백그라운드로 밀려 타이머가 굶었다 돌아와도 다음 틱에 스스로 맞는다.
  const [now, setNow] = useState(() => Date.now())

  useEffect(() => {
    const ticker = setInterval(() => {
      setNow(Date.now())
    }, TICK_INTERVAL_MS)

    return () => clearInterval(ticker)
  }, [])

  const remainingMs = Date.parse(expiresAt) - now
  const isExpired = remainingMs <= 0

  // 0에 닿으면 서버에 세션을 확인한다. 의존이 `isExpired`(불리언)라 잔여가 계속 줄어도
  // 이 효과는 다시 돌지 않는다 — 확인 요청이 초당 한 번씩 나가지 않는 이유다.
  useEffect(() => {
    if (!isExpired) return

    let isCancelled = false

    async function verifySession() {
      try {
        // ⚠ 캐시를 우회한다 — `staleTime`(60초) 안이면 재조회가 일어나지 않아 만료를
        // 영원히 못 본다(SPEC §3.2).
        await queryClient.fetchQuery({
          ...adminSessionQueryOptions,
          staleTime: 0,
        })
      } catch {
        // 401이다. 200이면 클라이언트 시계가 서버보다 앞선 경우라 아무것도 하지 않고
        // 아래 간격으로 다시 묻는다.
        if (!isCancelled) await endSession()
      }
    }

    void verifySession()

    const recheck = setInterval(() => {
      void verifySession()
    }, EXPIRED_RECHECK_INTERVAL_MS)

    return () => {
      isCancelled = true
      clearInterval(recheck)
    }
  }, [isExpired, queryClient])

  return formatRemaining(remainingMs)
}
