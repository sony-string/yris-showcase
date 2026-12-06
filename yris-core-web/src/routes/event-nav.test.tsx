import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { QueryClient } from '@tanstack/react-query'
import { http, HttpResponse } from 'msw'
import { eventListQueryOptions } from '@/api/event-list'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 헤더 「이벤트」 칸(GitHub #179 · Figma 5590:2 PC 헤더 · 5591:292 휴대폰 메뉴 펼침).
 *
 * N 배지는 낭독에서 빼고 링크·햄버거 이름이 「새 이벤트 있음」을 알린다 — 그래서 배지 유무를 이름으로 본다.
 * 네비는 휴대폰에서도 DOM 한 벌이라(CSS로만 접는다) 배치 분기 없이 같은 링크를 본다.
 */

function givenEventList(hasNew: boolean) {
  server.use(
    http.get('*/v1/event-list', () =>
      HttpResponse.json({
        hasNew,
        items: [
          {
            bannerId: 1,
            imagePcUrl: 'https://asset.yris.test/main-banner/1/pc.img',
            imageMobileUrl: 'https://asset.yris.test/main-banner/1/mobile.img',
            linkUrl: '/event/tierlists',
            title: '티어표',
            description: null,
            ctaLabel: null,
            isNew: hasNew,
          },
        ],
      }),
    ),
  )
}

/** 헤더의 이벤트 목록 조회가 끝날 때까지 — 끝난 뒤에도 배지가 없는지 봐야 「아직」과 「없음」이 갈린다. */
async function settledEventList(queryClient: QueryClient) {
  await waitFor(() =>
    expect(
      queryClient.getQueryState(eventListQueryOptions().queryKey)?.status,
    ).not.toBe('pending'),
  )
}

function navigation() {
  return within(screen.getByRole('banner')).getByRole('navigation')
}

describe('헤더 「이벤트」 칸', () => {
  it('헤더 네비는 메인 · 애니 가이드 · 같이보기 · 이벤트 4칸이고 이벤트는 /event로 간다', async () => {
    givenEventList(false)
    const { queryClient } = await renderApp({ initialPath: '/' })
    await settledEventList(queryClient)

    const nav = within(navigation())
    const events = nav.getByRole('link', { name: ko['nav.events'] })
    expect(nav.getAllByRole('link')).toEqual([
      nav.getByRole('link', { name: ko['nav.main'] }),
      nav.getByRole('link', { name: ko['nav.animeGuide'] }),
      nav.getByRole('link', { name: ko['nav.cowatch'] }),
      events,
    ])
    expect(events).toHaveAttribute('href', '/event')
  })

  it('네비 이벤트를 누르면 이벤트 목록으로 이동한다', async () => {
    const user = userEvent.setup()
    givenEventList(false)
    const { router, queryClient } = await renderApp({ initialPath: '/' })
    await settledEventList(queryClient)

    await user.click(
      within(navigation()).getByRole('link', { name: ko['nav.events'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/event'))
  })

  it.each(['/event', '/event/tierlists'])(
    '%s에서는 「이벤트」 칸이 활성이다',
    async (path) => {
      givenEventList(false)
      const { queryClient } = await renderApp({ initialPath: path })
      await settledEventList(queryClient)

      const nav = within(navigation())
      expect(nav.getByRole('link', { name: ko['nav.events'] })).toHaveAttribute(
        'aria-current',
        'page',
      )
      expect(
        nav.getByRole('link', { name: ko['nav.main'] }),
      ).not.toHaveAttribute('aria-current')
    },
  )

  it('메인에서는 「이벤트」 칸이 활성이 아니다', async () => {
    givenEventList(false)
    const { queryClient } = await renderApp({ initialPath: '/' })
    await settledEventList(queryClient)

    expect(
      within(navigation()).getByRole('link', { name: ko['nav.events'] }),
    ).not.toHaveAttribute('aria-current')
  })

  it('NEW 카드가 있으면 「이벤트」 칸에 N 배지가 붙고 링크 이름이 새 이벤트가 있다고 알린다', async () => {
    givenEventList(true)
    await renderApp({ initialPath: '/' })

    const events = await within(navigation()).findByRole('link', {
      name: ko['nav.eventsNew'],
    })
    expect(within(events).getByText(ko['nav.newBadge'])).toHaveAttribute(
      'aria-hidden',
      'true',
    )
  })

  it('NEW 카드가 없으면 배지 없이 칸만 있다', async () => {
    givenEventList(false)
    const { queryClient } = await renderApp({ initialPath: '/' })
    await settledEventList(queryClient)

    const events = within(navigation()).getByRole('link', {
      name: ko['nav.events'],
    })
    expect(
      within(events).queryByText(ko['nav.newBadge']),
    ).not.toBeInTheDocument()
  })

  it('이벤트 목록 조회가 실패하면 배지 없이 칸만 있다', async () => {
    server.use(
      http.get(
        '*/v1/event-list',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    const { queryClient } = await renderApp({ initialPath: '/' })
    await settledEventList(queryClient)

    const events = within(navigation()).getByRole('link', {
      name: ko['nav.events'],
    })
    expect(
      within(events).queryByText(ko['nav.newBadge']),
    ).not.toBeInTheDocument()
  })

  it('조회 응답이 오기 전에는 배지 없이 칸만 있다', async () => {
    server.use(http.get('*/v1/event-list', () => new Promise<never>(() => {})))
    await renderApp({ initialPath: '/' })

    expect(
      within(navigation()).getByRole('link', { name: ko['nav.events'] }),
    ).toBeInTheDocument()
  })

  it('영어 화면에서는 칸 이름이 Events다', async () => {
    givenEventList(true)
    await renderApp({ initialPath: '/', language: 'en' })

    expect(
      await within(navigation()).findByRole('link', {
        name: en['nav.eventsNew'],
      }),
    ).toHaveTextContent(en['nav.events'])
  })
})

describe('휴대폰 햄버거 — 새 이벤트 점', () => {
  it('NEW 카드가 있으면 접힌 햄버거에 점이 붙고, 펼치면 점 대신 「이벤트」 줄에 N이 보인다', async () => {
    const user = userEvent.setup()
    givenEventList(true)
    await renderApp({ initialPath: '/' })

    const menu = await screen.findByRole('button', {
      name: ko['nav.menuNewEvents'],
    })
    expect(within(menu).getByTestId('menu-new-dot')).toBeInTheDocument()

    await user.click(menu)

    expect(menu).toHaveAttribute('aria-expanded', 'true')
    expect(menu).toHaveAccessibleName(ko['nav.menu'])
    expect(within(menu).queryByTestId('menu-new-dot')).not.toBeInTheDocument()
    const events = within(navigation()).getByRole('link', {
      name: ko['nav.eventsNew'],
    })
    expect(within(events).getByText(ko['nav.newBadge'])).toBeInTheDocument()
  })

  it('NEW 카드가 없으면 햄버거에 점이 없다', async () => {
    givenEventList(false)
    const { queryClient } = await renderApp({ initialPath: '/' })
    await settledEventList(queryClient)

    const menu = screen.getByRole('button', { name: ko['nav.menu'] })
    expect(within(menu).queryByTestId('menu-new-dot')).not.toBeInTheDocument()
  })
})
