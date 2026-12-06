import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import {
  setIntersecting,
  triggerIntersectionOnce,
} from '@/test/intersection-observer'
import { lobbyPage, rooms } from '@/test/cowatch-fixtures'
import ko from '@/locales/ko.json'

/**
 * 같이보기 로비 — 무한 스크롤·첫 페이지/다음 페이지 상태·포커스·관측 로그.
 *
 * 목록 끝 감시 요소의 교차는 `setIntersecting`으로 낸다(jsdom에는 레이아웃이 없다). 5xx·네트워크
 * 오류는 운영 설정대로 1회 재시도하므로(약 1초 뒤) 그 케이스는 넉넉히 기다린다.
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

const RETRY_WAIT = { timeout: 4_000 }

/** 가짜 시계를 흘리고 그 사이 잡힌 렌더까지 마친다. */
async function advance(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms)
  })
}

/** 가짜 시계를 켜기 전의 진짜 setTimeout — 가짜 시계가 멈춘 동안 이벤트 루프를 양보하는 데 쓴다. */
const realSetTimeout = globalThis.setTimeout

/**
 * 가짜 시계는 멈춘 채 조건이 설 때까지 기다린다 — 0ms 타이머와 마이크로태스크만 비우고 진짜 이벤트
 * 루프를 한 바퀴씩 양보한다. 요청이 목 서버에 닿는 시점은 기계 부하에 따라 늦어지므로, 그동안 가짜
 * 시계를 흘리면 화면의 300ms 타이머가 테스트가 재기 전에 먼저 흘러간다.
 */
async function settleUntil(check: () => boolean) {
  for (let turn = 0; !check() && turn < 500; turn += 1) {
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0)
    })
    await new Promise<void>((resolve) => realSetTimeout(resolve, 0))
  }
}

function cards(): HTMLElement[] {
  return screen.queryAllByRole('article')
}

function cursors(): (string | null)[] {
  return lobbyRequests.map((url) => url.searchParams.get('cursor'))
}

function listRegion(): HTMLElement {
  return screen.getByRole('region', { name: ko['cowatch.lobby.tab.all'] })
}

/** 커서별 응답 — 키가 없으면 첫 페이지. */
function usePages(
  pages: Record<
    string,
    ReturnType<typeof lobbyPage> | (() => Response | Promise<Response>)
  >,
) {
  server.use(
    http.get('*/v1/visitors/rooms', ({ request }) => {
      const cursor = new URL(request.url).searchParams.get('cursor') ?? 'first'
      const page = pages[cursor]
      if (page === undefined) throw new Error(`준비하지 않은 커서: ${cursor}`)
      return typeof page === 'function' ? page() : HttpResponse.json(page)
    }),
  )
}

function problem(status: number, type: string) {
  return HttpResponse.json({ type, title: type, status }, { status })
}

describe('로비 무한 스크롤', () => {
  it('목록 끝 감시 요소가 교차하면 직전 커서로 다음 페이지를 받아 카드 30개가 된다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    setIntersecting(true)

    await waitFor(() => expect(cards()).toHaveLength(30))
    expect(cursors()).toStrictEqual([null, '24'])
  })

  it('둘째 페이지에 다시 온 방은 한 번만 첫 페이지 자리에 그린다', async () => {
    const first = rooms(24, 'a')
    usePages({
      first: lobbyPage(first, { nextCursor: 'c2' }),
      c2: lobbyPage(
        [first[23], ...rooms(3, 'b')].filter((room) => room !== undefined),
      ),
    })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    setIntersecting(true)

    await waitFor(() => expect(cards()).toHaveLength(27))
    const titles = cards().map(
      (card) => within(card).getByRole('heading', { level: 3 }).textContent,
    )
    expect(titles.filter((title) => title === 'a 방 24')).toHaveLength(1)
    expect(titles.indexOf('a 방 24')).toBe(23)
  })

  it('다음 커서가 null이면 스크롤 안내 없이 끝 줄을 보이고 더 요청하지 않는다', async () => {
    usePages({ first: lobbyPage(rooms(5)) })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(5))

    setIntersecting(true)

    expect(await screen.findByText(ko['cowatch.lobby.end'])).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.lobby.scrollHint']),
    ).not.toBeInTheDocument()
    expect(lobbyRequests).toHaveLength(1)
  })

  it('다음 커서가 있으면 목록 아래에 스크롤 안내를 보인다', async () => {
    usePages({ first: lobbyPage(rooms(24), { nextCursor: 'c2' }) })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    expect(screen.getByText(ko['cowatch.lobby.scrollHint'])).toBeInTheDocument()
    expect(screen.queryByText(ko['cowatch.lobby.end'])).not.toBeInTheDocument()
  })

  it('서버가 직전과 같은 커서를 돌려주면 끝 줄을 보이고 관측 로그를 1줄 남긴다', async () => {
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {})
    usePages({
      first: lobbyPage(rooms(24), { nextCursor: 'c2' }),
      c2: lobbyPage(rooms(3, 'b'), { nextCursor: 'c2' }),
    })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    setIntersecting(true)

    expect(await screen.findByText(ko['cowatch.lobby.end'])).toBeInTheDocument()
    expect(cursors()).toStrictEqual([null, 'c2'])
    expect(
      errors.mock.calls.filter(
        ([tag]) => tag === '[yris:cowatch-lobby-cursor-repeat]',
      ),
    ).toHaveLength(1)
  })

  it('둘째 페이지가 비었어도 커서가 있으면 셋째 페이지를 이어 받고 그 사이 끝 줄이 없다', async () => {
    let releaseThirdPage: () => void = () => {}
    const thirdPageGate = new Promise<void>((resolve) => {
      releaseThirdPage = resolve
    })
    usePages({
      first: lobbyPage(rooms(24), { nextCursor: 'c2' }),
      c2: lobbyPage([], { nextCursor: 'c3' }),
      c3: async () => {
        await thirdPageGate
        return HttpResponse.json(lobbyPage(rooms(2, 'c')))
      },
    })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    setIntersecting(true)

    await waitFor(() => expect(cursors()).toStrictEqual([null, 'c2', 'c3']))
    expect(screen.queryByText(ko['cowatch.lobby.end'])).not.toBeInTheDocument()
    releaseThirdPage()
    await waitFor(() => expect(cards()).toHaveLength(26))
  })

  it('감시 요소가 한 번 교차하면 다음 페이지를 하나만 받는다', async () => {
    usePages({
      first: lobbyPage(rooms(24), { nextCursor: 'c2' }),
      c2: lobbyPage(rooms(24, 'b'), { nextCursor: 'c3' }),
      c3: lobbyPage(rooms(2, 'c')),
    })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    // 페이지가 붙으면 감시 요소는 아래로 밀려난다 — 그 뒤 새 관찰은 교차하지 않은 상태다.
    triggerIntersectionOnce()

    await waitFor(() => expect(cards()).toHaveLength(48))
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    await advance(100)
    expect(cursors()).toStrictEqual([null, 'c2'])
  })

  it('첫 페이지가 빈 채 커서가 있으면 빈 상태 없이 스켈레톤을 두고 다음 페이지를 받는다', async () => {
    let releaseSecondPage: () => void = () => {}
    const secondPageGate = new Promise<void>((resolve) => {
      releaseSecondPage = resolve
    })
    usePages({
      first: lobbyPage([], { nextCursor: 'c2' }),
      c2: async () => {
        await secondPageGate
        return HttpResponse.json(lobbyPage(rooms(3, 'b')))
      },
    })
    setIntersecting(true)
    await renderApp({ initialPath: '/cowatch' })

    await waitFor(() => expect(cursors()).toStrictEqual([null, 'c2']))
    expect(
      screen.getByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: ko['cowatch.lobby.empty.none'] }),
    ).not.toBeInTheDocument()

    releaseSecondPage()
    await waitFor(() => expect(cards()).toHaveLength(3))
  })
})

describe('로비 다음 페이지 상태', () => {
  it('둘째 페이지가 300ms 넘게 걸리면 하단 스켈레톤을 보이고 도착하면 걷는다', async () => {
    usePages({
      first: lobbyPage(rooms(24), { nextCursor: 'c2' }),
      c2: async () => {
        await delay(500)
        return HttpResponse.json(lobbyPage(rooms(2, 'b')))
      },
    })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    // 타이머만 가짜로 둔다 — React 스케줄러가 쓰는 즉시 실행 경로까지 가짜로 두면 렌더가 멈춘다.
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })

    setIntersecting(true)
    // 300ms는 다음 페이지 요청이 나간 때부터 잰다 — 요청이 나갈 때까지 시계를 멈춘 채 기다린다.
    await settleUntil(() => cursors().includes('c2'))
    expect(cursors()).toStrictEqual([null, 'c2'])
    await advance(299)
    expect(
      screen.queryByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).not.toBeInTheDocument()
    await advance(101)
    expect(
      screen.getByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).toBeInTheDocument()
    await advance(300)
    vi.useRealTimers()

    await waitFor(() => expect(cards()).toHaveLength(26))
    expect(
      screen.queryByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).not.toBeInTheDocument()
  })

  it('둘째 페이지가 실패하면 받은 24개를 두고 실패 줄을 보이며 다시 시도는 같은 커서로 요청한다', async () => {
    const user = userEvent.setup()
    usePages({
      first: lobbyPage(rooms(24), { nextCursor: 'c2' }),
      c2: () => new HttpResponse(null, { status: 500 }),
    })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    setIntersecting(true)

    expect(
      await screen.findByText(ko['cowatch.lobby.moreError'], {}, RETRY_WAIT),
    ).toBeInTheDocument()
    expect(cards()).toHaveLength(24)
    expect(
      screen.queryByText(ko['cowatch.lobby.scrollHint']),
    ).not.toBeInTheDocument()
    const before = cursors().length

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.retry'] }),
    )

    await waitFor(() => expect(cursors().length).toBeGreaterThan(before))
    expect(cursors().slice(before)[0]).toBe('c2')
    expect(listRegion()).toHaveFocus()
  })

  it('둘째 페이지가 400이면 커서를 다시 보내지 않고 첫 페이지부터 한 번 다시 받는다', async () => {
    usePages({
      first: lobbyPage(rooms(24), { nextCursor: 'c2' }),
      c2: () => problem(400, 'invalid-request'),
    })
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    setIntersecting(true)

    // 복구 뒤 둘째 페이지가 또 400이면 실패 줄로 멈추고 첫 페이지를 더 받지 않는다.
    expect(
      await screen.findByText(ko['cowatch.lobby.moreError']),
    ).toBeInTheDocument()
    expect(cursors()).toStrictEqual([null, 'c2', null, 'c2'])
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    await advance(100)
    expect(cursors()).toStrictEqual([null, 'c2', null, 'c2'])
  })
})

describe('로비 빈 첫 페이지의 다음 페이지 실패', () => {
  it('첫 페이지가 빈 채 커서가 있고 다음 페이지가 실패하면 스켈레톤 대신 실패 줄과 다시 시도가 보인다', async () => {
    usePages({
      first: lobbyPage([], { nextCursor: 'c2' }),
      c2: () => new HttpResponse(null, { status: 500 }),
    })
    setIntersecting(true)
    await renderApp({ initialPath: '/cowatch' })

    expect(
      await screen.findByText(ko['cowatch.lobby.moreError'], {}, RETRY_WAIT),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['cowatch.lobby.retry'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).not.toBeInTheDocument()
  })
})

describe('로비 느린 다음 페이지 표식', () => {
  it('앞 조건에서 느렸던 다음 페이지가 다른 조건의 다음 페이지 스켈레톤을 앞당기지 않는다', async () => {
    const user = userEvent.setup()
    // 첫 조건의 다음 페이지는 테스트가 풀어 줄 때까지 붙잡는다 — 실제 시간으로 늦추면 느린 기계에서
    // 스켈레톤이 떠 있는 짧은 구간을 놓친다.
    let releaseFirstNext: () => void = () => {}
    const firstNext = new Promise<void>((resolve) => {
      releaseFirstNext = resolve
    })
    let nextCount = 0
    server.use(
      http.get('*/v1/visitors/rooms', async ({ request }) => {
        const url = new URL(request.url)
        if (url.searchParams.get('cursor') === null) {
          return HttpResponse.json(lobbyPage(rooms(24), { nextCursor: 'c2' }))
        }
        nextCount += 1
        if (nextCount === 1) {
          await firstNext
        } else {
          await delay(500)
        }
        return HttpResponse.json(lobbyPage(rooms(2, 'b')))
      }),
    )
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    setIntersecting(true)
    // 첫 조건의 다음 페이지 — 300ms를 넘겨 하단 스켈레톤이 떴다가 도착하면 걷힌다.
    await settleUntil(() => cursors().length === 2)
    await advance(300)
    expect(
      screen.getByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).toBeInTheDocument()
    releaseFirstNext()
    vi.useRealTimers()
    await waitFor(() => expect(cards()).toHaveLength(26))
    setIntersecting(false)

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.tab.public'] }),
    )
    await waitFor(() => expect(cards()).toHaveLength(24))
    const before = cursors().length
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    setIntersecting(true)
    await settleUntil(() => cursors().length > before)
    expect(cursors()).toHaveLength(before + 1)
    await advance(50)

    expect(
      screen.queryByRole('status', { name: ko['cowatch.lobby.loading'] }),
    ).not.toBeInTheDocument()
  })
})

describe('로비 첫 페이지 실패', () => {
  it('첫 페이지가 500이면 목록 자리에만 인라인 오류와 다시 시도를 보인다', async () => {
    usePages({ first: () => new HttpResponse(null, { status: 500 }) })
    await renderApp({ initialPath: '/cowatch' })

    const alert = await screen.findByRole('alert', {}, RETRY_WAIT)
    expect(alert).toHaveTextContent(ko['cowatch.lobby.error'])
    expect(
      within(alert).getByRole('button', { name: ko['cowatch.lobby.retry'] }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('textbox', { name: ko['cowatch.lobby.search.label'] }),
    ).toBeEnabled()
  })

  it('네트워크 오류도 인라인 오류로 보인다', async () => {
    usePages({ first: () => HttpResponse.error() })
    await renderApp({ initialPath: '/cowatch' })

    expect(await screen.findByRole('alert', {}, RETRY_WAIT)).toHaveTextContent(
      ko['cowatch.lobby.error'],
    )
  })

  it('필수 필드가 빠진 응답은 재시도 없이 인라인 오류로 보이고, 탭을 바꾸면 곧바로 다시 요청한다', async () => {
    const user = userEvent.setup()
    usePages({
      first: () => HttpResponse.json({ items: [{ roomId: 'r_1' }] }),
    })
    await renderApp({ initialPath: '/cowatch' })
    expect(await screen.findByRole('alert')).toHaveTextContent(
      ko['cowatch.lobby.error'],
    )
    expect(lobbyRequests).toHaveLength(1)

    server.resetHandlers()
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.tab.public'] }),
    )

    await waitFor(() => expect(cards()).toHaveLength(24))
    expect(lobbyRequests.at(-1)?.searchParams.get('visibility')).toBe('PUBLIC')
  })
})

describe('로비 포커스', () => {
  it('첫 페이지 다시 시도를 누르면 포커스가 목록 영역으로 간다', async () => {
    const user = userEvent.setup()
    usePages({ first: () => HttpResponse.json({ broken: true }) })
    await renderApp({ initialPath: '/cowatch' })
    const alert = await screen.findByRole('alert')

    server.resetHandlers()
    await user.click(
      within(alert).getByRole('button', { name: ko['cowatch.lobby.retry'] }),
    )

    expect(listRegion()).toHaveFocus()
    await waitFor(() => expect(cards()).toHaveLength(24))
  })

  it('조건 초기화를 누르면 포커스가 목록 영역으로 간다', async () => {
    const user = userEvent.setup()
    await renderApp({
      initialPath: '/cowatch?visibility=private&cowatchTitleId=31',
    })

    await user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.lobby.empty.reset'],
      }),
    )

    expect(listRegion()).toHaveFocus()
  })
})

describe('로비 관측 로그', () => {
  it('검색·필터 요청 중 반복 커서 로그에 검색어·필터 값이 없다', async () => {
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {})
    server.use(
      http.get('*/v1/visitors/rooms', ({ request }) => {
        const cursor = new URL(request.url).searchParams.get('cursor')
        return HttpResponse.json(
          lobbyPage(rooms(cursor === null ? 24 : 1), { nextCursor: 'same' }),
        )
      }),
    )
    await renderApp({
      initialPath:
        '/cowatch?title=비밀검색어&visibility=private&cowatchTitleId=77',
    })
    await waitFor(() => expect(cards()).toHaveLength(24))

    setIntersecting(true)
    await screen.findByText(ko['cowatch.lobby.end'])

    const logged = JSON.stringify(errors.mock.calls)
    expect(logged).toContain('[yris:cowatch-lobby-cursor-repeat]')
    expect(logged).not.toContain('비밀검색어')
    expect(logged).not.toContain('PRIVATE')
    expect(logged).not.toContain('private')
    expect(logged).not.toContain('77')
  })
})
