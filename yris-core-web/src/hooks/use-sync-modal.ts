import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { syncReadingHistory } from '@/api/reading-history'
import { isApiError } from '@/lib/api-client'
import {
  readingHistoryAdapter,
  type ReadingHistorySnapshot,
} from '@/lib/reading-history'
import { useAuthStore } from '@/stores/auth-store'
import type { SkippedItem } from '@/schemas/reading-history'
import type { SyncModalState } from '@/components/SyncModal'

/**
 * 동기화 모달의 판정과 진행 상태 (SPEC-FDH-121-progress-fe §2 · §3).
 *
 * **트리거는 상태다** — "로그인 상태이고 로컬에 항목이 있다"의 파생이지 "방금 로그인했는가"라는
 * 타이밍이 아니다(ARCH §5). 그래서 모달을 어떤 경로로 놓쳐도 다음 진입에서 다시 잡히고,
 * 별도 "봤음" 플래그를 저장할 필요가 없다.
 *
 * 서버 값과 비교하지 않는다 — 로컬에 하나라도 있으면 무조건 뜬다(US-3.1 · "값이 같으면 생략"
 * 분기는 없다). 비교하려면 병합 전에 서버 상태를 한 번 더 받아야 하는데, 그 왕복이 모달을
 * 늦추는 대가로 얻는 것이 "가끔 안 뜬다"뿐이다.
 */
export function useSyncModal() {
  const isLoggedIn = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
  const [state, setState] = useState<SyncModalState>('prompt')
  const [errorKey, setErrorKey] = useState<string | null>(null)
  const [canRetry, setCanRetry] = useState(true)
  const [skipped, setSkipped] = useState<SkippedItem[]>([])

  /**
   * 트리거 입력은 **렌더마다 저장소에서 다시 읽는다** — state로 복사해 두면 원천이 둘이 되고,
   * 삭제한 뒤에도 복사본이 남아 모달이 한 박자 더 서 있다. 비로그인이면 읽지도 않는다.
   */
  const snapshot = isLoggedIn ? readingHistoryAdapter.snapshot() : null

  const mutation = useMutation({
    mutationFn: (payload: ReadingHistorySnapshot) =>
      syncReadingHistory(payload),
    onSuccess: (result) => {
      setSkipped(result.skipped)
      setState('done')
    },
    onError: (error) => {
      // 400은 형식 위반이라 **전체 거부**이고 같은 스냅샷의 재전송은 결과가 같다 —
      // 재시도를 주면 사용자가 같은 실패를 반복할 뿐이다(케이스 20).
      const isRejected = isApiError(error) && error.status === 400
      setErrorKey(isRejected ? 'sync.error.unsupported' : 'sync.error.failed')
      setCanRetry(!isRejected)
    },
  })

  /**
   * 종료 정리 — **로컬 삭제는 여기 한 곳**이다(수락 종료·거부 확정이 같은 경로로 모인다).
   *
   * `localStorage`는 반응형이 아니라 삭제를 스스로 알리지 못한다. 재렌더는 아래 초기화가
   * 보장한다 — `setSkipped([])`는 매번 새 배열이라 참조가 반드시 달라진다. 이 줄을 지우면
   * 저장소는 비었는데 화면에 모달이 남는다.
   */
  function discardLocal() {
    readingHistoryAdapter.clear()
    setState('prompt')
    setErrorKey(null)
    setCanRetry(true)
    setSkipped([])
    mutation.reset()
  }

  return {
    isOpen: snapshot !== null,
    state,
    isSubmitting: mutation.isPending,
    errorKey,
    canRetry,
    skippedCount: skipped.length,

    onSubmit: () => {
      // 제출 중 재클릭을 여기서 막는다 — 버튼 비활성만으로는 키보드·연타 경합이 남는다.
      if (!snapshot || mutation.isPending) return
      setErrorKey(null)
      mutation.mutate(snapshot)
    },

    /**
     * 완료 화면의 이동 버튼. **로컬은 여기서 지운다 — 응답 직후가 아니다**(§5): 완료 화면이
     * 뜨기 전에 지우면 그 직전 새로고침에서 사용자가 무슨 일이 있었는지 알 길이 없다.
     */
    onFinish: discardLocal,

    /**
     * 닫기 요청(닫기 칩·ESC). 완료 상태에서는 이미 서버에 올라갔으므로 경고 없이 끝낸다 —
     * "읽음 표시가 사라집니다"는 그 시점에 거짓말이다.
     */
    onRequestClose: () => {
      if (state === 'done') {
        discardLocal()
        return
      }
      setState('closeWarn')
    },

    /** 거부 확정 — 로컬을 즉시 폐기한다(US-3.3). */
    onDiscard: discardLocal,

    onCancelClose: () => setState('prompt'),
  }
}
