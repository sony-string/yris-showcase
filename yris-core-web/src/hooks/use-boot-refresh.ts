import { useEffect } from 'react'
import { ensureBootSession } from '@/lib/boot-session'
import type { RefreshOutcome } from '@/lib/api-client'
import { requestReconsent } from '@/lib/reconsent-gate'

/**
 * 게이트를 이미 연 부팅 결과 — 부팅 결과는 메모된 객체 하나라, 같은 403을 두 번 처리하지 않게 한다.
 *
 * 효과는 `enabled`가 바뀔 때마다 다시 돌고(재동의 창을 끝내며 `auth` param을 지우는 순간이 그렇다),
 * 그때 받는 부팅 결과는 **창을 열기 전의 403 그대로**다. 그 결과로 게이트를 또 열면 동의를 마쳤거나
 * 닫은 창이 빈 체크로 되살아나고 param이 다시 붙는다(FDH-293). 그 뒤의 재동의 요구는 부팅 결과가
 * 아니라 각 요청의 403이 fetch 래퍼에서 게이트로 가져온다(SPEC-FDH-28-auth-fe §3.5).
 */
const handledOutcomes = new WeakSet<RefreshOutcome>()

/**
 * 부팅 refresh의 **재동의 분기**만 담당한다 — 세션 확정 자체는 `__root`의 `beforeLoad`가
 * `ensureBootSession`으로 이미 끝냈다(`lib/boot-session.ts`가 그 분업의 이유를 적고 있다).
 *
 * 여기서 같은 promise를 다시 읽어도 네트워크는 한 번만 나간다(메모된 promise). 이 시점에는
 * `AuthGate`가 마운트돼 게이트 opener가 등록돼 있으므로 모달을 열 수 있다.
 *
 * 401 `refresh-rejected`는 만료 세션의 **정상 경로**다 — 모달도 오류도 띄우지 않는다. 로그인
 * 흔적이 없는 최초 방문은 재발급을 아예 보내지 않고 `rejected`로 끝난다(FDH-234 SD-33).
 */
export function useBootRefresh(enabled: boolean): void {
  useEffect(() => {
    void (async () => {
      const outcome = await ensureBootSession(enabled)
      if (outcome.status !== 'reconsent' || handledOutcomes.has(outcome)) return
      handledOutcomes.add(outcome)
      await requestReconsent(outcome.pendingPolicies)
    })()
  }, [enabled])
}
