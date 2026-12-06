import type { QueryClient } from '@tanstack/react-query'
import { clearCreateDraft } from '@/lib/cowatch-create-draft'
import { clearLoginReturn } from '@/lib/login-return'
import { readingHistoryAdapter } from '@/lib/reading-history'
import { clearRecallMemos } from '@/lib/recall-session'
import { clearStoredNamespace } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 로그아웃·탈퇴의 로컬 정리 — 삭제 대상 전량은 SPEC-FDH-28-auth-fe §5 소유표다(케이스 21·22).
 *
 * **서버 요청이 실패해도 이 정리는 그대로 수행한다**(§2 · C-4 · 케이스 23): 이 브라우저에 잔존을
 * 남기지 않는 쪽이 우선이고, 남은 서버 세션은 활성 검사·블랙리스트가 닫는다. 반대로 하면
 * 네트워크가 끊긴 공용 PC에서 로그아웃이 아무것도 지우지 못한다.
 *
 * `queryClient.clear()`가 함께 있는 이유: `['users','me']` 캐시에 이름·이메일·사진이 그대로
 * 남아 있으면 localStorage만 비워 봐야 다음 사용자가 같은 탭에서 전 사용자의 정보를 본다.
 */
export function clearLocalSession(queryClient: QueryClient): void {
  useAuthStore.getState().clear()
  clearStoredNamespace()
  // 어댑터 도착으로 STUB(FDH-106) 회수(2026-07-30) — 지금 어댑터는 무메모리라 위의 접두사 일괄
  // 삭제와 중복이지만, 어댑터가 메모리 상태를 들게 되는 순간 저장소만 비워서는 부족해진다.
  readingHistoryAdapter.clear()
  // 회차 추론 대화 메모는 탭 sessionStorage라 위 접두사 일괄 삭제(localStorage)가 닿지 않는다 —
  // 남으면 다음 사용자가 같은 탭에서 지난 사용자의 발화 원문을 되살린다(SPEC-FDH-112-web §2.9 1).
  clearRecallMemos()
  // 복귀 기록·같이보기 만들기 입력값은 세션 저장소에 있어 접두사 일괄 삭제가 닿지 않는다 — 남으면
  // 다음 로그인이 지난 사용자가 가려던 자리로 끌려가고, 지난 사용자의 입력이 폼에 되살아난다.
  clearLoginReturn()
  clearCreateDraft()
  queryClient.clear()
}
