import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { cowatchExtensionId } from '@/lib/cowatch-extension'
import type { Language } from '@/lib/i18n'
import { renderApp } from '@/test/test-utils'

/**
 * 랜딩(/landing) 같이보기 확장 설치 링크(R8·R9 · 2026-10-15) — 크롬 웹 스토어의 「YRIS 같이보기」 상세로 새 탭에서 간다.
 * 주소는 설치 안내 화면과 같은 `storeUrl()`(확장 ID로 조립)이고, 자리는 같이보기 챕터 CTA 줄과 마무리 같이보기
 * 갈래의 CTA 옆(조건 글자 자리) 두 곳이다(R10 K3 — 챕터 안 시작 3단계의 글자 링크는 단계와 함께 걷었다).
 * 글자 앞에 크롬 웹 스토어 아이콘(장식)이 붙는다.
 */

const STORE_HREF = () =>
  `https://chromewebstore.google.com/detail/${cowatchExtensionId()}`

const STORE_LINK: Record<Language, string> = {
  ko: 'PC 크롬에 확장 설치 (새 탭에서 열림)',
  en: 'Install on desktop Chrome (opens in a new tab)',
}

async function renderLanding(language: Language = 'ko') {
  await renderApp({ initialPath: '/landing', language })
  const regions = within(screen.getByRole('main')).getAllByRole('region')
  return function region(id: string): HTMLElement {
    const found = regions.find((item) => item.id === id)
    if (found === undefined) throw new Error(`#${id} 영역이 없다`)
    return found
  }
}

describe('랜딩 같이보기 확장 설치 링크', () => {
  it('같이보기 챕터에는 CTA 줄 한 곳에만 「PC 크롬에 확장 설치」 링크가 「같이 볼 방 찾기」 옆에 서고, 확장 ID가 든 크롬 웹 스토어 상세 주소를 공유 꼬리표 없이 새 탭으로 연다', async () => {
    const region = await renderLanding()
    const cowatch = region('cowatch')

    const links = within(cowatch).getAllByRole('link', {
      name: STORE_LINK.ko,
    })

    expect(cowatchExtensionId()).toMatch(/^[a-p]{32}$/)
    expect(links).toHaveLength(1)
    const [link] = links
    expect(link?.parentElement).toContainElement(
      within(cowatch).getByRole('link', { name: '같이 볼 방 찾기' }),
    )
    expect(link).toHaveAttribute('href', STORE_HREF())
    expect(link?.getAttribute('href')).not.toMatch(/utm_|\?/)
    expect(link).toHaveAttribute('target', '_blank')
    expect(link?.getAttribute('rel')?.split(' ')).toEqual(
      expect.arrayContaining(['noopener', 'noreferrer']),
    )
  })

  it('설치 링크 글자 앞에는 크롬 웹 스토어 아이콘이 장식 그림(alt 빈 값)으로 고정 크기 상자에 붙는다', async () => {
    const region = await renderLanding()

    const links = [
      ...within(region('cowatch')).getAllByRole('link', {
        name: STORE_LINK.ko,
      }),
      ...within(region('closing')).getAllByRole('link', {
        name: STORE_LINK.ko,
      }),
    ]

    expect(links).toHaveLength(2)
    for (const link of links) {
      const icon = link.querySelector('img')
      expect(icon).toHaveAttribute('src', '/images/chrome-web-store.png')
      expect(icon).toHaveAttribute('alt', '')
      expect(icon).toHaveClass('size-6')
      expect(link.firstElementChild).toBe(icon)
    }
  })

  it('마무리 같이보기 갈래는 조건 「PC 크롬에서」 자리에 설치 링크가 서고, 가이드 갈래·표지·가이드 챕터에는 설치 링크가 없다', async () => {
    const region = await renderLanding()
    const closing = region('closing')
    const cowatchChoice = within(closing).getByRole('article', {
      name: '같이보기',
    })
    const guideChoice = within(closing).getByRole('article', { name: '가이드' })

    const link = within(cowatchChoice).getByRole('link', {
      name: STORE_LINK.ko,
    })

    expect(link).toHaveAttribute('href', STORE_HREF())
    expect(link).toHaveAttribute('target', '_blank')
    // CTA 「같이보기 둘러보기」와 같은 줄에 선다.
    expect(link.parentElement).toContainElement(
      within(cowatchChoice).getByRole('link', { name: '같이보기 둘러보기' }),
    )
    expect(cowatchChoice).not.toHaveTextContent('PC 크롬에서')
    expect(
      within(guideChoice).queryByRole('link', { name: STORE_LINK.ko }),
    ).not.toBeInTheDocument()
    expect(guideChoice).not.toHaveTextContent('로그인 없이')
    for (const id of ['hero', 'guide']) {
      expect(
        within(region(id)).queryByRole('link', { name: STORE_LINK.ko }),
      ).not.toBeInTheDocument()
    }
  })

  it('영어 화면은 「Install on desktop Chrome」으로 같은 주소를 새 탭으로 연다', async () => {
    const region = await renderLanding('en')

    const links = within(region('cowatch')).getAllByRole('link', {
      name: STORE_LINK.en,
    })

    expect(links).toHaveLength(1)
    for (const link of links) {
      expect(link).toHaveAttribute('href', STORE_HREF())
      expect(link).toHaveAttribute('target', '_blank')
    }
  })
})
