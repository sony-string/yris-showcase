import { beforeAll, describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import { MOCK_NOTICE_SNACKBAR } from '@/mocks/notice-snackbar'
import { openChat } from '@/test/cowatch/chat-screen'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadCowatchRoutes } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 같이보기 웹 채팅 화면의 설문 공지(GitHub #237) — 휴대폰 배치는 채팅이 화면 전체를 덮어(사이트 헤더·푸터·상담 버튼
 * 숨김) 머리줄 아래 띠로, PC 배치는 다른 웹 화면과 같은 왼쪽 아래 카드로 뜬다. 카드의 자리(왼쪽 아래 24·폭 400)는
 * CSS라 화면 확인이 본다.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

const notices = () =>
  screen.getAllByRole('complementary', { name: ko['noticeSnackbar.label'] })

/** 문서에서 앞에 있는가. */
function isBefore(first: Element, second: Element): boolean {
  return Boolean(
    first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING,
  )
}

describe('같이보기 웹 채팅 화면의 설문 공지', () => {
  it('휴대폰 배치에서는 채팅 머리줄 바로 아래 띠로 서고, 채팅 목록은 그 아래다', async () => {
    setMatchingMediaQueries([PHONE_LAYOUT_QUERY])
    await openChat()
    const heading = await screen.findByRole('heading', {
      level: 1,
      name: /진격의 거인 2기 같이 봐요/,
    })

    const band = await screen.findByRole('complementary', {
      name: ko['noticeSnackbar.label'],
    })
    expect(band).toHaveAttribute('data-notice-snackbar', 'band')
    expect(band).toHaveTextContent(MOCK_NOTICE_SNACKBAR.message)
    expect(isBefore(heading, band)).toBe(true)
    expect(
      isBefore(band, screen.getByRole('log', { name: ko['panel.chat.list'] })),
    ).toBe(true)
    expect(notices()).toHaveLength(1)
  })

  it('PC 배치에서는 띠 없이 왼쪽 아래에 떠 있는 카드로 뜬다', async () => {
    await openChat()
    await screen.findByRole('log', { name: ko['panel.chat.list'] })

    const card = await screen.findByRole('complementary', {
      name: ko['noticeSnackbar.label'],
    })
    expect(card).toHaveAttribute('data-notice-snackbar', 'floating')
    expect(notices()).toHaveLength(1)
  })
})
