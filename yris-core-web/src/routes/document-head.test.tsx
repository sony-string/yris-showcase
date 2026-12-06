import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { guideAnime } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 문서 머리 — 화면별 제목·검색 노출 표시. 검색엔진이 읽는 값이라 화면 문구가 아니라 머리 요소를 본다.
 */

const GUIDE = `/anime/${guideAnime.animeId}/guide`
const ORIGIN = 'http://localhost:3000'

function headLink(selector: string): string | null {
  return document.head.querySelector<HTMLLinkElement>(selector)?.href ?? null
}

function websiteData(): Record<string, unknown> | null {
  const text = document.head.querySelector(
    'script[type="application/ld+json"]',
  )?.textContent
  return text ? (JSON.parse(text) as Record<string, unknown>) : null
}

function hasNoindex(): boolean {
  return (
    document.head
      .querySelector('meta[name="robots"]')
      ?.getAttribute('content') === 'noindex'
  )
}

describe('가이드 화면', () => {
  it('제목은 작품명·회차·「요약·등장인물 (스포일러 없음)」이고 대표 주소와 언어판 주소를 단다', async () => {
    await renderApp({ initialPath: `${GUIDE}/1/3` })
    await screen.findByRole('button', {
      name: ko['guide.header.changeEpisode'],
    })

    await waitFor(() => {
      expect(document.title).toBe(
        '장송의 프리렌 3화 요약·등장인물 (스포일러 없음) | Yris(이리스)',
      )
    })
    const path = `${ORIGIN}${GUIDE}/1/3`
    expect(headLink('link[rel="canonical"]')).toBe(path)
    expect(headLink('link[hreflang="ko"]')).toBe(`${path}?lang=ko`)
    expect(headLink('link[hreflang="en"]')).toBe(`${path}?lang=en`)
    expect(headLink('link[hreflang="x-default"]')).toBe(path)
    expect(hasNoindex()).toBe(false)
  })

  it('두 번째 시즌부터는 제목에 시즌을 붙이고, 영어 화면은 영어 제목이다', async () => {
    await renderApp({ initialPath: `${GUIDE}/2/5`, language: 'en' })

    // 회차 번호는 표시 번호다 — 목은 시즌 2를 0화부터 적어 주소 (2, 5)가 4화다(SPEC-FDH-371-core-web).
    await waitFor(() => {
      expect(document.title).toBe(
        "Frieren: Beyond Journey's End Season 2 Episode 4 Recap & Characters (Spoiler-Free) | Yris",
      )
    })
  })

  it('lang이 붙은 주소로 들어오면 대표 주소에도 그 lang이 남고 다른 쿼리는 걷는다', async () => {
    await renderApp({ initialPath: `${GUIDE}/1/3?lang=ko&utm_source=x` })

    await waitFor(() => {
      expect(headLink('link[rel="canonical"]')).toBe(
        `${ORIGIN}${GUIDE}/1/3?lang=ko`,
      )
    })
  })

  it('준비 안 된 회차는 검색에서 빼고 대표 주소를 달지 않는다', async () => {
    await renderApp({
      initialPath: `/anime/${guideAnime.notReadyId}/guide/1/3`,
    })
    await screen.findByText(ko['guide.notReady.title'])

    await waitFor(() => expect(hasNoindex()).toBe(true))
    expect(headLink('link[rel="canonical"]')).toBeNull()
  })
})

describe('그 밖의 화면', () => {
  it('메인은 사이트 기본 제목·설명이고 검색에 내보낸다', async () => {
    await renderApp({ initialPath: '/' })

    await waitFor(() => {
      expect(document.title).toBe(ko['meta.siteTitle'])
    })
    expect(
      document.head
        .querySelector('meta[name="description"]')
        ?.getAttribute('content'),
    ).toBe(ko['meta.siteDescription'])
    expect(hasNoindex()).toBe(false)
  })

  it('메인은 사이트 이름 정보(이름 Yris, 다른 이름 이리스)를 싣고 다른 화면으로 옮기면 걷는다', async () => {
    const { router } = await renderApp({ initialPath: '/' })

    await waitFor(() => expect(websiteData()).not.toBeNull())
    expect(websiteData()).toMatchObject({
      '@type': 'WebSite',
      name: 'Yris',
      alternateName: ['이리스'],
      url: `${ORIGIN}/`,
    })

    await router.navigate({ to: '/anime' })

    await waitFor(() => {
      expect(document.title).toBe(
        `${ko['meta.animeList.title']} | ${ko['meta.siteName']}`,
      )
    })
    expect(websiteData()).toBeNull()
  })

  it('소개 페이지는 랜딩 제목·설명이고 대표 주소를 달아 검색에 내보낸다', async () => {
    await renderApp({ initialPath: '/landing' })

    await waitFor(() => {
      expect(document.title).toBe(
        `${ko['meta.landing.title']} | ${ko['meta.siteName']}`,
      )
    })
    expect(
      document.head
        .querySelector('meta[name="description"]')
        ?.getAttribute('content'),
    ).toBe(ko['meta.landing.description'])
    expect(headLink('link[rel="canonical"]')).toBe(`${ORIGIN}/landing`)
    expect(hasNoindex()).toBe(false)
  })

  it('없는 주소는 「페이지를 찾을 수 없어요」이고 검색에서 뺀다', async () => {
    await renderApp({ initialPath: '/nope' })

    await waitFor(() => {
      expect(document.title).toBe(
        `${ko['meta.notFound.title']} | ${ko['meta.siteName']}`,
      )
    })
    expect(hasNoindex()).toBe(true)
  })

  it('검색에 내보내는 화면으로 옮기면 앞 화면의 검색 제외 표시가 걷힌다', async () => {
    const { router } = await renderApp({ initialPath: '/nope' })
    await waitFor(() => expect(hasNoindex()).toBe(true))

    await router.navigate({ to: '/anime' })

    await waitFor(() => {
      expect(document.title).toBe(
        `${ko['meta.animeList.title']} | ${ko['meta.siteName']}`,
      )
    })
    expect(hasNoindex()).toBe(false)
  })
})

describe('검색 진입 언어', () => {
  it('언어를 직접 고르면 주소의 lang을 지운다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/anime?lang=en' })
    await screen.findAllByRole('article')

    await user.selectOptions(
      within(screen.getByRole('banner')).getByRole('combobox', {
        name: ko['nav.language'],
      }),
      'en',
    )

    await waitFor(() => {
      expect(router.state.location.searchStr).not.toContain('lang=')
    })
    // 지운 뒤에는 화면 안 링크도 `lang`을 이어 붙이지 않는다.
    expect(
      within(screen.getByRole('banner')).getByRole('link', {
        name: en['nav.main'],
      }),
    ).toHaveAttribute('href', '/')
  })

  it('lang으로 들어온 탭에서는 화면 안 링크가 그 lang을 이어 붙인다', async () => {
    await renderApp({ initialPath: '/anime?lang=ko' })
    await screen.findAllByRole('article')

    const header = within(screen.getByRole('banner'))
    expect(header.getByRole('link', { name: ko['nav.main'] })).toHaveAttribute(
      'href',
      '/?lang=ko',
    )
    expect(
      header.getByRole('link', { name: ko['nav.cowatch'] }),
    ).toHaveAttribute('href', '/cowatch?lang=ko')
  })

  it('lang으로 들어온 탭에서 다른 화면으로 옮겨도 주소에 lang이 남는다', async () => {
    const { router } = await renderApp({ initialPath: '/anime?lang=ko' })
    await screen.findAllByRole('article')

    await router.navigate({ to: '/cowatch' })

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/cowatch')
    })
    expect(router.state.location.searchStr).toBe('?lang=ko')
  })

  it('lang 없이 들어온 탭의 링크에는 lang을 붙이지 않는다', async () => {
    await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')

    expect(
      within(screen.getByRole('banner')).getByRole('link', {
        name: ko['nav.main'],
      }),
    ).toHaveAttribute('href', '/')
  })
})
