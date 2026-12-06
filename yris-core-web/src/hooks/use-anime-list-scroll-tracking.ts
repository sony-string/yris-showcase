import { useEffect } from 'react'
import { useRouter } from '@tanstack/react-router'
import { track, type ListScrollPercent } from '@/lib/analytics'
import { watchReadingScroll } from '@/lib/guide-scroll'

const MILESTONES: readonly ListScrollPercent[] = [25, 50, 75, 100]

/** 끝까지 내렸다고 보는 여유 — 모바일 브라우저는 스크롤 위치가 소수점이라 맨 끝에서도 1px 안팎 모자란다. */
const BOTTOM_SLACK_PX = 2

/**
 * 작품 목록을 어디까지 내려 봤나 — 페이지 길이의 25·50·75·100%가 화면에 들어오면 단계마다 한 번 보낸다.
 *
 * 화면 아래 끝이 닿은 자리로 잰다. 첫 화면에 보이는 만큼도 들어간다(Clarity 스크롤 지도·GA 기본 스크롤과 같은
 * 기준이라 숫자를 맞대 볼 수 있다). 사용자가 직접 움직인 스크롤만 센다 — 가이드에서 뒤로 와 스크롤이 되살아난
 * 자리, 회차 선택 창이 닫히며 되돌린 자리는 내려 본 것이 아니다(`watchReadingScroll`).
 *
 * 한 번 열람에 단계마다 한 번이다. 검색어를 바꿔 목록이 줄어도 다시 세지 않는다.
 */
export function useAnimeListScrollTracking(): void {
  const router = useRouter()

  useEffect(() => {
    const sent = new Set<ListScrollPercent>()
    return watchReadingScroll(
      () => router.state.location.search,
      () => {
        const pageHeight = document.documentElement.scrollHeight
        const viewedBottom = window.scrollY + window.innerHeight
        for (const percent of MILESTONES) {
          if (sent.has(percent)) continue
          const target =
            percent === 100
              ? pageHeight - BOTTOM_SLACK_PX
              : (pageHeight * percent) / 100
          if (viewedBottom < target) continue
          sent.add(percent)
          track('anime_list_scroll', { percent_scrolled: percent })
        }
      },
    )
  }, [router])
}
