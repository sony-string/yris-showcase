import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import { setIntersecting } from '@/test/intersection-observer'
import { lobbyPage, rooms } from '@/test/cowatch-fixtures'
import { i18n } from '@/lib/i18n'
import ko from '@/locales/ko.json'

/**
 * 같이보기 로비 — 검색·조건 이동·로딩 표현·앱 안 캐시.
 *
 * 검색 디바운스·IME는 작품 목록 검색 선례와 같은 방식으로 본다 — IME 조합은 사용자 이벤트
 * 도구가 내지 못해 조합 이벤트를 직접 낸다.
 */

const lobbyRequests: URL[] = []

beforeEach(() => {
  lobbyRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.url.includes('/v1/visitors/rooms')) {
      lobbyRequests.push(new URL(request.url))
    }
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.useRealTimers()
  vi.restoreAllMocks()
})

function cards(): HTMLElement[] {
  return screen.queryAllByRole('article')
}

function searchInput(): HTMLElement {
  return screen.getByRole('textbox', { name: ko['cowatch.lobby.search.label'] })
}

function searchParamsOf(url: URL | undefined): Record<string, string> {
  return Object.fromEntries(url?.searchParams.entries() ?? [])
}

/** 로비 조회만 — 메인 블록 조회(공개방·시청자순 첫 페이지)는 뺀다. */
function lobbyOnly(url: URL): boolean {
  return !(
    url.searchParams.get('visibility') === 'PUBLIC' &&
    url.searchParams.get('sort') === 'viewer_count_desc' &&
    !url.searchParams.has('cursor') &&
    !url.searchParams.has('title') &&
    !url.searchParams.has('cowatchTitleId')
  )
}

/** 이 뒤로 오는 로비 요청은 응답하지 않는다 — 대기 상태를 화면에서 본다. */
function holdLobbyResponses() {
  server.use(
    http.get('*/v1/visitors/rooms', async () => {
      await delay('infinite')
      return HttpResponse.json(lobbyPage([]))
    }),
  )
}

/** 로비 검색 영역 — 헤더에도 검색이 있어 입력칸이 속한 영역으로 좁힌다. */
function lobbySearchArea(): HTMLElement {
  const area = searchInput().closest('search')
  if (!(area instanceof HTMLElement)) throw new Error('로비 검색 영역이 없다')
  return area
}

/** 로비 드롭다운 트리거 — 이름은 숨긴 라벨과 지금 값이다(「정렬 시청자 많은 순」). */
function dropdownTrigger(label: string): HTMLElement {
  return screen.getByRole('button', {
    name: (name) => name.startsWith(`${label} `),
  })
}

/** 열린 드롭다운에서 라벨로 시작하는 후보를 고른다 — 후보 이름에는 가이드 태그 글씨가 붙는다. */
function optionStartingWith(label: string): HTMLElement {
  return screen.getByRole('option', { name: (name) => name.startsWith(label) })
}

function loadingSkeleton() {
  return screen.queryByRole('status', { name: ko['cowatch.lobby.loading'] })
}

function searchProgress() {
  return screen.queryByText(ko['cowatch.lobby.search.updating'])
}

function routerSpinner() {
  return screen.queryByRole('status', { name: ko['common.loading'] })
}

describe('로비 검색', () => {
  it('「정주행」을 치고 300ms 멈추면 검색어를 필터와 함께 1회 요청한다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({
      initialPath: '/cowatch?visibility=public',
    })
    await waitFor(() => expect(cards()).toHaveLength(24))

    await user.type(searchInput(), '정주행')

    await waitFor(() =>
      expect({ ...router.state.location.search }).toStrictEqual({
        visibility: 'public',
        title: '정주행',
      }),
    )
    const searched = lobbyRequests.filter(
      (url) => url.searchParams.get('title') === '정주행',
    )
    expect(searched).toHaveLength(1)
    expect(searched[0]?.searchParams.get('visibility')).toBe('PUBLIC')
  })

  it('IME 조합 중에는 요청·주소 변경이 없고 조합이 끝난 뒤 1회 나간다', async () => {
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const input = searchInput()

    fireEvent.compositionStart(input)
    fireEvent.change(input, { target: { value: '진' } })
    fireEvent.change(input, { target: { value: '진격' } })
    await act(async () => {
      await vi.advanceTimersByTimeAsync(500)
    })
    expect(lobbyRequests.some((url) => url.searchParams.has('title'))).toBe(
      false,
    )
    expect({ ...router.state.location.search }).toStrictEqual({})

    fireEvent.compositionEnd(input)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(300)
    })
    vi.useRealTimers()
    await waitFor(() =>
      expect(
        lobbyRequests.filter((url) => url.searchParams.get('title') === '진격'),
      ).toHaveLength(1),
    )
  })

  it('입력을 모두 지우면 주소와 요청에서 검색어가 빠진다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch?title=정주행' })
    await screen.findAllByRole('article')

    await user.clear(searchInput())

    await waitFor(() =>
      expect({ ...router.state.location.search }).toStrictEqual({}),
    )
    await waitFor(() =>
      expect(lobbyRequests.at(-1)?.searchParams.has('title')).toBe(false),
    )
  })

  it('앞뒤 공백을 걷고 50자면 요청이 나간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    await user.click(searchInput())
    await user.paste(` ${'가'.repeat(50)}`)

    await waitFor(() =>
      expect(router.state.location.search).toHaveProperty(
        'title',
        '가'.repeat(50),
      ),
    )
    await waitFor(() =>
      expect(lobbyRequests.at(-1)?.searchParams.get('title')).toBe(
        '가'.repeat(50),
      ),
    )
  })

  it('51 코드 포인트면 요청·주소를 그대로 두고 길이 안내를 보인다', async () => {
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    const before = lobbyRequests.length
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })

    fireEvent.change(searchInput(), { target: { value: '😀'.repeat(51) } })
    await act(async () => {
      await vi.advanceTimersByTimeAsync(400)
    })
    vi.useRealTimers()

    // Astryx가 안내를 화면용과 낭독용 두 벌로 그린다 — 입력이 가리키는 안내를 읽는다.
    const describedBy = searchInput().getAttribute('aria-describedby') ?? ''
    expect(
      describedBy
        .split(' ')
        .map((id) => document.getElementById(id)?.textContent ?? '')
        .join(' '),
    ).toContain(ko['cowatch.lobby.search.tooLong'])
    expect(searchInput()).toHaveAttribute('aria-invalid', 'true')
    expect({ ...router.state.location.search }).toStrictEqual({})
    expect(lobbyRequests).toHaveLength(before)
  })

  it('「진격의 」를 친 채 멈추면 주소는 「진격의」이고 입력칸의 뒤 공백은 남는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    await user.type(searchInput(), '진격의 ')

    await waitFor(() =>
      expect(router.state.location.search).toHaveProperty('title', '진격의'),
    )
    expect(searchInput()).toHaveValue('진격의 ')
  })
})

describe('로비 정렬·이동', () => {
  it('정렬 드롭다운에서 세 값을 차례로 고르면 sort 3값으로 요청하고 기본은 주소에 없으며 창 스크롤을 부르지 않는다', async () => {
    const user = userEvent.setup()
    const scrollTo = vi.spyOn(window, 'scrollTo')
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    scrollTo.mockClear()
    const sortLabel = ko['cowatch.lobby.sort.label']

    await user.click(dropdownTrigger(sortLabel))
    await user.click(optionStartingWith(ko['cowatch.lobby.sort.viewersAsc']))
    await waitFor(() =>
      expect(lobbyRequests.at(-1)?.searchParams.get('sort')).toBe(
        'viewer_count_asc',
      ),
    )
    await user.click(dropdownTrigger(sortLabel))
    await user.click(optionStartingWith(ko['cowatch.lobby.sort.latest']))
    await waitFor(() =>
      expect(lobbyRequests.at(-1)?.searchParams.get('sort')).toBe(
        'created_at_desc',
      ),
    )
    await user.click(dropdownTrigger(sortLabel))
    await user.click(optionStartingWith(ko['cowatch.lobby.sort.viewersDesc']))

    await waitFor(() =>
      expect({ ...router.state.location.search }).toStrictEqual({}),
    )
    expect(dropdownTrigger(sortLabel)).toHaveTextContent(
      ko['cowatch.lobby.sort.viewersDesc'],
    )
    expect(scrollTo).not.toHaveBeenCalled()
  })

  it('정렬 트리거를 열고 아래 화살표·Enter로 고르면 닫히고 포커스가 트리거로 가며, 다시 열고 Esc면 값이 그대로다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    const sortLabel = ko['cowatch.lobby.sort.label']
    const trigger = dropdownTrigger(sortLabel)
    expect(trigger).toHaveTextContent(ko['cowatch.lobby.sort.viewersDesc'])

    await user.click(trigger)
    const listbox = screen.getByRole('listbox', { name: sortLabel })
    expect(within(listbox).getAllByRole('option')).toHaveLength(3)
    expect(
      within(listbox).getByRole('option', { selected: true }),
    ).toHaveTextContent(ko['cowatch.lobby.sort.viewersDesc'])
    await waitFor(() => expect(listbox).toHaveFocus())
    await user.keyboard('{ArrowDown}{Enter}')

    await waitFor(() =>
      expect({ ...router.state.location.search }).toStrictEqual({
        sort: 'viewer_count_asc',
      }),
    )
    expect(screen.queryByRole('listbox', { name: sortLabel })).toBeNull()
    expect(dropdownTrigger(sortLabel)).toHaveFocus()

    await user.click(dropdownTrigger(sortLabel))
    await waitFor(() =>
      expect(screen.getByRole('listbox', { name: sortLabel })).toHaveFocus(),
    )
    await user.keyboard('{ArrowDown}{Escape}')

    await waitFor(() =>
      expect(screen.queryByRole('listbox', { name: sortLabel })).toBeNull(),
    )
    expect({ ...router.state.location.search }).toStrictEqual({
      sort: 'viewer_count_asc',
    })
  })

  it('조건이 걸린 채 검색해도 방 종류·작품·정렬이 남는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({
      initialPath:
        '/cowatch?visibility=private&cowatchTitleId=17&sort=created_at_desc',
    })
    await screen.findAllByRole('article')

    await user.type(searchInput(), '진격')

    await waitFor(() =>
      expect({ ...router.state.location.search }).toStrictEqual({
        visibility: 'private',
        cowatchTitleId: 17,
        sort: 'created_at_desc',
        title: '진격',
      }),
    )
  })

  it('조건이 걸린 채 검색어를 지워도 방 종류·작품·정렬이 남는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({
      initialPath:
        '/cowatch?visibility=private&cowatchTitleId=17&sort=created_at_desc&title=진격',
    })
    await screen.findAllByRole('article')

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.search.clear'] }),
    )

    expect({ ...router.state.location.search }).toStrictEqual({
      visibility: 'private',
      cowatchTitleId: 17,
      sort: 'created_at_desc',
    })
    expect(searchInput()).toHaveFocus()
  })

  it('입력 뒤 300ms 안에 탭을 누르면 주소에 탭과 검색어가 모두 반영된다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    await user.type(searchInput(), '진격')
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.tab.private'] }),
    )

    await waitFor(() =>
      expect({ ...router.state.location.search }).toStrictEqual({
        visibility: 'private',
        title: '진격',
      }),
    )
  })

  it('공개 → 비번방 → 뒤로 가기면 공개 카드를 요청 없이 바로 보인다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.tab.public'] }),
    )
    await waitFor(() =>
      expect(lobbyRequests.at(-1)?.searchParams.get('visibility')).toBe(
        'PUBLIC',
      ),
    )
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.tab.private'] }),
    )
    await waitFor(() => expect(cards()).toHaveLength(4))
    const before = lobbyRequests.length

    act(() => router.history.back())

    await waitFor(() =>
      expect({ ...router.state.location.search }).toStrictEqual({
        visibility: 'public',
      }),
    )
    await waitFor(() => expect(cards()).toHaveLength(24))
    expect(lobbyRequests).toHaveLength(before)
  })

  it('검색어가 걸린 주소로 뒤로 가면 입력칸 값이 주소 검색어가 된다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch?title=프리렌' })
    await screen.findAllByRole('article')
    await user.click(screen.getByRole('link', { name: ko['nav.cowatch'] }))
    await waitFor(() => expect(searchInput()).toHaveValue(''))

    act(() => router.history.back())

    await waitFor(() => expect(searchInput()).toHaveValue('프리렌'))
  })
})

describe('로비 로딩 표현', () => {
  it('첫 진입 대기 중에는 카드 스켈레톤만 보이고 라우터 스피너가 없다', async () => {
    holdLobbyResponses()
    await renderApp({ initialPath: '/cowatch' })

    expect(loadingSkeleton()).toBeInTheDocument()
    expect(routerSpinner()).not.toBeInTheDocument()
    expect(cards()).toHaveLength(0)
  })

  it.each([
    {
      label: '탭',
      change: async (user: ReturnType<typeof userEvent.setup>) => {
        await user.click(
          screen.getByRole('button', { name: ko['cowatch.lobby.tab.private'] }),
        )
      },
    },
    {
      label: '정렬',
      change: async (user: ReturnType<typeof userEvent.setup>) => {
        await user.click(dropdownTrigger(ko['cowatch.lobby.sort.label']))
        await user.click(optionStartingWith(ko['cowatch.lobby.sort.latest']))
      },
    },
  ])(
    '$label을 바꿔 첫 페이지를 기다리면 이전 카드 없이 스켈레톤이다',
    async ({ change }) => {
      const user = userEvent.setup()
      await renderApp({ initialPath: '/cowatch' })
      await waitFor(() => expect(cards()).toHaveLength(24))
      holdLobbyResponses()

      await change(user)

      await waitFor(() => expect(loadingSkeleton()).toBeInTheDocument())
      expect(cards()).toHaveLength(0)
    },
  )

  it('작품을 바꿔 첫 페이지를 기다리면 이전 카드 없이 스켈레톤이다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    holdLobbyResponses()

    await user.click(dropdownTrigger(ko['cowatch.lobby.anime.label']))
    await user.click(optionStartingWith('진격의 거인'))

    await waitFor(() => expect(loadingSkeleton()).toBeInTheDocument())
    expect(cards()).toHaveLength(0)
  })

  it('검색어만 바꿔 기다리면 이전 카드를 두고 검색 진행 표시를 보이며 빈 상태 안내가 없다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    holdLobbyResponses()

    await user.type(searchInput(), '없는방')

    await waitFor(() => expect(searchProgress()).toBeInTheDocument())
    expect(cards()).toHaveLength(24)
    expect(loadingSkeleton()).not.toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: /맞는 방이 없어요/ }),
    ).not.toBeInTheDocument()
    // 이전 결과에는 다음 페이지가 있었다 — 새 조건의 「다음 페이지 없음」으로 끝 줄을 그리지 않는다.
    expect(screen.queryByText(ko['cowatch.lobby.end'])).not.toBeInTheDocument()
  })

  it('검색 응답을 기다리는 중 탭을 바꾸면 스켈레톤이고 검색 진행 표시가 없다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    holdLobbyResponses()
    await user.type(searchInput(), '없는방')
    await waitFor(() => expect(searchProgress()).toBeInTheDocument())

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.tab.public'] }),
    )

    await waitFor(() => expect(loadingSkeleton()).toBeInTheDocument())
    expect(cards()).toHaveLength(0)
    expect(searchProgress()).not.toBeInTheDocument()
  })

  it('탭 전환 응답을 기다리는 중에도 작품 후보는 직전 목록 그대로다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    holdLobbyResponses()

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.tab.public'] }),
    )
    await waitFor(() => expect(loadingSkeleton()).toBeInTheDocument())
    await user.click(dropdownTrigger(ko['cowatch.lobby.anime.label']))

    expect(optionStartingWith('진격의 거인')).toBeInTheDocument()
    expect(optionStartingWith('예시 작품')).toBeInTheDocument()
  })
})

describe('로비 앱 안 캐시', () => {
  it('로비 → 메인 → 30초 안에 로비로 돌아오면 로비 요청이 없다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    await user.click(screen.getByRole('link', { name: ko['nav.main'] }))
    const before = lobbyRequests.filter(lobbyOnly).length

    await user.click(screen.getByRole('link', { name: ko['nav.cowatch'] }))

    await waitFor(() => expect(cards()).toHaveLength(24))
    expect(lobbyRequests.filter(lobbyOnly)).toHaveLength(before)
  })

  it('30초가 지난 뒤 돌아오면 받아 둔 페이지 수만큼 다시 받는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    setIntersecting(true)
    await waitFor(() => expect(cards()).toHaveLength(30))
    setIntersecting(false)
    await user.click(screen.getByRole('link', { name: ko['nav.main'] }))
    const before = lobbyRequests.filter(lobbyOnly).length
    vi.setSystemTime(Date.now() + 31_000)

    await user.click(screen.getByRole('link', { name: ko['nav.cowatch'] }))

    await waitFor(() =>
      expect(
        lobbyRequests
          .filter(lobbyOnly)
          .slice(before)
          .map((url) => url.searchParams.get('cursor')),
      ).toStrictEqual([null, '24']),
    )
  })

  it('목록 끝이 보이는 채 30초 뒤 다시 들어오면 재조회가 끝난 뒤에만 다음 페이지를 받는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.get('*/v1/visitors/rooms', ({ request }) => {
        const url = new URL(request.url)
        if (!lobbyOnly(url)) return HttpResponse.json(lobbyPage([]))
        const cursor = url.searchParams.get('cursor')
        if (cursor === null) {
          return HttpResponse.json(lobbyPage(rooms(24), { nextCursor: 'c2' }))
        }
        if (cursor === 'c2') {
          return HttpResponse.json(
            lobbyPage(rooms(24, 'b'), { nextCursor: 'c3' }),
          )
        }
        return HttpResponse.json(lobbyPage(rooms(2, 'c')))
      }),
    )
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    setIntersecting(true)
    await waitFor(() => expect(cards()).toHaveLength(48))
    setIntersecting(false)
    await user.click(screen.getByRole('link', { name: ko['nav.main'] }))
    const before = lobbyRequests.filter(lobbyOnly).length
    vi.setSystemTime(Date.now() + 31_000)
    setIntersecting(true)

    await user.click(screen.getByRole('link', { name: ko['nav.cowatch'] }))

    await waitFor(() => expect(cards()).toHaveLength(50))
    expect(
      lobbyRequests
        .filter(lobbyOnly)
        .slice(before)
        .map((url) => url.searchParams.get('cursor')),
    ).toStrictEqual([null, 'c2', 'c3'])
  })

  it('30초가 지난 뒤 창으로 돌아오면 받아 둔 페이지 수만큼 다시 받는다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    setIntersecting(true)
    await waitFor(() => expect(cards()).toHaveLength(30))
    setIntersecting(false)
    const before = lobbyRequests.filter(lobbyOnly).length
    vi.setSystemTime(Date.now() + 31_000)

    act(() => {
      window.dispatchEvent(new Event('visibilitychange'))
    })

    await waitFor(() =>
      expect(
        lobbyRequests
          .filter(lobbyOnly)
          .slice(before)
          .map((url) => url.searchParams.get('cursor')),
      ).toStrictEqual([null, '24']),
    )
    expect(
      searchParamsOf(lobbyRequests.filter(lobbyOnly).at(-2)),
    ).toStrictEqual({ sort: 'viewer_count_desc' })
  })
})

describe('로비 알림 영역', () => {
  it('검색 진행 알림 영역은 검색 전부터 있고 문구만 바뀐다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    const searchStatus = within(lobbySearchArea()).getByRole('status')
    expect(searchStatus).toHaveTextContent('')
    holdLobbyResponses()

    await user.type(searchInput(), '없는방')

    await waitFor(() =>
      expect(searchStatus).toHaveTextContent(
        ko['cowatch.lobby.search.updating'],
      ),
    )
    // 같은 노드가 문서에 남아 문구만 바뀌었다(지우기 버튼이 제 알림 영역을 따로 들고 온다).
    expect(searchStatus).toBeInTheDocument()
  })

  it('방 수 알림 영역은 첫 페이지 전부터 「방을 불러오는 중」이고 도착하면 문구만 바뀐다', async () => {
    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.get('*/v1/visitors/rooms', async () => {
        await gate
        return HttpResponse.json(lobbyPage(rooms(3)))
      }),
    )
    await renderApp({ initialPath: '/cowatch' })
    const region = screen.getByRole('region', {
      name: ko['cowatch.lobby.tab.all'],
    })
    const [countStatus] = within(region)
      .getAllByRole('status')
      .filter((element) => !element.hasAttribute('aria-label'))
    expect(countStatus).toHaveTextContent(ko['cowatch.lobby.loading'])

    release()

    await waitFor(() =>
      expect(countStatus).toHaveTextContent(
        i18n.t('cowatch.lobby.count', { count: 3 }),
      ),
    )
  })
})
