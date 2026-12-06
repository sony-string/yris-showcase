import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { josa } from 'es-hangul'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { givenReadyExtension } from '@/test/fake-extension'
import { setIntersecting } from '@/test/intersection-observer'
import { lobbyPage, rooms } from '@/test/cowatch-fixtures'
import { i18n } from '@/lib/i18n'
import {
  CREATE_DRAFT_STORAGE_KEY,
  saveCreateDraft,
} from '@/lib/cowatch-create-draft'
import { saveLoginReturn } from '@/lib/login-return'
import type { CowatchTitleSummary } from '@/schemas/cowatch'
import ko from '@/locales/ko.json'

/**
 * 작품 칸 — 조건 없이 열린 방이 0개일 때 안내 띠 아래에, 방이 있으면 방 목록을 끝까지 받은 뒤 끝 줄
 * 아래에 방을 열 수 있는 작품을 보인다.
 *
 * 로비는 0개로 덮고(방 목록 끝 케이스는 방을 다시 덮는다), 작품 목록은 기본 목(예시 작품·진격의 거인
 * 두 편) 또는 케이스가 덮은 목록이다. 작품을 누르면 그 작품을 골라 둔 채 방 만들기를 연다.
 */

const titleRequests: URL[] = []
/** 작품 목록 요청마다 실린 `Authorization` 헤더 — 작품 목록은 인증 없이 받는다. */
const titleAuthorizations: (string | null)[] = []

beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  titleRequests.length = 0
  titleAuthorizations.length = 0
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (url.pathname !== '/v1/cowatch/titles') return
    titleRequests.push(url)
    titleAuthorizations.push(request.headers.get('Authorization'))
  })
  server.use(
    http.get('*/v1/visitors/rooms', () => HttpResponse.json(lobbyPage([]))),
  )
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

/** 작품 `count`개 — 서버 순서는 번호 순이고 짝수 번째만 이은 가이드 작품이 있다. */
function titles(count: number): CowatchTitleSummary[] {
  return Array.from({ length: count }, (_, index) => ({
    cowatchTitleId: 100 + index,
    animeId: index % 2 === 1 ? 500 + index : null,
    title: { ko: `작품 ${index + 1}`, en: null },
    coverAssetUrl: null,
  }))
}

/** 작품 목록을 20개씩 쪽으로 나눠 준다. */
function useTitleList(items: CowatchTitleSummary[]) {
  server.use(
    http.get('*/v1/cowatch/titles', ({ request }) => {
      const page = Number(new URL(request.url).searchParams.get('page') ?? 1)
      return HttpResponse.json({
        items: items.slice((page - 1) * 20, page * 20),
        page,
        size: 20,
        total: items.length,
      })
    }),
  )
}

function shelf(): HTMLElement {
  const heading = screen.getByRole('heading', {
    name: ko['cowatch.lobby.shelf.title'],
  })
  const section = heading.closest('section')
  if (section === null) throw new Error('작품 칸이 없다')
  return section
}

function tileNames(): string[] {
  return within(shelf())
    .getAllByRole('listitem')
    .map(
      (item) =>
        within(item).getByRole('button').getAttribute('aria-label') ?? '',
    )
}

/** 작품 버튼의 접근 이름 — 「<작품명>(으)로 방 만들기」. */
function tileName(name: string): string {
  return i18n.t('cowatch.lobby.shelf.createWith', {
    title: name,
    ro: josa.pick(name, '으로/로'),
  })
}

function tileOf(name: string): HTMLElement {
  return screen.getByRole('button', { name: tileName(name) })
}

/** 「<count>개 더 보기」 — count는 이번에 늘어날 작품 수다. */
function moreButton(count: number): HTMLElement {
  return within(shelf()).getByRole('button', {
    name: i18n.t('cowatch.lobby.shelf.more', { count }),
  })
}

function queryMoreButton(): HTMLElement | null {
  return within(shelf()).queryByRole('button', {
    name: new RegExp(
      i18n.t('cowatch.lobby.shelf.more', { count: 0 }).replace('0', '\\d+'),
    ),
  })
}

/** 다 보이면 「더 보기」 자리에 두는 끝 줄 — 작품을 더할 예정이라는 안내. */
function queryEndNote(): HTMLElement | null {
  return within(shelf()).queryByText(ko['cowatch.lobby.shelf.end'])
}

function requestedPages(): (string | null)[] {
  return titleRequests.map((url) => url.searchParams.get('page'))
}

function queryShelf(): HTMLElement | null {
  return screen.queryByRole('heading', {
    name: ko['cowatch.lobby.shelf.title'],
  })
}

function queryShelfSkeleton(): HTMLElement | null {
  return screen.queryByRole('status', {
    name: ko['cowatch.lobby.shelf.loading'],
  })
}

/** 로비 방 목록을 커서별로 덮는다 — 첫 페이지는 `first`. */
function useLobbyPages(pages: Record<string, ReturnType<typeof lobbyPage>>) {
  server.use(
    http.get('*/v1/visitors/rooms', ({ request }) => {
      const cursor = new URL(request.url).searchParams.get('cursor') ?? 'first'
      const page = pages[cursor]
      if (page === undefined) throw new Error(`준비하지 않은 커서: ${cursor}`)
      return HttpResponse.json(page)
    }),
  )
}

function roomCards(): HTMLElement[] {
  return screen.queryAllByRole('article')
}

/** 만들기 모달의 작품 칸·방 제목·공개 여부. */
async function createForm() {
  const dialog = await screen.findByRole('dialog')
  return {
    anime: within(dialog).getByRole('combobox', {
      name: ko['cowatch.create.anime.label'],
    }),
    title: within(dialog).getByLabelText<HTMLInputElement>(
      ko['cowatch.create.roomTitle.label'],
    ),
    publicRadio: within(dialog).getByRole('radio', {
      name: ko['cowatch.create.visibility.public'],
    }),
  }
}

/** 진격의 거인(A1) 보관본 — 방 제목만 케이스가 고른다. */
function a1Draft(title: string) {
  return {
    cowatchTitleId: 17,
    animeTitle: { ko: '진격의 거인', en: 'Attack on Titan' },
    startCowatchEpisodeId: null,
    endCowatchEpisodeId: null,
    title,
    visibility: 'PUBLIC' as const,
  }
}

function readDraftTitleId(): unknown {
  return JSON.parse(
    window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY) ?? '{}',
  ).cowatchTitleId
}

describe('빈 로비 작품 칸', () => {
  it('조건 없이 열린 방이 0개면 안내 띠와 첫 방 만들기를 두고, 그 아래 작품을 서버 순서대로 12개 보인다', async () => {
    // 1번은 커버 주소, 2번은 null, 3번은 칸 자체가 없다.
    const items = titles(14).map((item, index): CowatchTitleSummary => {
      if (index === 0) {
        return { ...item, coverAssetUrl: 'https://cdn.yris.test/t/1.jpg' }
      }
      if (index !== 2) return item
      const withoutCover: CowatchTitleSummary = { ...item }
      delete withoutCover.coverAssetUrl
      return withoutCover
    })
    let release = () => {}
    const arrived = new Promise<void>((resolve) => {
      release = resolve
    })
    useTitleList(items)
    server.use(
      http.get('*/v1/cowatch/titles', async () => {
        await arrived
        return undefined
      }),
    )
    await renderApp({ initialPath: '/cowatch' })

    // 작품 목록을 기다리는 동안 띠 아래 칸 자리는 스켈레톤이다.
    expect(
      await screen.findByRole('status', {
        name: ko['cowatch.lobby.shelf.loading'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: ko['cowatch.lobby.empty.none'] }),
    ).toBeInTheDocument()
    expect(queryShelf()).not.toBeInTheDocument()

    release()

    await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })
    expect(queryShelfSkeleton()).not.toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['cowatch.lobby.empty.firstRoom'] }),
    ).toBeInTheDocument()
    expect(tileNames()).toStrictEqual(
      titles(12).map((item) => tileName(item.title.ko ?? '')),
    )
    expect(moreButton(2)).toBeInTheDocument()
    expect(queryEndNote()).not.toBeInTheDocument()
    expect(requestedPages()).toStrictEqual(['1'])
    expect(titleAuthorizations).toStrictEqual([null])
    // 커버 주소가 있으면 그 그림, null이거나 칸이 없으면 그림 없이 작품명 자리표시다.
    expect(tileOf('작품 1').querySelector('img')).toHaveAttribute(
      'src',
      'https://cdn.yris.test/t/1.jpg',
    )
    expect(within(tileOf('작품 1')).getAllByText('작품 1')).toHaveLength(1)
    for (const name of ['작품 2', '작품 3']) {
      expect(tileOf(name).querySelector('img')).toBeNull()
      expect(within(tileOf(name)).getAllByText(name)).toHaveLength(2)
    }
  })

  it('작품이 12개 이하면 더 보기 없이 작품을 더할 예정이라는 끝 줄을 둔다', async () => {
    useTitleList(titles(12))
    await renderApp({ initialPath: '/cowatch' })

    await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })
    expect(within(shelf()).getAllByRole('listitem')).toHaveLength(12)
    // 칸 안 버튼은 작품 12개뿐이다.
    expect(within(shelf()).getAllByRole('button')).toHaveLength(12)
    expect(queryEndNote()).toBeInTheDocument()
  })

  it('더 보기를 누를 때마다 목록 아래로 12개씩 늘고, 다음 쪽은 받아 둔 작품을 넘을 때만 받는다', async () => {
    useTitleList(titles(39))
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })

    await user.click(moreButton(12))

    await waitFor(() =>
      expect(within(shelf()).getAllByRole('listitem')).toHaveLength(24),
    )
    expect(requestedPages()).toStrictEqual(['1', '2'])
    // 받는 동안 꺼졌던 버튼으로 초점이 돌아온다.
    await waitFor(() => expect(moreButton(12)).toHaveFocus())

    await user.click(moreButton(12))

    expect(within(shelf()).getAllByRole('listitem')).toHaveLength(36)
    expect(requestedPages()).toStrictEqual(['1', '2'])
    expect(moreButton(3)).toHaveFocus()
    expect(queryEndNote()).not.toBeInTheDocument()
  })

  it('마지막 작품까지 보이면 더 보기 자리에 끝 줄이 생기고 초점은 새로 보인 첫 작품으로 간다', async () => {
    useTitleList(titles(39))
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })

    await user.click(moreButton(12))
    await waitFor(() =>
      expect(within(shelf()).getAllByRole('listitem')).toHaveLength(24),
    )
    await user.click(moreButton(12))
    expect(queryEndNote()).not.toBeInTheDocument()
    await user.click(moreButton(3))

    expect(tileNames()).toStrictEqual(
      titles(39).map((item) => tileName(item.title.ko ?? '')),
    )
    expect(queryMoreButton()).not.toBeInTheDocument()
    expect(queryEndNote()).toBeInTheDocument()
    expect(tileOf('작품 37')).toHaveFocus()
    expect(requestedPages()).toStrictEqual(['1', '2'])
  })

  it('다음 쪽을 받지 못하면 늘리지 않고 실패 안내와 다시 시도를 두며, 다시 시도하면 늘린다', async () => {
    let failsLeft = 1
    useTitleList(titles(25))
    server.use(
      http.get('*/v1/cowatch/titles', ({ request }) => {
        const page = new URL(request.url).searchParams.get('page')
        if (page !== '2' || failsLeft === 0) return undefined
        failsLeft -= 1
        return HttpResponse.json(
          { type: 'invalid-request', title: '', status: 400, detail: '' },
          { status: 400 },
        )
      }),
    )
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })

    await user.click(moreButton(12))

    const alert = await within(shelf()).findByRole('alert')
    expect(alert).toHaveTextContent(ko['cowatch.lobby.shelf.moreError'])
    expect(within(shelf()).getAllByRole('listitem')).toHaveLength(12)
    expect(queryMoreButton()).not.toBeInTheDocument()
    expect(queryEndNote()).not.toBeInTheDocument()

    await user.click(
      within(alert).getByRole('button', { name: ko['cowatch.lobby.retry'] }),
    )

    await waitFor(() =>
      expect(within(shelf()).getAllByRole('listitem')).toHaveLength(24),
    )
    expect(within(shelf()).queryByRole('alert')).not.toBeInTheDocument()
    expect(moreButton(1)).toBeInTheDocument()
    expect(requestedPages()).toStrictEqual(['1', '2', '2'])
  })

  it('가이드 있음 태그는 이은 가이드 작품이 있는 작품에만 붙는다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })

    expect(
      within(tileOf('진격의 거인')).getByText(ko['cowatch.room.guide']),
    ).toBeInTheDocument()
    expect(
      within(tileOf('예시 작품')).queryByText(ko['cowatch.room.guide']),
    ).not.toBeInTheDocument()
  })

  it('작품을 누르면 그 작품이 골라진 방 만들기 창이 열린다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })

    await user.click(tileOf('진격의 거인'))

    const dialog = await screen.findByRole('dialog')
    expect(router.state.location.searchStr).toBe('?create=1')
    expect(
      within(dialog).getByRole('combobox', {
        name: ko['cowatch.create.anime.label'],
      }),
    ).toHaveTextContent('진격의 거인')
  })

  it('비회원이 작품을 누르면 로그인 창 없이 그 작품을 골라 둔 만들기 모달이 뜬다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })

    await user.click(tileOf('진격의 거인'))

    const dialog = await screen.findByRole('dialog')
    expect(router.state.location.searchStr).toBe('?create=1')
    expect(
      within(dialog).getByRole('combobox', {
        name: ko['cowatch.create.anime.label'],
      }),
    ).toHaveTextContent('진격의 거인')
    expect(readDraftTitleId()).toBe(17)
    expect(
      screen.queryByText(ko['auth.login.cowatchCreate.title']),
    ).not.toBeInTheDocument()
  })

  it('작품 목록을 받지 못하면 작품 칸 없이 흰 상자 하나로 안내한다', async () => {
    server.use(
      http.get('*/v1/cowatch/titles', () =>
        HttpResponse.json(
          { type: 'invalid-request', title: '', status: 400, detail: '' },
          { status: 400 },
        ),
      ),
    )
    await renderApp({ initialPath: '/cowatch' })

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.lobby.empty.none'],
      }),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(
        screen.queryByRole('status', {
          name: ko['cowatch.lobby.shelf.loading'],
        }),
      ).not.toBeInTheDocument(),
    )
    expect(
      screen.queryByRole('heading', { name: ko['cowatch.lobby.shelf.title'] }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['cowatch.lobby.empty.firstRoom'] }),
    ).toBeInTheDocument()
  })

  it('작품이 0개면 작품 칸 없이 흰 상자 하나로 안내한다', async () => {
    useTitleList([])
    await renderApp({ initialPath: '/cowatch' })

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.lobby.empty.none'],
      }),
    ).toBeInTheDocument()
    await waitFor(() => expect(titleRequests).toHaveLength(1))
    await waitFor(() =>
      expect(
        screen.queryByRole('status', {
          name: ko['cowatch.lobby.shelf.loading'],
        }),
      ).not.toBeInTheDocument(),
    )
    expect(
      screen.queryByRole('heading', { name: ko['cowatch.lobby.shelf.title'] }),
    ).not.toBeInTheDocument()
  })

  it('조건이 걸린 결과 없음에는 작품 칸이 없다', async () => {
    const { router } = await renderApp({ initialPath: '/cowatch?title=없는방' })

    expect(
      await screen.findByRole('button', {
        name: ko['cowatch.lobby.empty.clearSearch'],
      }),
    ).toBeInTheDocument()
    expect(queryShelf()).not.toBeInTheDocument()

    act(() => router.history.push('/cowatch?visibility=private'))

    expect(
      await screen.findByRole('button', {
        name: ko['cowatch.lobby.empty.reset'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: ko['cowatch.lobby.empty.filtered'] }),
    ).toBeInTheDocument()
    expect(queryShelf()).not.toBeInTheDocument()
    expect(titleRequests).toHaveLength(0)
  })
})

describe('방 목록 끝 작품 칸', () => {
  it('조건 없이 방 목록을 끝까지 받았으면 끝 줄 아래에 작품 칸이 붙는다', async () => {
    useLobbyPages({ first: lobbyPage(rooms(3)) })
    useTitleList(titles(39))
    await renderApp({ initialPath: '/cowatch' })

    const heading = await screen.findByRole('heading', {
      name: ko['cowatch.lobby.shelf.title'],
    })
    expect(roomCards()).toHaveLength(3)
    const endLine = screen.getByText(ko['cowatch.lobby.end'])
    expect(
      endLine.compareDocumentPosition(heading) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(tileNames()).toStrictEqual(
      titles(12).map((item) => tileName(item.title.ko ?? '')),
    )
    expect(moreButton(12)).toBeInTheDocument()
    expect(requestedPages()).toStrictEqual(['1'])
    // 방이 있을 때는 열린 방 없음 안내가 없다.
    expect(
      screen.queryByRole('heading', { name: ko['cowatch.lobby.empty.none'] }),
    ).not.toBeInTheDocument()
  })

  it('방 목록에 다음 페이지가 남아 있으면 작품 칸을 그리지 않고 작품 목록도 받지 않는다', async () => {
    useLobbyPages({
      first: lobbyPage(rooms(24, 'a'), { nextCursor: 'c2' }),
      c2: lobbyPage(rooms(3, 'b')),
    })
    useTitleList(titles(39))
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(roomCards()).toHaveLength(24))

    expect(screen.getByText(ko['cowatch.lobby.scrollHint'])).toBeInTheDocument()
    expect(queryShelf()).not.toBeInTheDocument()
    expect(queryShelfSkeleton()).not.toBeInTheDocument()
    expect(titleRequests).toHaveLength(0)

    setIntersecting(true)

    await waitFor(() => expect(roomCards()).toHaveLength(27))
    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.lobby.shelf.title'],
      }),
    ).toBeInTheDocument()
    expect(screen.getByText(ko['cowatch.lobby.end'])).toBeInTheDocument()
    expect(requestedPages()).toStrictEqual(['1'])
  })

  it('조건이 걸린 방 목록 끝에는 작품 칸이 없다', async () => {
    const lobbyRequests: URL[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.url.includes('/v1/visitors/rooms')) {
        lobbyRequests.push(new URL(request.url))
      }
    })
    useLobbyPages({ first: lobbyPage(rooms(3)) })
    useTitleList(titles(39))
    const { router } = await renderApp({
      initialPath: '/cowatch?visibility=public',
    })

    for (const next of ['?cowatchTitleId=17', '?title=방', null]) {
      await screen.findByText(ko['cowatch.lobby.end'])
      expect(roomCards()).toHaveLength(3)
      expect(queryShelf()).not.toBeInTheDocument()
      expect(queryShelfSkeleton()).not.toBeInTheDocument()
      if (next === null) break
      const before = lobbyRequests.length
      act(() => router.history.push(`/cowatch${next}`))
      await waitFor(() => expect(lobbyRequests.length).toBeGreaterThan(before))
    }
    expect(titleRequests).toHaveLength(0)
  })

  it.each(['실패', '0개'] as const)(
    '방이 있을 때 작품 목록이 실패하거나 0개면 그 자리에 아무것도 그리지 않는다 — %s',
    async (answer) => {
      useLobbyPages({ first: lobbyPage(rooms(3)) })
      if (answer === '실패') {
        server.use(
          http.get('*/v1/cowatch/titles', () =>
            HttpResponse.json(
              { type: 'invalid-request', title: '', status: 400, detail: '' },
              { status: 400 },
            ),
          ),
        )
      } else {
        useTitleList([])
      }
      await renderApp({ initialPath: '/cowatch' })

      await waitFor(() => expect(titleRequests).toHaveLength(1))
      await waitFor(() => expect(queryShelfSkeleton()).not.toBeInTheDocument())
      expect(roomCards()).toHaveLength(3)
      expect(screen.getByText(ko['cowatch.lobby.end'])).toBeInTheDocument()
      expect(queryShelf()).not.toBeInTheDocument()
      expect(
        screen.queryByRole('heading', { name: ko['cowatch.lobby.empty.none'] }),
      ).not.toBeInTheDocument()
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    },
  )
})

describe('작품을 골라 둔 만들기 (FDH-261)', () => {
  it.each([
    // 새 입력의 방 제목은 목 프로필 닉네임(meowing)으로 채운 기본값이다.
    { label: '보관본 없음 → 새 입력', draft: null, title: 'meowing의 방' },
    {
      label: '같은 작품 보관본 → 쓰던 입력 그대로',
      draft: a1Draft('3기 정주행'),
      title: '3기 정주행',
    },
    {
      label: '다른 작품 보관본 → 새 입력',
      draft: {
        ...a1Draft('3기 정주행'),
        cowatchTitleId: 23,
        animeTitle: { ko: '예시 작품', en: null },
      },
      title: 'meowing의 방',
    },
  ])(
    '작품 칸에서 작품을 고르면 그 작품을 골라 둔 만들기 창이 열린다 — $label',
    async ({ draft, title }) => {
      if (draft !== null) saveCreateDraft(draft)
      givenReadyExtension()
      setMockSignedIn(true)
      const user = userEvent.setup()
      await renderApp({ initialPath: '/cowatch' })
      await screen.findByRole('heading', {
        name: ko['cowatch.lobby.shelf.title'],
      })

      await user.click(tileOf('진격의 거인'))

      const form = await createForm()
      expect(form.anime).toHaveTextContent('진격의 거인')
      expect(form.title).toHaveValue(title)
      expect(form.publicRadio).toBeChecked()
      expect(readDraftTitleId()).toBe(17)
    },
  )

  it('비회원이 작품을 고른 뒤 로그인하고 돌아오면 그 작품이 골라진 만들기 창이 열린다', async () => {
    // 비회원이 작품을 누를 때 남기는 것(케이스 88) — 복귀 기록과 그 작품의 보관본.
    saveLoginReturn('/cowatch?create=1')
    saveCreateDraft(a1Draft(''))
    givenReadyExtension()
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })

    await waitFor(() =>
      expect(router.state.location.href).toBe('/cowatch?create=1'),
    )
    expect((await createForm()).anime).toHaveTextContent('진격의 거인')
  })

  it('로그인 창을 로그인 없이 닫아 남은 보관본은 로그인 뒤 방 만들기를 열면 그 작품으로 열린다', async () => {
    // 창을 닫으면 기록은 지워지고 보관본만 남는다(케이스 88).
    saveCreateDraft(a1Draft(''))
    givenReadyExtension()
    setMockSignedIn(true)
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })

    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.lobby.create'] }),
    )

    expect((await createForm()).anime).toHaveTextContent('진격의 거인')
  })
})
