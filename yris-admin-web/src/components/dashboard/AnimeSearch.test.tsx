import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 작품 검색 자동완성 — 디바운스·제안 패널·키보드 내비 (SPEC 케이스 13~17).
 *
 * 디바운스는 실제로 300ms를 기다리지 않는다 — 가짜 타이머를 세우고 userEvent에도 같은 시계를
 * 넘겨 입력과 대기가 한 시계 위에서 돌게 한다.
 */

const SUGGESTIONS = [
  { animeId: 23, displayTitle: '스파이 패밀리', isOpened: true },
  { animeId: 41, displayTitle: '스파이 교실', isOpened: true },
]

/** 검색 요청이 실제로 나간 검색어를 순서대로 모은다. */
function recordSearchRequests() {
  const queries: string[] = []
  server.use(
    http.get('*/v1/anime/search', ({ request }) => {
      const query = new URL(request.url).searchParams.get('query') ?? ''
      queries.push(query)
      return HttpResponse.json({
        items: SUGGESTIONS.filter((item) => item.displayTitle.includes(query)),
      })
    }),
  )
  return queries
}

function searchInput() {
  return screen.getByRole('combobox', { name: '작품 검색' })
}

async function setUpSearch() {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  const user = userEvent.setup({
    advanceTimers: (ms) => vi.advanceTimersByTime(ms),
  })
  const app = await renderAppWithSession({ initialPath: '/anime' })
  return { user, ...app }
}

async function passDebounce() {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(300)
  })
}

afterEach(() => {
  vi.useRealTimers()
})

describe('<AnimeSearch />', () => {
  it('연속으로 입력해도 마지막 입력에서 300ms가 지난 뒤 한 번만 조회한다', async () => {
    const queries = recordSearchRequests()
    const { user } = await setUpSearch()

    await user.type(searchInput(), '스파이')
    expect(queries).toStrictEqual([])

    await passDebounce()

    expect(queries).toStrictEqual(['스파이'])
  })

  it('입력을 지우면 조회하지 않고 제안 패널을 감춘다', async () => {
    const queries = recordSearchRequests()
    const { user } = await setUpSearch()

    await user.type(searchInput(), '스파이')
    await passDebounce()
    await screen.findByRole('listbox')

    await user.clear(searchInput())
    await passDebounce()

    expect(queries).toStrictEqual(['스파이'])
    expect(screen.queryByRole('listbox')).not.toBeInTheDocument()
    expect(searchInput()).toHaveAttribute('aria-expanded', 'false')
  })

  it('매치가 없는 검색어에는 검색 결과 없음을 표시한다', async () => {
    server.use(
      http.get('*/v1/anime/search', () => HttpResponse.json({ items: [] })),
    )
    const { user } = await setUpSearch()

    await user.type(searchInput(), '없는작품')
    await passDebounce()

    expect(await screen.findByText('검색 결과 없음')).toBeInTheDocument()
    expect(screen.queryByRole('listbox')).not.toBeInTheDocument()
  })

  it('제안을 클릭하면 그 작품 워크스페이스로 이동한다', async () => {
    recordSearchRequests()
    const { user, router } = await setUpSearch()

    await user.type(searchInput(), '스파이')
    await passDebounce()

    await user.click(
      await screen.findByRole('option', { name: /스파이 패밀리/ }),
    )

    // 작품 주소는 index 라우트가 첫 탭으로 보낸다(SPEC-FDH-134-workspace-nav LD-3).
    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime/23/overviews')
    })
  })

  it('위아래 방향키로 하이라이트를 옮기고 Enter로 그 작품에 들어간다', async () => {
    recordSearchRequests()
    const { user, router } = await setUpSearch()

    await user.type(searchInput(), '스파이')
    await passDebounce()
    const suggestions = await screen.findByRole('listbox')
    expect(within(suggestions).getAllByRole('option')[0]).toHaveAttribute(
      'aria-selected',
      'true',
    )

    await user.keyboard('{ArrowDown}')
    expect(
      within(screen.getByRole('listbox')).getAllByRole('option')[1],
    ).toHaveAttribute('aria-selected', 'true')

    await user.keyboard('{ArrowUp}{ArrowDown}{Enter}')

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime/41/overviews')
    })
  })

  it('Esc를 누르면 제안 패널이 닫힌다', async () => {
    recordSearchRequests()
    const { user } = await setUpSearch()

    await user.type(searchInput(), '스파이')
    await passDebounce()
    expect(await screen.findByRole('listbox')).toBeInTheDocument()

    await user.keyboard('{Escape}')

    expect(screen.queryByRole('listbox')).not.toBeInTheDocument()
    expect(searchInput()).toHaveAttribute('aria-expanded', 'false')
  })
})
