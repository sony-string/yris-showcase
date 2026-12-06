import { useNoticeSnackbar } from '@/hooks/use-notice-snackbar'
import { useNoticeSnackbarStore } from '@/stores/notice-snackbar-store'

/**
 * 설문 공지 카드(GitHub #237)가 뜨는 동안 페이지 맨 아래에 두는 빈자리(152) — 끝까지 내리면 출처 줄·공유 카드가
 * 카드 위로 올라와 가려지지 않는다. 화면이 카드를 띄우게 걸었고(`useEventNoticeSnackbar`) 띄울 공지가 있을 때만
 * 그린다 — 공지를 닫거나 어드민이 끄면, 문항·게임 중이면 사라진다. 결과의 3초 지연 동안에도 미리 서 있다(맨 아래라
 * 보이는 자리는 움직이지 않는다).
 */
export function EventNoticeRoom() {
  const { notice } = useNoticeSnackbar()
  const isFloating = useNoticeSnackbarStore(
    (state) => state.modeStack.at(-1)?.options.mode === 'floating',
  )

  if (notice === null || !isFloating) return null
  return <div aria-hidden="true" className="h-38 shrink-0" />
}
