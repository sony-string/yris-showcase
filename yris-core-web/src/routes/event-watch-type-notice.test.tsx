import { describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { QueryClient } from '@tanstack/react-query'
import { STORAGE_KEYS } from '@/lib/storage'
import ko from '@/locales/ko.json'
import { renderApp } from '@/test/test-utils'

/**
 * 「내 애니 시청 유형」의 설문 공지(GitHub #237) — 문항·분석 중에는 숨기고, 표지·내 결과·친구 결과(공유로 들어온
 * 사람)는 기다림 없이 바로 띄운다. PC는 오른쪽 아래, 폰은 셸 기본 자리다.
 */

const RESULT_PATH = '/event/watch-type/afterglow-keeper'

/** 폰 셸 기본 자리(좌우 16·아래 76)와 PC 오른쪽 아래 24 — jsdom은 배치를 하지 않아 자리 클래스로 본다. */
const RIGHT_PLACEMENT = ['inset-x-4', 'bottom-19', 'sm:right-6', 'sm:bottom-6']

function queryNotice() {
  return screen.queryByRole('complementary', { name: '공지' })
}

function findNotice() {
  return screen.findByRole('complementary', { name: '공지' })
}

/** 공지 조회가 끝났는가 — 「안 뜬다」를 단언하기 전에 응답을 기다려 거짓 초록을 막는다. */
async function waitForNoticeResponse(queryClient: QueryClient) {
  await waitFor(() =>
    expect(queryClient.getQueryState(['notice-snackbar'])?.status).toBe(
      'success',
    ),
  )
}

describe('내 애니 시청 유형 — 설문 공지', () => {
  it('문항을 푸는 동안에는 설문 공지가 뜨지 않는다', async () => {
    const user = userEvent.setup()
    const { queryClient } = await renderApp({
      initialPath: '/event/watch-type',
    })
    await waitForNoticeResponse(queryClient)

    await user.click(
      screen.getByRole('button', { name: ko['event.watchType.intro.start'] }),
    )
    expect(screen.getByText('1 / 12')).toBeInTheDocument()

    expect(queryNotice()).not.toBeInTheDocument()
  })

  it('표지는 「시작하기」가 공지 자리에 걸려 있는지 보지 않고 들어오자마자 설문 공지를 띄우고, PC는 오른쪽 아래·폰은 셸 기본 자리에 둔다', async () => {
    await renderApp({ initialPath: '/event/watch-type' })

    expect(await findNotice()).toHaveClass(...RIGHT_PLACEMENT)
  })

  it('내 결과 화면도 친구 결과 화면도 들어오자마자 오른쪽 아래 자리에 설문 공지가 뜬다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.eventWatchType, 'afterglow-keeper')
    const mine = await renderApp({ initialPath: RESULT_PATH })
    expect(await findNotice()).toHaveClass(...RIGHT_PLACEMENT)
    mine.unmount()

    window.localStorage.removeItem(STORAGE_KEYS.eventWatchType)
    await renderApp({ initialPath: RESULT_PATH })
    expect(await findNotice()).toHaveClass(...RIGHT_PLACEMENT)
  })
})
