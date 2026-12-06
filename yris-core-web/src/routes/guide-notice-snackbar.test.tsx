import { describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { guideAnime } from '@/mocks/handlers'
import {
  MOCK_NOTICE_SNACKBAR,
  setMockNoticeSnackbar,
} from '@/mocks/notice-snackbar'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 회차 가이드의 설문 공지(GitHub #237) — 화면 아래는 챗봇 입력바·첫 강조 말풍선·상담 버튼 자리라, 공지는 떠 있는
 * 카드 대신 본문 맨 위(가이드 히어로 위) 띠로 선다. 띠의 모양·닫힘은 `NoticeSnackbarHost.test.tsx`가 본다.
 */

const GUIDE = `/anime/${guideAnime.animeId}/guide/1/3`

const notices = () =>
  screen.queryAllByRole('complementary', { name: ko['noticeSnackbar.label'] })

/** 문서에서 앞에 있는가. */
function isBefore(first: Element, second: Element): boolean {
  return Boolean(
    first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING,
  )
}

async function openGuide() {
  const app = await renderApp({ initialPath: GUIDE })
  const hero = await screen.findByRole('heading', {
    level: 1,
    name: '장송의 프리렌',
  })
  return { ...app, hero }
}

describe('회차 가이드의 설문 공지', () => {
  it('설문 공지는 가이드 히어로 위에 띠로 서고, 떠 있는 카드는 띄우지 않는다', async () => {
    const { hero } = await openGuide()

    const band = await screen.findByRole('complementary', {
      name: ko['noticeSnackbar.label'],
    })
    expect(band).toHaveAttribute('data-notice-snackbar', 'band')
    expect(band).toHaveTextContent(MOCK_NOTICE_SNACKBAR.message)
    expect(isBefore(band, hero)).toBe(true)
    expect(notices()).toHaveLength(1)
  })

  it('어드민이 끄면(204) 띠도 카드도 없다', async () => {
    setMockNoticeSnackbar('off')
    const { queryClient } = await openGuide()

    await waitFor(() =>
      expect(queryClient.getQueryState(['notice-snackbar'])?.status).toBe(
        'success',
      ),
    )
    expect(notices()).toHaveLength(0)
  })

  it('가이드를 불러오지 못한 오류 화면에는 다른 화면처럼 떠 있는 카드로 뜬다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/guide', () =>
        HttpResponse.json({ title: 'boom', status: 500 }, { status: 500 }),
      ),
    )
    await renderApp({ initialPath: GUIDE })
    await screen.findByText(ko['error.boundary.title'])

    const card = await screen.findByRole('complementary', {
      name: ko['noticeSnackbar.label'],
    })
    expect(card).toHaveAttribute('data-notice-snackbar', 'floating')
  })
})
