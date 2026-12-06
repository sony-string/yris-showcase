import { authSearchSchema } from '@/schemas/auth-search'
import { useAuthModalStore } from '@/stores/auth-modal-store'

/**
 * 가이드를 내려 읽는 스크롤 판정 — 비회원 로그인 창(FDH-28 SD-1)과 챗봇 첫 강조(SPEC-FDH-306)가 같이 쓴다.
 * 작품 목록을 어디까지 내려 봤나 재는 방문 분석(`use-anime-list-scroll-tracking.ts`)도 같은 판정을 쓴다.
 *
 * 사용자가 휠·터치·키·클릭으로 움직인 뒤의 스크롤만 센다. 그 전의 스크롤(뒤로 가기의 스크롤 복원)은 내려
 * 읽은 것이 아니다.
 *
 * 다른 모달이 떠 있는 동안에는 세지 않고, 닫힌 뒤 첫 스크롤도 건너뛴다. Astryx `Dialog`의 스크롤 잠금은
 * 본문을 고정했다 풀면서 원래 자리로 스크롤을 되돌리는데, 그건 내려 읽은 것이 아니다. 모달 둘이 겹치면
 * 나중에 닫히는 쪽이 잠긴 상태를 되살리는 문제도 있다.
 *
 * @param readSearch 지금 주소의 search — 동의·오류 착지 모달은 주소로 뜬다
 * @param onScroll 센 스크롤마다 부른다
 * @return 감시를 거두는 함수
 */
export function watchReadingScroll(
  readSearch: () => unknown,
  onScroll: () => void,
): () => void {
  let hasUserInput = false
  let isRestoringFromModal = false
  function handleUserInput() {
    hasUserInput = true
  }
  function handleScroll() {
    if (isOtherModalOpen(readSearch())) {
      isRestoringFromModal = true
      return
    }
    if (isRestoringFromModal) {
      isRestoringFromModal = false
      return
    }
    if (hasUserInput) onScroll()
  }

  for (const type of USER_INPUT_EVENTS) {
    window.addEventListener(type, handleUserInput, {
      capture: true,
      passive: true,
    })
  }
  window.addEventListener('scroll', handleScroll, { passive: true })
  return () => {
    for (const type of USER_INPUT_EVENTS) {
      window.removeEventListener(type, handleUserInput, { capture: true })
    }
    window.removeEventListener('scroll', handleScroll)
  }
}

/** 지금 스크롤이 페이지의 어디쯤인가 — 맨 위가 0, 끝까지 내린 자리가 1이다. 내릴 거리가 없는 페이지는 0이다. */
export function scrollProgress(): number {
  const max = document.documentElement.scrollHeight - window.innerHeight
  return max > 0 ? window.scrollY / max : 0
}

/** 사용자가 직접 화면을 움직였다고 보는 입력. */
const USER_INPUT_EVENTS = [
  'wheel',
  'touchstart',
  'keydown',
  'pointerdown',
] as const

/** 동의·오류 착지 모달, 손으로 연 로그인 창, 그 밖의 모달 대화 상자가 떠 있는가. */
function isOtherModalOpen(search: unknown): boolean {
  if (authSearchSchema.parse(search).auth !== undefined) return true
  if (useAuthModalStore.getState().isManuallyOpened) return true
  return document.querySelector('dialog[open], [aria-modal="true"]') !== null
}
