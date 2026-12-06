import type { QueryClient } from '@tanstack/react-query'
import type { AnyRouter } from '@tanstack/react-router'
import { useMemberSearchStore } from '@/stores/member-search-store'

/**
 * 세션이 끝나는 **유일한 하강 경로** (SPEC-FDH-133-auth-fe §2 · ARCH-FDH-133 §3 Frontend).
 *
 * 로그아웃 200 · 401 수신 · 만료 확인 401 셋이 이 함수 하나를 부른다 — 하나만 완전하면
 * 나머지 둘에서 샌다.
 */

interface SessionEndTarget {
  queryClient: QueryClient
  router: AnyRouter
}

/**
 * 세션 종료가 손댈 인스턴스.
 *
 * 싱글턴(`lib/query-client` · `router`)을 직접 import 하지 않는 이유가 둘이다 — ① 공용 fetch
 * 래퍼의 401 처리는 React 밖에서 돌아 훅으로 받을 수 없고, ② 테스트는 라우터·QueryClient를
 * 매번 새로 만들므로 싱글턴을 붙잡으면 종료가 엉뚱한 인스턴스에서 일어난다.
 * 등록은 부팅(`main.tsx`)과 테스트 렌더(`test/test-utils.tsx`) 두 곳뿐이다.
 */
let target: SessionEndTarget | null = null

export function setSessionEndTarget(next: SessionEndTarget | null): void {
  target = next
}

/**
 * 쿼리 캐시와 회원 검색 조건을 비우고 `/login`으로 보낸다.
 *
 * ⚠ 무효화가 아니라 `clear()`인 것은 의도다 — 남겨 두면 로그아웃 뒤 뒤로 가기에서
 * `beforeLoad`가 캐시된 세션 응답으로 통과해 어드민 페이지가 다시 그려진다(US-4 AC2 위반).
 *
 * 회원 검색어는 탭 메모리 스토어에 있다 — 다음 로그인이 앞 사람의 검색어를 보지 않게 여기서 같이
 * 비운다(SPEC-FDH-294-admin-fe §3.1). 비우는 때는 화면을 옮긴 **뒤**다 — 회원 목록이 떠 있는 채로
 * 조건을 되돌리면 그 목록이 기본 조건으로 한 번 더 조회해, 끝난 세션으로 401을 또 받는다.
 */
export async function endSession(): Promise<void> {
  if (!target) return

  target.queryClient.clear()
  try {
    await target.router.navigate({ to: '/login' })
  } finally {
    useMemberSearchStore.getState().reset()
  }
}
