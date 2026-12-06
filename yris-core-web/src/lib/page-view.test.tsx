import { describe, expect, it } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import { QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRouter,
} from '@tanstack/react-router'
import { routeTree } from '@/routeTree.gen'
import { guideAnime } from '@/mocks/handlers'
import {
  cleanPageLocation,
  pageTypeOfRoute,
  startPageViewTracking,
} from '@/lib/page-view'
import { createTestQueryClient } from '@/test/test-utils'

describe('cleanPageLocation', () => {
  it('쿼리를 걷고 광고 꼬리표·gclid·lang만 남긴다', () => {
    expect(
      cleanPageLocation(
        'https://yris.live/cowatch?title=비밀&utm_source=x&sort=new&gclid=g&lang=ko',
      ),
    ).toBe('https://yris.live/cowatch?utm_source=x&gclid=g&lang=ko')
  })

  it('넘기면서 사라진 첫 진입 주소의 꼬리표를 되살린다', () => {
    expect(
      cleanPageLocation(
        'https://yris.live/anime/3/guide/1/1',
        '?utm_source=instagram&utm_medium=paid_social&q=x',
      ),
    ).toBe(
      'https://yris.live/anime/3/guide/1/1?utm_source=instagram&utm_medium=paid_social',
    )
  })
})

function pageViews() {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === 'page_view' &&
    'event_params' in entry
      ? [entry.event_params as Record<string, unknown>]
      : [],
  )
}

async function renderTracked(initialPath: string) {
  const router = createRouter({
    routeTree,
    context: { queryClient: createTestQueryClient() },
    history: createMemoryHistory({ initialEntries: [initialPath] }),
  })
  startPageViewTracking(router, '')
  await router.load()
  render(
    <QueryClientProvider client={router.options.context.queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  await act(async () => {
    await router.load()
  })
  return router
}

describe('startPageViewTracking', () => {
  it('첫 진입과 경로가 바뀐 이동만 세고, 쿼리만 바뀐 이동은 세지 않는다', async () => {
    const router = await renderTracked('/anime?q=a&utm_source=x')
    await screen.findAllByRole('article')

    await act(async () => {
      await router.navigate({ to: '/anime', search: { q: '진격' } })
    })
    await act(async () => {
      await router.navigate({
        to: '/anime/$animeId/guide/$season/$episode',
        params: { animeId: guideAnime.animeId, season: 1, episode: 3 },
      })
    })

    expect(pageViews().map((view) => view.page_type)).toEqual([
      'anime_list',
      'guide',
    ])
    // 검색어(`?q=`)는 주소째 GA로 가지 않고 광고 꼬리표는 남는다.
    expect(pageViews()[0]?.page_location).toBe(
      'http://localhost:3000/anime?utm_source=x',
    )
  })

  it('소개 페이지는 landing으로 센다', async () => {
    await renderTracked('/landing')

    expect(pageViews().map((view) => view.page_type)).toEqual(['landing'])
  })

  it('없는 주소는 not_found로 센다', async () => {
    await renderTracked('/nope')

    expect(pageViews().map((view) => view.page_type)).toEqual(['not_found'])
  })

  it('이벤트 화면은 event로 센다', async () => {
    await renderTracked('/event/student-council?t=hisako')

    expect(pageViews().map((view) => view.page_type)).toEqual(['event'])
  })

  it('쿠루미 이벤트 표지·하위 화면(/trade·/quiz)도 event로 센다', async () => {
    await renderTracked('/event/kurumi')
    await renderTracked('/event/kurumi/trade')
    await renderTracked('/event/kurumi/quiz')

    expect(pageViews().map((view) => view.page_type)).toEqual([
      'event',
      'event',
      'event',
    ])
  })

  it('이벤트 목록(/event)은 이벤트 화면(event)과 가르는 event_list로 센다', async () => {
    await renderTracked('/event')

    expect(pageViews().map((view) => view.page_type)).toEqual(['event_list'])
  })

  // 티어표(`/event/tierlists`)는 이벤트 규칙을 타지 않고 develop의 집계 그대로다 — 종류 표에 티어표 라우트가
  // 없어 not_found로 잡힌다. 표에 티어표를 더하면 이 기대도 같이 바꾼다.
  it('티어표 목록·티어표는 /event/ 아래라도 event로 세지 않는다(develop과 같은 not_found)', async () => {
    await renderTracked('/event/tierlists')
    await renderTracked('/event/tierlists/t_missing')

    expect(pageViews().map((view) => view.page_type)).toEqual([
      'not_found',
      'not_found',
    ])
  })
})

describe('pageTypeOfRoute', () => {
  it('학생회·쿠루미 이벤트와 그 아래 라우트는 표에 적지 않아도 event다', () => {
    expect(pageTypeOfRoute('/event/student-council')).toBe('event')
    expect(pageTypeOfRoute('/event/kurumi')).toBe('event')
    expect(pageTypeOfRoute('/event/kurumi/trade')).toBe('event')
  })

  it('이벤트 목록 라우트(/event/)는 event_list다', () => {
    expect(pageTypeOfRoute('/event/')).toBe('event_list')
  })

  it('표에 없고 규칙에도 맞지 않는 라우트는 종류가 없다', () => {
    expect(pageTypeOfRoute('/events')).toBeUndefined()
    expect(pageTypeOfRoute('/event')).toBeUndefined()
    expect(pageTypeOfRoute('/event/tierlists/')).toBeUndefined()
    expect(pageTypeOfRoute('/event/tierlists/$boardId')).toBeUndefined()
  })
})
