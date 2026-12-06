import { useEffect } from 'react'
import { useRouter } from '@tanstack/react-router'
import { scrollProgress, watchReadingScroll } from '@/lib/guide-scroll'
import { saveLoginReturn } from '@/lib/login-return'
import { closeIfOpenedBy, useAuthModalStore } from '@/stores/auth-modal-store'
import { useAuthStore } from '@/stores/auth-store'

/** 로그인 창을 띄우는 스크롤 진행률 — 맨 위가 0, 끝까지 내린 자리가 1이다. */
export const GUIDE_LOGIN_SCROLL_PROGRESS = 0.35

/**
 * 비회원이 가이드를 페이지의 35%까지 내려 읽으면 로그인 창을 띄운다 — 회차 화면마다 한 번이다.
 *
 * 열람을 막는 장치가 아니다. 창은 닫을 수 있고, 닫으면 그 회차에서는 다시 뜨지 않는다. 로그인하면 이
 * 회차로 돌아온다(복귀 기록).
 *
 * 진행률은 사용자가 내려 읽은 스크롤에서만 본다 — 사용자 입력 뒤의 스크롤만 세고, 다른 모달이 떠 있는
 * 동안과 닫힌 뒤 첫 스크롤은 세지 않는다(`watchReadingScroll`).
 *
 * 창이 떠 있는 채 회차를 떠나면(뒤로 가기) 창을 닫는다 — 창은 셸에 있어서 그대로 두면 다음 화면까지
 * 따라간다.
 *
 * @param pageKey 회차가 바뀌면 바뀌는 값 — 바뀌면 새 회차에서 다시 본다
 */
export function useGuideScrollLogin(pageKey: string): void {
  const router = useRouter()
  const isAnonymous = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken === null,
  )

  useEffect(() => {
    if (!isAnonymous) return

    const stop = watchReadingScroll(
      () => router.state.location.search,
      () => {
        if (scrollProgress() < GUIDE_LOGIN_SCROLL_PROGRESS) return
        stop()
        saveLoginReturn(router.state.location.href)
        useAuthModalStore
          .getState()
          .open({ context: 'guide', entry: 'guide_scroll' })
      },
    )
    return () => {
      stop()
      closeIfOpenedBy('guide')
    }
  }, [isAnonymous, pageKey, router])
}
