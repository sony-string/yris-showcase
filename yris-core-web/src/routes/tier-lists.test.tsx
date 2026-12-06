import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'
import { markSessionHint } from '@/lib/session-hint'
import ko from '@/locales/ko.json'
import { server } from '@/mocks/server'
import {
  findMockTierBoard,
  MOCK_TIER_BOARD_ID,
  MOCK_TIER_LARGE_BOARD_ID,
  MOCK_TIER_OWNER_VISITOR_ID,
} from '@/mocks/tier-list'
import { setMockVisitorCookie } from '@/mocks/visitor'
import { setIntersecting } from '@/test/intersection-observer'
import { renderApp } from '@/test/test-utils'

/** 목록 요청의 쿼리 — 받은 순서대로. */
function recordListRequests(): URLSearchParams[] {
  const requests: URLSearchParams[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (request.method === 'GET' && url.pathname === '/v1/tier-boards') {
      requests.push(url.searchParams)
    }
  })
  return requests
}

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function cards() {
  return screen
    .getAllByRole('link')
    .filter((link) =>
      link.getAttribute('href')?.startsWith('/event/tierlists/t_'),
    )
}

describe('티어표 목록', () => {
  it('들어오면 추천순 첫 쪽을 카드로 그린다 — 제목·「n명 보는 중」·좋아요 수', async () => {
    const requests = recordListRequests()
    await renderApp({ initialPath: '/event/tierlists' })

    const card = (
      await screen.findByText('2026 가을 신작 내 맘대로 티어')
    ).closest('a')
    expect(card).toHaveAttribute(
      'href',
      `/event/tierlists/${MOCK_TIER_BOARD_ID}`,
    )
    const inCard = within(card as HTMLElement)
    expect(inCard.getByText('14명 보는 중')).toBeInTheDocument()
    expect(inCard.getByText('128')).toBeInTheDocument()
    expect(cards()).toHaveLength(20)
    expect(screen.getByRole('combobox', { name: '정렬' })).toHaveTextContent(
      '추천순',
    )
    expect(requests[0]?.get('sort')).toBe('recommended')
    expect(requests[0]?.has('cursor')).toBe(false)
  })

  it('검색칸 입력이 300ms 멈추면 q로 다시 받고, 결과가 없으면 없음 문구다', async () => {
    const user = userEvent.setup()
    const requests = recordListRequests()
    const { router } = await renderApp({ initialPath: '/event/tierlists' })
    await screen.findByText('2026 가을 신작 내 맘대로 티어')

    await user.type(
      screen.getByRole('searchbox', { name: ko['tierList.list.searchLabel'] }),
      ' 프리렌 ',
    )

    // 입력 · 300ms 대기 · 응답이 이어져 기본 1초 대기가 바쁜 기계에서는 빠듯하다.
    expect(
      await screen.findByText(
        '‘프리렌’ 제목의 티어표가 없어요',
        {},
        { timeout: 3000 },
      ),
    ).toBeInTheDocument()
    expect(router.state.location.search).toEqual({ q: '프리렌' })
    expect(requests.at(-1)?.get('q')).toBe('프리렌')
  })

  it('「최신순」을 고르면 sort=newest로 다시 받는다', async () => {
    const user = userEvent.setup()
    const requests = recordListRequests()
    const { router } = await renderApp({ initialPath: '/event/tierlists' })
    await screen.findByText('2026 가을 신작 내 맘대로 티어')

    await user.click(screen.getByRole('combobox', { name: '정렬' }))
    await user.click(await screen.findByRole('option', { name: '최신순' }))

    await waitFor(() => expect(requests.at(-1)?.get('sort')).toBe('newest'))
    expect(router.state.location.search).toEqual({ sort: 'newest' })
  })

  it('목록 끝 감시 요소가 화면 가까이 오면 cursor를 실어 다음 쪽을 이어 붙인다', async () => {
    const requests = recordListRequests()
    await renderApp({ initialPath: '/event/tierlists' })
    await screen.findByText('2026 가을 신작 내 맘대로 티어')

    setIntersecting(true)

    await waitFor(() => expect(cards()).toHaveLength(30))
    expect(requests[1]?.get('cursor')).not.toBeNull()
  })
})

describe('내 티어표 만들기', () => {
  it('내 티어표가 있어도 「내 티어표 만들기」를 그대로 보인다', async () => {
    setMockVisitorCookie(MOCK_TIER_OWNER_VISITOR_ID)
    await renderApp({ initialPath: '/event/tierlists' })

    expect(
      await screen.findByRole('button', { name: '내 티어표 만들기' }),
    ).toBeEnabled()
  })

  it('만들기 창에서 제목을 내고 새 티어표로 옮긴다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/event/tierlists' })

    await user.click(
      await screen.findByRole('button', { name: '내 티어표 만들기' }),
    )
    const dialog = within(await screen.findByRole('dialog'))
    await user.type(
      dialog.getByRole('textbox', { name: ko['tierList.title.label'] }),
      '  내 인생 애니  ',
    )
    await user.click(
      dialog.getByRole('button', { name: ko['tierList.create.submit'] }),
    )

    expect(
      await screen.findByRole('heading', { level: 1, name: '내 인생 애니' }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toMatch(/^\/event\/tierlists\/t_/)
    expect(screen.getByText(ko['tierList.board.mine'])).toBeInTheDocument()
  })

  it('만들기 한도를 넘기면 창 안에 안내를 보이고 창은 열어 둔다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/tier-boards', () =>
        HttpResponse.json(
          { type: 'rate-limited', status: 429 },
          { status: 429 },
        ),
      ),
    )
    await renderApp({ initialPath: '/event/tierlists' })

    await user.click(
      await screen.findByRole('button', { name: '내 티어표 만들기' }),
    )
    const dialog = within(await screen.findByRole('dialog'))
    await user.type(
      dialog.getByRole('textbox', { name: ko['tierList.title.label'] }),
      '하나 더',
    )
    await user.click(
      dialog.getByRole('button', { name: ko['tierList.create.submit'] }),
    )

    expect(await dialog.findByRole('alert')).toHaveTextContent(
      ko['tierList.create.rateLimited'],
    )
  })
})

describe('내 티어표 토글', () => {
  const toggle = () =>
    screen.findByRole('button', { name: ko['tierList.list.mineToggle'] })

  function makeBoardPrivate() {
    const board = findMockTierBoard(MOCK_TIER_BOARD_ID)
    if (board === undefined) throw new Error('목 티어표 없음')
    board.isPrivate = true
    return board
  }

  it('비공개 티어표는 주인이 봐도 전체 목록에 보이기만 하고 링크가 아니며 응답에도 주소가 없다', async () => {
    const { title } = makeBoardPrivate()
    setMockVisitorCookie(MOCK_TIER_OWNER_VISITOR_ID)
    const bodies: string[] = []
    server.events.on('response:mocked', async ({ request, response }) => {
      if (new URL(request.url).pathname === '/v1/tier-boards')
        bodies.push(await response.clone().text())
    })

    await renderApp({ initialPath: '/event/tierlists' })

    const name = await screen.findByText(title)
    expect(name.closest('a')).toBeNull()
    expect(
      within(name.parentElement as HTMLElement).getByText(
        ko['tierList.board.privateBadge'],
      ),
    ).toBeInTheDocument()
    expect(bodies.join('')).not.toContain(MOCK_TIER_BOARD_ID)
    server.events.removeAllListeners('response:mocked')
  })

  it('비공개 티어표가 여럿이어도 카드가 합쳐지지 않는다', async () => {
    const { title } = makeBoardPrivate()
    const other = findMockTierBoard(MOCK_TIER_LARGE_BOARD_ID)
    if (other === undefined) throw new Error('목 티어표 없음')
    other.isPrivate = true

    await renderApp({ initialPath: '/event/tierlists' })

    expect(await screen.findByText(title)).toBeInTheDocument()
    expect(screen.getByText(other.title)).toBeInTheDocument()
  })

  it('내 비공개 티어표는 내 티어표 목록에서 표시와 함께 들어갈 수 있다', async () => {
    const { title } = makeBoardPrivate()
    setMockVisitorCookie(MOCK_TIER_OWNER_VISITOR_ID)

    await renderApp({ initialPath: '/event/tierlists?mine=1' })

    const card = await screen.findByRole('link', { name: new RegExp(title) })
    expect(
      within(card).getByText(ko['tierList.board.privateBadge']),
    ).toBeInTheDocument()
  })

  it('켜면 mine=true로 내 티어표만 받고 주소에 남기며, 끄면 전체로 돌아간다', async () => {
    const user = userEvent.setup()
    const requests = recordListRequests()
    setMockVisitorCookie(MOCK_TIER_OWNER_VISITOR_ID)
    const { router } = await renderApp({ initialPath: '/event/tierlists' })
    await screen.findByText('2026 가을 신작 내 맘대로 티어')
    expect(cards()).toHaveLength(20)

    await user.click(await toggle())

    await waitFor(() => expect(cards()).toHaveLength(1))
    expect(await toggle()).toHaveAttribute('aria-pressed', 'true')
    expect(router.state.location.search).toEqual({ mine: 1 })
    expect(requests.at(-1)?.get('mine')).toBe('true')

    await user.click(await toggle())

    await waitFor(() => expect(cards()).toHaveLength(20))
    expect(router.state.location.search).toEqual({})
  })

  it('검색어와 함께 걸리고, 내 티어표가 없으면 없음 문구다', async () => {
    const requests = recordListRequests()
    await renderApp({ initialPath: '/event/tierlists?mine=1&q=%22가을%22' })

    expect(
      await screen.findByText('‘가을’ 제목의 티어표가 없어요'),
    ).toBeInTheDocument()
    expect(requests.at(-1)?.get('mine')).toBe('true')
    expect(requests.at(-1)?.get('q')).toBe('가을')
  })

  it('내 티어표가 없으면 「아직 만든 티어표가 없어요」다', async () => {
    await renderApp({ initialPath: '/event/tierlists?mine=1' })

    expect(
      await screen.findByText(ko['tierList.list.emptyMine']),
    ).toBeInTheDocument()
  })

  it('mine=1로 들어오면 세션이 정해진 뒤 회원 토큰을 실어 받는다', async () => {
    markSessionHint()
    let release: (() => void) | undefined
    server.use(
      http.post(
        '*/auth/refresh',
        () =>
          new Promise((resolve) => {
            release = () =>
              resolve(HttpResponse.json({ accessToken: 'test-access-token' }))
          }),
      ),
    )
    const tokens: (string | null)[] = []
    server.events.on('request:start', ({ request }) => {
      if (new URL(request.url).pathname === '/v1/tier-boards') {
        tokens.push(request.headers.get('Authorization'))
      }
    })
    const view = renderApp({ initialPath: '/event/tierlists?mine=1' })

    await waitFor(() => expect(release).toBeDefined())
    expect(tokens).toEqual([])
    release?.()
    await view

    await waitFor(() => expect(tokens.length).toBeGreaterThan(0))
    expect(new Set(tokens)).toEqual(new Set(['Bearer test-access-token']))
  })
})
