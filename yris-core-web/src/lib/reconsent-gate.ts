import type { PendingPolicy } from '@/schemas/problem-detail'

/**
 * 403 `reconsent-required` 게이트 (SPEC-FDH-28-auth-fe §3.5 · 케이스 17).
 *
 * 여러 요청이 동시에 403으로 막혀도 **모달은 한 번만 뜨고 재동의도 한 번만 요구한다** — 모든
 * 대기자가 같은 promise를 공유하고, 성립 여부(성공/이탈) 하나로 함께 깨어난다. 깨어난 뒤의
 * 재시도는 각 호출부가 자기 요청에 대해 1회씩 한다.
 *
 * 게이트를 fetch 래퍼 안에 두지 않고 모듈로 분리한 이유: 모달을 여는 주체는 라우트 트리
 * (React)인데 게이트를 여는 주체는 네트워크 계층이라, 둘을 직접 잇는 순간 fetch 래퍼가
 * 컴포넌트 수명에 묶인다.
 */

type GateOpener = (pendingPolicies: PendingPolicy[]) => void

let openGate: GateOpener | null = null
let pending: {
  promise: Promise<boolean>
  settle: (agreed: boolean) => void
} | null = null

/** 모달을 띄우는 주체(`AuthGate`)가 자기 수명 동안 등록한다. */
export function setReconsentGateOpener(opener: GateOpener | null): void {
  openGate = opener
}

/**
 * 재동의가 성립할 때까지 기다린다. **첫 호출만 모달을 연다.**
 *
 * 모달이 뜰 자리가 없으면(게이트 미등록 — 예: 라우터 밖에서 부른 요청) 대기자가 영원히 깨어나지
 * 않는다. 그래서 opener가 없으면 즉시 거부로 떨어뜨려 호출부가 원래의 403을 받게 한다.
 */
export function requestReconsent(
  pendingPolicies: PendingPolicy[],
): Promise<boolean> {
  if (!openGate) return Promise.resolve(false)
  if (!pending) {
    let settle!: (agreed: boolean) => void
    const promise = new Promise<boolean>((resolve) => {
      settle = resolve
    })
    pending = { promise, settle }
    openGate(pendingPolicies)
  }
  return pending.promise
}

/** 재동의 확정(true) 또는 이탈·실패(false) — 대기 중인 요청 전부를 함께 깨운다. */
export function settleReconsent(agreed: boolean): void {
  const settled = pending
  pending = null
  settled?.settle(agreed)
}

/** 게이트가 이미 대기자를 갖고 있는가 — 모달을 중복으로 열지 않기 위한 판단값. */
export function isReconsentPending(): boolean {
  return pending !== null
}

/** 테스트 격리용 — 모듈 싱글턴이라 대기 큐가 테스트 사이에 샌다. */
export function resetReconsentGate(): void {
  pending = null
  openGate = null
}
