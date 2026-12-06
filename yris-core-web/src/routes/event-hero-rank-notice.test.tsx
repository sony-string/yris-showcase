import { describe, expect, it } from 'vitest'
import { act, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { STORAGE_KEYS } from '@/lib/storage'
import ko from '@/locales/ko.json'
import { renderApp } from '@/test/test-utils'
import type { HeroRankSaved } from './-event/hero-rank/hero-rank-records'

/**
 * 「히어로 협회 등급 판정」의 설문 공지(GitHub #237) — 이벤트로 바로 들어온 사람도 설문을 보게 표지·결과에서
 * 기다림 없이 바로 띄우고, 시험 중에는 숨긴다.
 */

const PATH = '/event/hero-rank'

/** 방문 기록에 담긴 내 결과 — 뒤로가기·새로고침으로 돌아온 경우처럼 결과 화면부터 그린다. */
const SAVED: HeroRankSaved = {
  records: {
    punch: { hits: 120, points: 15 },
    reaction: { averageMs: 260, points: 15 },
    jump: { meters: 4.2, points: 15 },
    side: { steps: 40, points: 15 },
    written: { correct: 4, points: 16 },
  },
  name: '',
}

function queryNotice() {
  return screen.queryByRole('complementary', { name: '공지' })
}

function findNotice() {
  return screen.findByRole('complementary', { name: '공지' })
}

describe('히어로 협회 등급 판정 — 설문 공지', () => {
  it('표지에서는 들어오자마자 설문 공지가 뜨고, 시험을 시작하면 숨는다 — 숨긴 것은 닫은 것으로 치지 않는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: PATH })

    expect(await findNotice()).toHaveAttribute(
      'data-notice-snackbar',
      'floating',
    )

    await user.click(
      screen.getByRole('button', { name: ko['event.heroRank.intro.start'] }),
    )
    expect(
      screen.getByRole('region', { name: ko['event.heroRank.punch.title'] }),
    ).toBeInTheDocument()
    expect(queryNotice()).not.toBeInTheDocument()
    expect(
      window.localStorage.getItem(STORAGE_KEYS.noticeSnackbarDismissed),
    ).toBeNull()
  })

  it('결과 화면에서는 결과가 나오자마자 설문 공지가 뜬다', async () => {
    // 다른 화면에서 결과가 담긴 방문 기록으로 돌아온다 — 결과 화면부터 그린다.
    const { router } = await renderApp({ initialPath: '/event/watch-type' })
    await act(() =>
      router.navigate({
        to: PATH,
        state: (previous) => ({ ...previous, heroRankResult: SAVED }),
      }),
    )
    expect(
      await screen.findByRole('button', {
        name: ko['event.heroRank.result.retry'],
      }),
    ).toBeInTheDocument()

    expect(await findNotice()).toBeInTheDocument()
  })
})
