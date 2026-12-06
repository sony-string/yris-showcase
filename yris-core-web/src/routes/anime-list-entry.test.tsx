import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { UserEvent } from '@testing-library/user-event'
import { setMockSignedIn } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { animeListQueryOptions } from '@/api/anime'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 작품 목록 진입 경로와 미리 불러오기 — 랜딩 포스터·문의 양식 작품 검색만 `X-Yris-Entry`로 표시하고,
 * 홈·작품 목록·랜딩은 마우스 올림만으로 데이터를 받지 않는다.
 */

interface Call {
  path: string
  search: string
  entry: string | null
  authorization: string | null
}

const calls: Call[] = []

beforeEach(() => {
  calls.length = 0
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (url.pathname !== '/v1/anime' && url.pathname !== '/v1/main') return
    calls.push({
      path: url.pathname,
      search: url.search,
      entry: request.headers.get('X-Yris-Entry'),
      authorization: request.headers.get('Authorization'),
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function callsTo(path: '/v1/anime' | '/v1/main'): Call[] {
  return calls.filter((call) => call.path === path)
}

/** 링크에 마우스만 올리고 미리 불러오기 대기(50ms)보다 오래 기다린다. */
async function hoverOnly(user: UserEvent, link: HTMLElement) {
  await user.hover(link)
  await act(() => new Promise((resolve) => setTimeout(resolve, 150)))
  await user.unhover(link)
}

function navLink(name: string): HTMLElement {
  return within(screen.getByRole('banner')).getByRole('link', { name })
}

describe('홈·작품 목록·랜딩도 미리 불러오지 않는다', () => {
  it('네비 「홈」', async () => {
    useAuthStore.getState().clear()
    const { router } = await renderApp({
      initialPath: '/anime',
      defaultPreload: 'intent',
    })
    const user = userEvent.setup()
    const home = (
      await within(screen.getByRole('banner')).findAllByRole('link')
    ).find((link) => link.getAttribute('href') === '/')
    expect(home).toBeDefined()
    calls.length = 0

    await hoverOnly(user, home as HTMLElement)
    expect(callsTo('/v1/main')).toHaveLength(0)

    await user.click(home as HTMLElement)
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
    await waitFor(() => expect(callsTo('/v1/main')).toHaveLength(1))
  })

  it('네비 「작품 목록」', async () => {
    useAuthStore.getState().clear()
    const { router } = await renderApp({
      initialPath: '/',
      defaultPreload: 'intent',
    })
    const user = userEvent.setup()
    const animeLink = (
      await within(screen.getByRole('banner')).findAllByRole('link')
    ).find((link) => link.getAttribute('href') === '/anime')
    expect(animeLink).toBeDefined()
    calls.length = 0

    await hoverOnly(user, animeLink as HTMLElement)
    expect(callsTo('/v1/anime')).toHaveLength(0)

    await user.click(animeLink as HTMLElement)
    await waitFor(() => expect(router.state.location.pathname).toBe('/anime'))
    await waitFor(() => expect(callsTo('/v1/anime')).toHaveLength(1))
  })

  it('랜딩 CTA', async () => {
    useAuthStore.getState().clear()
    const { router, queryClient } = await renderApp({
      initialPath: '/landing',
      defaultPreload: 'intent',
    })
    const user = userEvent.setup()
    const cta = (await screen.findAllByRole('link')).find(
      (link) =>
        link.getAttribute('href') === '/anime' &&
        !within(screen.getByRole('banner'))
          .queryAllByRole('link')
          .includes(link),
    )
    expect(cta).toBeDefined()
    await waitFor(() => expect(callsTo('/v1/anime')).toHaveLength(1))
    // 포스터가 받아 둔 목록은 작품 목록과 같은 키다 — 비워야 마우스 올림의 요청 여부가 보인다.
    queryClient.clear()
    calls.length = 0

    await hoverOnly(user, cta as HTMLElement)
    expect(callsTo('/v1/anime')).toHaveLength(0)

    await user.click(cta as HTMLElement)
    await waitFor(() => expect(router.state.location.pathname).toBe('/anime'))
    await waitFor(() => expect(callsTo('/v1/anime')).toHaveLength(1))
  })

  it('헤더 로고(/landing)', async () => {
    useAuthStore.getState().clear()
    const { router } = await renderApp({
      initialPath: '/',
      defaultPreload: 'intent',
    })
    const user = userEvent.setup()
    await screen.findByRole('region', { name: ko['curation.regionLabel'] })
    const logo = navLink('YRIS')
    expect(logo).toHaveAttribute('href', '/landing')
    calls.length = 0

    await hoverOnly(user, logo)
    expect(callsTo('/v1/anime')).toHaveLength(0)

    await user.click(logo)
    await waitFor(() => expect(router.state.location.pathname).toBe('/landing'))
    await waitFor(() => expect(callsTo('/v1/anime')).toHaveLength(1))
  })
})

describe('랜딩·문의 양식의 작품 목록 요청을 표시한다', () => {
  it.each([
    ['비로그인', false],
    ['로그인', true],
  ])('랜딩 포스터는 landing을 싣는다 — %s', async (_label, isMember) => {
    if (isMember) {
      setMockSignedIn(true)
      useAuthStore.getState().setAccessToken('test-access-token')
    } else {
      useAuthStore.getState().clear()
    }

    await renderApp({ initialPath: '/landing' })

    await waitFor(() => expect(callsTo('/v1/anime')).toHaveLength(1))
    expect(callsTo('/v1/anime')).toStrictEqual([
      {
        path: '/v1/anime',
        search: '?lang=ko',
        entry: 'landing',
        authorization: null,
      },
    ])
  })

  it('문의 양식 작품 검색은 inquiry_lookup을 싣는다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: '/support?category=guide-error-report' })
    const user = userEvent.setup()

    await user.type(
      await screen.findByRole('searchbox', {
        name: ko['support.episode.animeSearch'],
      }),
      '진격',
    )
    await screen.findByRole('button', { name: '진격의 거인' })

    const search = callsTo('/v1/anime').filter(
      (call) => new URLSearchParams(call.search).get('q') === '진격',
    )
    expect(search).toHaveLength(1)
    expect(new URLSearchParams(search[0]?.search).get('lang')).toBe('ko')
    expect(search[0]?.entry).toBe('inquiry_lookup')
  })

  it('작품 목록 화면은 싣지 않고 키는 그대로다', async () => {
    useAuthStore.getState().clear()
    await renderApp({ initialPath: '/anime' })
    const user = userEvent.setup()
    await screen.findAllByRole('article')

    await user.type(
      screen.getByRole('searchbox', { name: ko['anime.search.label'] }),
      '강철',
    )
    await waitFor(() =>
      expect(
        callsTo('/v1/anime').some(
          (call) => new URLSearchParams(call.search).get('q') === '강철',
        ),
      ).toBe(true),
    )

    expect(callsTo('/v1/anime').length).toBeGreaterThanOrEqual(2)
    expect(callsTo('/v1/anime').every((call) => call.entry === null)).toBe(true)
    expect(
      animeListQueryOptions('ko', 'anon', '', 'landing').queryKey,
    ).toStrictEqual(['anime', 'ko', 'anon', ''])
  })

  it('같은 키 캐시는 요청을 늘리지 않는다', async () => {
    useAuthStore.getState().clear()
    const { router } = await renderApp({ initialPath: '/landing' })
    const user = userEvent.setup()
    await waitFor(() => expect(callsTo('/v1/anime')).toHaveLength(1))

    const animeLink = (
      await within(screen.getByRole('banner')).findAllByRole('link')
    ).find((link) => link.getAttribute('href') === '/anime')
    await user.click(animeLink as HTMLElement)
    await waitFor(() => expect(router.state.location.pathname).toBe('/anime'))
    await screen.findAllByRole('article')

    expect(callsTo('/v1/anime')).toHaveLength(1)
  })
})
