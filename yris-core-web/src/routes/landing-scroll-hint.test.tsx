import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen } from '@testing-library/react'
import { setMatchingMediaQueries } from '@/test/match-media'
import { renderApp } from '@/test/test-utils'
import { LANDING_NARROW_QUERY } from '@/lib/landing-layout'

/**
 * 랜딩 아래 스크롤 힌트(PRD-FDH-351) — 모바일 삼성 인터넷은 스크롤하면 아래 가운데에 자체 「맨 위로」 버튼을
 * 띄우므로 아래로 버튼은 맨 위에서만 보인다(SD-7). jsdom은 레이아웃이 없어 문서 높이·스크롤 위치를 직접 둔다.
 */

const SAMSUNG_INTERNET_UA =
  'Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/28.0 Chrome/130.0.0.0 Mobile Safari/537.36'
const CHROME_MOBILE_UA =
  'Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36'

function scrollPageTo(top: number) {
  vi.spyOn(window, 'scrollY', 'get').mockReturnValue(top)
  act(() => {
    window.dispatchEvent(new Event('scroll'))
  })
}

async function renderMobileLanding(userAgent: string) {
  vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(userAgent)
  setMatchingMediaQueries([LANDING_NARROW_QUERY])
  await renderApp({ initialPath: '/landing' })
  const button = screen.getByRole('button', { name: '아래로 더 보기' })
  return { button, shade: button.previousElementSibling }
}

beforeEach(() => {
  // 아래에 더 볼 내용이 남은 페이지로 둔다.
  vi.spyOn(document.documentElement, 'scrollHeight', 'get').mockReturnValue(
    5000,
  )
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('랜딩 스크롤 힌트 — 모바일 삼성 인터넷', () => {
  it('모바일 삼성 인터넷으로 랜딩 맨 위에서 스크롤을 내리기 시작하면 아래로 버튼은 사라지고 그늘은 남으며, 맨 위로 돌아오면 버튼이 다시 보인다', async () => {
    const { button, shade } = await renderMobileLanding(SAMSUNG_INTERNET_UA)

    expect(button).not.toHaveAttribute('inert')
    expect(button).not.toHaveClass('opacity-0')
    scrollPageTo(400)
    expect(button).toHaveAttribute('inert')
    expect(button).toHaveClass('opacity-0')
    expect(shade).not.toHaveClass('opacity-0')
    scrollPageTo(0)

    expect(button).not.toHaveAttribute('inert')
    expect(button).not.toHaveClass('opacity-0')
  })

  it('삼성 인터넷이 아닌 모바일 브라우저는 스크롤을 내려도 아래로 버튼이 남는다', async () => {
    const { button } = await renderMobileLanding(CHROME_MOBILE_UA)

    scrollPageTo(400)

    expect(button).not.toHaveAttribute('inert')
    expect(button).not.toHaveClass('opacity-0')
  })
})
