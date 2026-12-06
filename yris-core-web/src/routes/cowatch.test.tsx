import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { renderApp } from '@/test/test-utils'
import { lobbyPage, roomSummary } from '@/test/cowatch-fixtures'
import { useAuthStore } from '@/stores/auth-store'
import { i18n } from '@/lib/i18n'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 같이보기 로비 — 첫 진입·조건·카드 표시.
 *
 * 기본 응답은 공용 목(`mocks/cowatch-rooms.ts` — LIVE 30개)이 맡고, 데이터 모양이 케이스 입력이면
 * `server.use()`로 덮는다. 요청 오리진·파라미터는 MSW가 받은 요청 URL로 본다. 무한 스크롤·상태는
 * `cowatch-scroll.test.tsx`, 검색·조건 이동·캐시는 `cowatch-conditions.test.tsx`에 있다.
 *
 * **문구 자체는 검증하지 않는다** — 단언은 번들 값이나 i18n이 만든 결과 문자열을 참조한다.
 */

const lobbyRequests: Request[] = []

beforeEach(() => {
  lobbyRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.url.includes('/v1/visitors/rooms')) lobbyRequests.push(request)
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function lobbyUrls(): URL[] {
  return lobbyRequests.map((request) => new URL(request.url))
}

function cards(): HTMLElement[] {
  return screen.queryAllByRole('article')
}

/** 방제로 카드를 찾는다 — 방제는 카드마다 다르다. */
function cardOf(title: string): HTMLElement {
  const heading = screen.getByRole('heading', { level: 3, name: title })
  const card = heading.closest('article')
  if (card === null) throw new Error(`「${title}」 카드가 없다`)
  return card
}

function tabButton(name: string): HTMLElement {
  return screen.getByRole('button', { name })
}

/** 로비 드롭다운 트리거 — 이름은 숨긴 라벨과 지금 값이다(「작품 작품 전체」). */
function dropdownTrigger(label: string): HTMLElement {
  return screen.getByRole('button', {
    name: (name) => name.startsWith(`${label} `),
  })
}

/** 열린 로비 드롭다운의 후보 라벨 — 가이드 태그·체크 표시를 뺀 첫 글씨만 읽는다. */
function dropdownOptionLabels(label: string): string[] {
  return within(screen.getByRole('listbox', { name: label }))
    .getAllByRole('option')
    .map((option) => option.firstElementChild?.textContent ?? '')
}

/** 카드 본문의 작품명 줄 — 방제 다음의 첫 문단이다(회차 줄은 문단이 아니다). */
function animeLineOf(card: HTMLElement): string {
  return card.querySelector('h3 ~ p')?.textContent ?? ''
}

/** 커버 자리표시 글씨 — 커버 그림이 있으면 빈 문자열. */
function coverLabelOf(card: HTMLElement): string {
  return card.querySelector('.aspect-video')?.textContent ?? ''
}

function useLobbyResponse(page: ReturnType<typeof lobbyPage>) {
  server.use(http.get('*/v1/visitors/rooms', () => HttpResponse.json(page)))
}

describe('로비 첫 진입', () => {
  it('비회원이 들어오면 cowatch 주소로 인증 없이 요청해 카드 24개를 그린다', async () => {
    useAuthStore.getState().clear()
    await renderApp({ initialPath: '/cowatch' })

    await waitFor(() => expect(cards()).toHaveLength(24))
    const r1 = cardOf('진격의 거인 2기 같이 봐요')
    // 작품명은 본문 한 줄(넘치면 말줄임)에 있고, 커버 그림은 대체 텍스트를 비워 두 번 읽히지 않는다.
    expect(within(r1).getByText('진격의 거인')).toHaveClass('truncate')
    expect(r1.querySelector('img')).toHaveAttribute('alt', '')
    expect(
      within(r1).getByText(
        i18n.t('cowatch.room.range', { season: 2, start: 1, end: 12 }),
      ),
    ).toBeInTheDocument()
    expect(
      within(r1).getByText(i18n.t('cowatch.room.now', { episode: 5 })),
    ).toBeInTheDocument()
    expect(within(r1).getByText(/^방장 민우 · .+ 시작$/)).toBeInTheDocument()
    expect(within(r1).getByText('200명')).toHaveAttribute('aria-hidden')
    expect(within(r1).getByText('시청자 200명')).toBeInTheDocument()
    expect(
      within(cardOf('진격 친구들끼리')).getByText(ko['cowatch.room.private']),
    ).toBeInTheDocument()

    const [first] = lobbyRequests
    expect(new URL(first?.url ?? '').origin).toBe('http://localhost:3001')
    expect(first?.headers.get('Authorization')).toBeNull()
    // 서버가 캐시 헤더를 줘도 브라우저 캐시를 쓰지 않는다 — 신선도는 앱 캐시 한 곳이 쥔다.
    expect(first?.cache).toBe('no-cache')
  })

  it('로그인 사용자도 토큰 없이 자격 증명을 빼고 같은 요청을 보낸다', async () => {
    setMockSignedIn(true)
    useAuthStore.getState().setAccessToken('member-token')
    await renderApp({ initialPath: '/cowatch' })

    await waitFor(() => expect(cards()).toHaveLength(24))
    const [first] = lobbyRequests
    expect(first?.headers.get('Authorization')).toBeNull()
    expect(first?.credentials).toBe('omit')
  })

  it('헤더 「같이보기」 링크를 누르면 로비로 간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/' })

    await user.click(screen.getByRole('link', { name: ko['nav.cowatch'] }))

    expect(router.state.location.pathname).toBe('/cowatch')
    expect(ko['nav.cowatch']).toBe(ko['cowatch.lobby.title'])
    expect(
      await screen.findByRole('heading', { name: ko['cowatch.lobby.title'] }),
    ).toBeInTheDocument()
  })

  it('방 만들기와 카드마다 방제를 넣은 참여하기 버튼이 보인다', async () => {
    await renderApp({ initialPath: '/cowatch' })

    await waitFor(() => expect(cards()).toHaveLength(24))
    expect(
      screen.getByRole('button', { name: ko['cowatch.lobby.create'] }),
    ).toBeInTheDocument()
    for (const card of cards()) {
      const title = within(card).getByRole('heading', { level: 3 }).textContent
      expect(
        within(card).getByRole('button', {
          name: i18n.t('cowatch.room.joinLabel', { title }),
        }),
      ).toBeInTheDocument()
    }
  })

  it('로비 제목 옆 칩에 「넷플릭스·TVING·쿠팡플레이에서 볼 수 있어요」를 보이고, 로비 영역 이름은 「같이보기」만 읽힌다', async () => {
    await renderApp({ initialPath: '/cowatch' })

    await waitFor(() => expect(cards()).toHaveLength(24))
    const title = screen.getByRole('heading', {
      level: 1,
      name: ko['cowatch.lobby.title'],
    })
    expect(title.parentElement).toHaveTextContent(
      ko['cowatch.lobby.supportedOtt'],
    )
    expect(
      screen.getByRole('region', { name: ko['cowatch.lobby.title'] }),
    ).toBeInTheDocument()
  })

  it('시청자 0인 방도 알약 「0명」, 읽히는 이름 「시청자 0명」인 카드로 보인다', async () => {
    await renderApp({ initialPath: '/cowatch' })

    await waitFor(() => expect(cards()).toHaveLength(24))
    const card = cardOf('밤샘 진격')
    expect(
      within(card).getByText(i18n.t('cowatch.room.viewers', { count: 0 })),
    ).toHaveAttribute('aria-hidden')
    expect(
      within(card).getByText(i18n.t('cowatch.room.viewersLabel', { count: 0 })),
    ).toBeInTheDocument()
  })
})

describe('로비 조건', () => {
  it('「비번방」 탭을 누르면 주소와 요청에 반영되고 새로고침 뒤에도 같은 탭이다', async () => {
    const user = userEvent.setup()
    const { router, unmount } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    await user.click(tabButton(ko['cowatch.lobby.tab.private']))

    await waitFor(() => expect(cards()).toHaveLength(4))
    expect({ ...router.state.location.search }).toStrictEqual({
      visibility: 'private',
    })
    expect(lobbyUrls().at(-1)?.searchParams.get('visibility')).toBe('PRIVATE')

    const href = router.state.location.href
    unmount()
    await renderApp({ initialPath: href })
    expect(tabButton(ko['cowatch.lobby.tab.private'])).toHaveAttribute(
      'aria-current',
      'page',
    )
  })

  it('작품 후보는 facets 순서로 방 수 없이 보이고 고르면 주소·요청에 작품 ID가 실리며 트리거가 그 작품명이다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    await user.click(dropdownTrigger(ko['cowatch.lobby.anime.label']))
    expect(dropdownOptionLabels(ko['cowatch.lobby.anime.label'])).toStrictEqual(
      [
        ko['cowatch.lobby.anime.all'],
        '진격의 거인',
        '장송의 프리렌',
        '주술회전',
        '예시 작품',
      ],
    )

    await user.click(screen.getByRole('option', { name: /^진격의 거인/ }))
    await waitFor(() => expect(cards()).toHaveLength(12))
    expect({ ...router.state.location.search }).toStrictEqual({
      cowatchTitleId: 17,
    })
    expect(lobbyUrls().at(-1)?.searchParams.get('cowatchTitleId')).toBe('17')
    expect(dropdownTrigger(ko['cowatch.lobby.anime.label'])).toHaveTextContent(
      '진격의 거인',
    )

    await user.click(dropdownTrigger(ko['cowatch.lobby.anime.label']))
    await user.click(
      screen.getByRole('option', {
        name: new RegExp(`^${ko['cowatch.lobby.anime.all']}`),
      }),
    )
    await waitFor(() =>
      expect({ ...router.state.location.search }).toStrictEqual({}),
    )
  })

  it('작품 목록을 열면 검색칸에 포커스가 가고, 치면 요청 없이 후보가 좁혀지며, 닫았다 열면 검색칸이 빈다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    const before = lobbyRequests.length
    const label = ko['cowatch.lobby.anime.label']

    await user.click(dropdownTrigger(label))
    const find = screen.getByRole('textbox', {
      name: ko['cowatch.lobby.anime.find'],
    })
    await waitFor(() => expect(find).toHaveFocus())
    expect(
      screen.getByText(ko['cowatch.lobby.anime.notice']),
    ).toBeInTheDocument()

    await user.type(find, '진격')
    expect(dropdownOptionLabels(label)).toStrictEqual([
      ko['cowatch.lobby.anime.all'],
      '진격의 거인',
    ])

    await user.clear(find)
    await user.type(find, '없는작품')
    expect(dropdownOptionLabels(label)).toStrictEqual([
      ko['cowatch.lobby.anime.all'],
    ])
    expect(
      screen.getByText(ko['cowatch.lobby.anime.findEmpty']),
    ).toBeInTheDocument()
    expect(lobbyRequests).toHaveLength(before)

    await user.keyboard('{Escape}')
    await waitFor(() =>
      expect(screen.queryByRole('listbox', { name: label })).toBeNull(),
    )
    await user.click(dropdownTrigger(label))
    expect(
      screen.getByRole('textbox', { name: ko['cowatch.lobby.anime.find'] }),
    ).toHaveValue('')
    expect(dropdownOptionLabels(label)).toHaveLength(5)
  })

  it('작품 후보마다 이은 가이드가 있으면 「가이드 있음」, 없으면 「가이드 없음」 태그를 붙이고 방 수는 없다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    await user.click(dropdownTrigger(ko['cowatch.lobby.anime.label']))

    const listbox = screen.getByRole('listbox', {
      name: ko['cowatch.lobby.anime.label'],
    })
    const option = (name: string) =>
      within(listbox).getByRole('option', {
        name: (accessible) => accessible.startsWith(name),
      })
    expect(option('진격의 거인')).toHaveTextContent(ko['cowatch.room.guide'])
    expect(option('예시 작품')).toHaveTextContent(ko['cowatch.room.noGuide'])
    expect(option('진격의 거인')).not.toHaveTextContent(/\d/)
    expect(option('예시 작품')).not.toHaveTextContent(/\d/)
  })

  it.each([
    {
      label: '조건 없음',
      path: '/cowatch',
      expected: () => i18n.t('cowatch.lobby.count', { count: 30 }),
    },
    {
      label: '검색어 진격',
      path: '/cowatch?title=진격',
      expected: (total: number) =>
        i18n.t('cowatch.lobby.searchCount', { count: total }),
    },
    {
      label: '비번방 탭만',
      path: '/cowatch?visibility=private',
      expected: (total: number) =>
        i18n.t('cowatch.lobby.count', { count: total }),
    },
  ])(
    '$label이면 방 수 줄이 그 조건의 문구와 total이다',
    async ({ path, expected }) => {
      await renderApp({ initialPath: path })
      await waitFor(() => expect(cards().length).toBeGreaterThan(0))
      const response = await (
        await fetch(lobbyRequests.at(-1)?.url ?? '')
      ).json()

      expect(
        screen.getByText(expected((response as { total: number }).total)),
      ).toBeInTheDocument()
    },
  )

  it('작품과 「공개」 탭을 함께 걸면 그 작품의 공개방만 보인다', async () => {
    await renderApp({
      initialPath: '/cowatch?cowatchTitleId=17&visibility=public',
    })

    await waitFor(() => expect(cards()).toHaveLength(10))
    for (const card of cards()) {
      expect(animeLineOf(card)).toBe('진격의 거인')
      expect(
        within(card).queryByText(ko['cowatch.room.private']),
      ).not.toBeInTheDocument()
    }
  })

  it('허용값이 아닌 주소 값은 기본값으로 요청해 400이 나지 않는다', async () => {
    await renderApp({
      initialPath: `/cowatch?sort=foo&visibility=x&cowatchTitleId=abc&title=${'가'.repeat(51)}`,
    })
    await waitFor(() => expect(cards()).toHaveLength(24))

    const [url] = lobbyUrls()
    expect([...(url?.searchParams.entries() ?? [])]).toStrictEqual([
      ['sort', 'viewer_count_desc'],
    ])
  })

  it('작품 ID 0도 기본값으로 요청한다', async () => {
    await renderApp({ initialPath: '/cowatch?cowatchTitleId=0' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    expect(lobbyUrls()[0]?.searchParams.has('cowatchTitleId')).toBe(false)
  })
})

describe('로비 빈 상태', () => {
  it('조건 없이 0개면 열린 방이 없다는 안내·설명과 첫 방 만들기를 보이고 방 수는 0개다', async () => {
    useLobbyResponse(lobbyPage([]))
    await renderApp({ initialPath: '/cowatch' })

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.lobby.empty.none'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(ko['cowatch.lobby.empty.noneDescription']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['cowatch.lobby.empty.firstRoom'] }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(i18n.t('cowatch.lobby.count', { count: 0 })),
    ).toBeInTheDocument()
  })

  it('비번방 탭과 공개방만 있는 작품을 걸면 조건 결과 없음과 조건 초기화 하나만 보인다', async () => {
    await renderApp({
      initialPath: '/cowatch?visibility=private&cowatchTitleId=31',
    })

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.lobby.empty.filtered'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['cowatch.lobby.empty.reset'] }),
    ).toBeInTheDocument()
    // 「방 만들기」는 탭 줄의 것 하나뿐이다 — 빈 상태에는 없다.
    expect(
      screen.getAllByRole('button', { name: ko['cowatch.lobby.create'] }),
    ).toHaveLength(1)
  })

  it('검색어가 있으면 그 검색어로 열린 방이 없다는 안내·설명과 검색 지우기 하나만 보인다', async () => {
    await renderApp({ initialPath: '/cowatch?title=없는방' })

    expect(
      await screen.findByRole('heading', {
        name: i18n.t('cowatch.lobby.empty.filteredWithQuery', {
          q: '없는방',
          ro: '으로',
        }),
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(ko['cowatch.lobby.empty.queryDescription']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', {
        name: ko['cowatch.lobby.empty.clearSearch'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: ko['cowatch.lobby.empty.reset'] }),
    ).not.toBeInTheDocument()
  })

  it('후보에 없는 작품이면 결과 없음이고 작품 라벨은 「선택한 작품」이다', async () => {
    await renderApp({ initialPath: '/cowatch?cowatchTitleId=999' })

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.lobby.empty.filtered'],
      }),
    ).toBeInTheDocument()
    expect(dropdownTrigger(ko['cowatch.lobby.anime.label'])).toHaveTextContent(
      ko['cowatch.lobby.anime.selected'],
    )
  })

  it('「조건 초기화」는 방 종류·작품·검색어만 빼고 정렬은 남긴다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({
      initialPath:
        '/cowatch?visibility=private&cowatchTitleId=31&sort=created_at_desc',
    })

    await user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.lobby.empty.reset'],
      }),
    )

    expect({ ...router.state.location.search }).toStrictEqual({
      sort: 'created_at_desc',
    })
  })

  it('비번방 탭에서 검색 결과가 없을 때 「검색 지우기」는 검색어만 빼고 탭을 남기며 입력칸을 비우고 포커스를 옮긴다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({
      initialPath: '/cowatch?visibility=private&title=나루토',
    })

    expect(
      await screen.findByRole('heading', {
        name: i18n.t('cowatch.lobby.empty.filteredWithQuery', {
          q: '나루토',
          ro: '로',
        }),
      }),
    ).toBeInTheDocument()
    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.lobby.empty.clearSearch'],
      }),
    )

    expect({ ...router.state.location.search }).toStrictEqual({
      visibility: 'private',
    })
    const input = screen.getByRole('textbox', {
      name: ko['cowatch.lobby.search.label'],
    })
    expect(input).toHaveValue('')
    expect(input).toHaveFocus()
  })

  it.each([
    { label: 'ㄹ 받침', q: '서울', ro: '로' },
    { label: '영문', q: 'abc', ro: '로' },
  ])('$label 검색어 뒤 조사는 「$ro」다', async ({ q, ro }) => {
    await renderApp({ initialPath: `/cowatch?title=${q}` })

    expect(
      await screen.findByRole('heading', {
        name: i18n.t('cowatch.lobby.empty.filteredWithQuery', { q, ro }),
      }),
    ).toBeInTheDocument()
  })
})

describe('로비 응답 모양 오류', () => {
  it('시작 시각이 날짜가 아닌 응답은 첫 페이지 오류로 보인다', async () => {
    useLobbyResponse(
      lobbyPage([roomSummary({ roomId: 'r_1', createdAt: 'yesterday' })]),
    )
    await renderApp({ initialPath: '/cowatch' })

    expect(await screen.findByRole('alert')).toHaveTextContent(
      ko['cowatch.lobby.error'],
    )
    expect(cards()).toHaveLength(0)
  })
})

describe('로비 카드 표시', () => {
  it('닉네임이 없으면 방장 줄이 「n분 전 시작」만이다', async () => {
    useLobbyResponse(
      lobbyPage([
        roomSummary({
          roomId: 'r_1',
          title: '닉네임 없는 방',
          host: { userId: 'u', nickname: null, nicknameCode: null },
          createdAt: new Date(Date.now() - 3 * 60_000).toISOString(),
        }),
      ]),
    )
    await renderApp({ initialPath: '/cowatch' })

    const card = await screen.findByRole('article')
    const startedAgo = new Intl.RelativeTimeFormat('ko', {
      numeric: 'auto',
    }).format(-3, 'minute')
    // 방장 줄이 시작 시각 줄 하나와 정확히 같다 — 「방장」 접두도 구분점도 없다.
    expect(
      within(card).getByText(
        i18n.t('cowatch.room.started', { time: startedAgo }),
      ),
    ).toBeInTheDocument()
  })

  it.each([
    { label: '12분 전 생성', agoMs: 12 * 60_000, started: '12분 전 시작' },
    { label: '30초 전 생성', agoMs: 30_000, started: '방금 시작' },
  ])(
    '$label이면 방장 줄이 「방장 유하 · $started」다',
    async ({ agoMs, started }) => {
      useLobbyResponse(
        lobbyPage([
          roomSummary({
            roomId: 'r_1',
            host: { userId: 'u', nickname: '유하', nicknameCode: '000001' },
            createdAt: new Date(Date.now() - agoMs).toISOString(),
          }),
        ]),
      )
      await renderApp({ initialPath: '/cowatch' })

      const card = await screen.findByRole('article')
      expect(
        within(card).getByText(`방장 유하 · ${started}`),
      ).toBeInTheDocument()
    },
  )

  it('지원 목록에서 빠진 작품은 파싱되고 작품 정보 없음·자리표시·회차 정보 없음·가이드 없음으로 그린다', async () => {
    useLobbyResponse(
      lobbyPage([
        roomSummary({
          roomId: 'r_1',
          title: '빠진 작품 방',
          anime: {
            cowatchTitleId: 99,
            animeId: null,
            title: { ko: null, en: null },
            coverAssetUrl: null,
            bannerAssetUrl: null,
          },
          episodeRange: {
            start: { cowatchEpisodeId: 1, season: null, episode: null },
            end: { cowatchEpisodeId: 2, season: null, episode: null },
          },
          nowEpisode: { cowatchEpisodeId: 1, season: null, episode: null },
        }),
      ]),
    )
    await renderApp({ initialPath: '/cowatch' })

    const card = await screen.findByRole('article')
    // 커버 자리표시와 작품명 줄 둘 다.
    expect(
      within(card).getAllByText(ko['cowatch.room.animeUnknown']),
    ).toHaveLength(2)
    expect(card.querySelector('img')).toBeNull()
    expect(
      within(card).getByText(ko['cowatch.room.rangeUnknown']),
    ).toBeInTheDocument()
    expect(
      within(card).getByText(ko['cowatch.room.noGuide']),
    ).toBeInTheDocument()
    expect(within(card).queryByText(/^지금 /)).not.toBeInTheDocument()
  })

  it('모르는 방 종류 값과 여분 필드가 와도 그리고 잠금 표시는 없다', async () => {
    useLobbyResponse(
      lobbyPage([
        {
          ...roomSummary({ roomId: 'r_1', title: '새 종류 방' }),
          visibility: 'FRIENDS',
          mood: 'cozy',
        } as never,
      ]),
    )
    await renderApp({ initialPath: '/cowatch' })

    const card = await screen.findByRole('article')
    expect(within(card).getByText('새 종류 방')).toBeInTheDocument()
    expect(
      within(card).queryByText(ko['cowatch.room.private']),
    ).not.toBeInTheDocument()
  })

  it('한 시즌 방은 화만, 시즌을 걸치는 방은 시즌을 붙여 회차를 표기한다', async () => {
    useLobbyResponse(
      lobbyPage([
        roomSummary({
          roomId: 'r_1',
          title: '한 시즌 방',
          episodeRange: {
            start: { cowatchEpisodeId: 1, season: 1, episode: 1 },
            end: { cowatchEpisodeId: 4, season: 1, episode: 4 },
          },
          nowEpisode: { cowatchEpisodeId: 3, season: 1, episode: 3 },
        }),
        roomSummary({
          roomId: 'r_2',
          title: '걸치는 방',
          episodeRange: {
            start: { cowatchEpisodeId: 5, season: 1, episode: 5 },
            end: { cowatchEpisodeId: 104, season: 2, episode: 4 },
          },
          nowEpisode: { cowatchEpisodeId: 103, season: 2, episode: 3 },
        }),
      ]),
    )
    await renderApp({ initialPath: '/cowatch' })
    await screen.findAllByRole('article')

    const single = cardOf('한 시즌 방')
    expect(within(single).getByText('지금 3화')).toBeInTheDocument()
    expect(within(single).getByText('시즌 1 · 1~4화')).toBeInTheDocument()
    const cross = cardOf('걸치는 방')
    expect(within(cross).getByText('지금 시즌 2 · 3화')).toBeInTheDocument()
    expect(
      within(cross).getByText('시즌 1 5화 → 시즌 2 4화'),
    ).toBeInTheDocument()
  })

  it('비번방은 잠금 표시, 이은 가이드가 없는 작품은 「가이드 없음」, 있는 작품은 표시가 없다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    expect(
      within(cardOf('예시 작품 비번방')).getByText(ko['cowatch.room.private']),
    ).toBeInTheDocument()
    expect(
      within(cardOf('예시 작품 비번방')).getByText(ko['cowatch.room.noGuide']),
    ).toBeInTheDocument()
    expect(
      within(cardOf('진격의 거인 2기 같이 봐요')).queryByText(
        ko['cowatch.room.noGuide'],
      ),
    ).not.toBeInTheDocument()
  })

  it('커버가 있으면 받은 주소 그대로·빈 대체 텍스트·지연 로딩으로 그린다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    const cover = cardOf('진격의 거인 2기 같이 봐요').querySelector('img')
    expect(cover).toHaveAttribute('alt', '')
    expect(cover).toHaveAttribute('src', '/covers/101.svg')
    expect(cover).toHaveAttribute('loading', 'lazy')
  })

  it('커버가 없으면 그림 없이 작품명 자리표시를 그린다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    const card = cardOf('주술회전 1기에서 2기로')
    expect(card.querySelector('img')).toBeNull()
    expect(coverLabelOf(card)).toBe('주술회전')
  })

  it('커버를 불러오지 못하면 자리표시로 바뀌고 카드는 그대로다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    const card = cardOf('진격의 거인 2기 같이 봐요')

    // 그림 로딩 실패는 사용자 상호작용이 아니라 브라우저 사건이라 직접 낸다.
    act(() => {
      card.querySelector('img')?.dispatchEvent(new Event('error'))
    })

    expect(card.querySelector('img')).toBeNull()
    expect(coverLabelOf(card)).toBe('진격의 거인')
    expect(
      within(card).getByRole('heading', { name: '진격의 거인 2기 같이 봐요' }),
    ).toBeInTheDocument()
  })

  it('목록용·배너용 포스터가 다른 방이면 로비 카드는 목록용 포스터를 그린다', async () => {
    const listPoster = 'https://cdn.yris.test/covers/aot.jpg'
    useLobbyResponse(
      lobbyPage([
        roomSummary({
          roomId: 'r_1',
          title: '포스터 두 장 방',
          anime: {
            cowatchTitleId: 17,
            animeId: 9,
            title: { ko: '진격의 거인', en: 'Attack on Titan' },
            coverAssetUrl: listPoster,
            bannerAssetUrl: 'https://cdn.yris.test/banners/aot.jpg',
          },
        }),
      ]),
    )
    await renderApp({ initialPath: '/cowatch' })

    const card = await screen.findByRole('article')
    expect(card.querySelector('img')).toHaveAttribute('src', listPoster)
  })
})

describe('로비 표시 언어', () => {
  it('영어 화면은 UI를 en 번들로, 방제는 원문, 작품명은 en 값 — 없으면 ko 값으로 그린다', async () => {
    await renderApp({ initialPath: '/cowatch', language: 'en' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    expect(
      screen.getByRole('heading', { name: en['cowatch.lobby.title'] }),
    ).toBeInTheDocument()
    expect(screen.getByText('30 open rooms')).toBeInTheDocument()
    expect(animeLineOf(cardOf('진격의 거인 2기 같이 봐요'))).toBe(
      'Attack on Titan',
    )
    expect(animeLineOf(cardOf('예시 작품 비번방'))).toBe('예시 작품')
  })

  it('영어 화면에서 방이 1개면 단수로 센다', async () => {
    useLobbyResponse(lobbyPage([roomSummary({ roomId: 'r_1' })]))
    await renderApp({ initialPath: '/cowatch', language: 'en' })

    expect(await screen.findByText('1 open room')).toBeInTheDocument()
  })

  it('작품 후보 라벨도 같은 규칙으로 고르고, 두 언어 모두 없는 작품은 작품 정보 없음이다', async () => {
    const user = userEvent.setup()
    useLobbyResponse(
      lobbyPage([roomSummary({ roomId: 'r_1' })], {
        facets: {
          animes: [
            {
              cowatchTitleId: 17,
              animeId: 9,
              title: { ko: '진격의 거인', en: 'Attack on Titan' },
              roomCount: 3,
            },
            {
              cowatchTitleId: 23,
              animeId: null,
              title: { ko: '예시 작품', en: null },
              roomCount: 2,
            },
            {
              cowatchTitleId: 50,
              animeId: null,
              title: { ko: '', en: null },
              roomCount: 1,
            },
          ],
        },
      }),
    )
    await renderApp({ initialPath: '/cowatch', language: 'en' })
    await screen.findByRole('article')

    await user.click(dropdownTrigger(en['cowatch.lobby.anime.label']))
    expect(dropdownOptionLabels(en['cowatch.lobby.anime.label'])).toStrictEqual(
      [
        en['cowatch.lobby.anime.all'],
        'Attack on Titan',
        '예시 작품',
        en['cowatch.room.animeUnknown'],
      ],
    )
  })

  it('로비를 연 채 표시 언어를 바꾸면 요청 없이 작품명만 바뀐다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))
    const before = lobbyRequests.length

    await act(async () => {
      await i18n.changeLanguage('en')
    })

    expect(animeLineOf(cardOf('진격의 거인 2기 같이 봐요'))).toBe(
      'Attack on Titan',
    )
    expect(lobbyRequests).toHaveLength(before)
    await act(async () => {
      await i18n.changeLanguage('ko')
    })
  })

  it('R1은 기본 목에서 시청자 많은 순 첫 카드다', async () => {
    await renderApp({ initialPath: '/cowatch' })
    await waitFor(() => expect(cards()).toHaveLength(24))

    expect(
      within(cards()[0] as HTMLElement).getByRole('heading', { level: 3 }),
    ).toHaveTextContent('진격의 거인 2기 같이 봐요')
    expect(MOCK_ROOM_R1_ID).toBe('r_00000000000070008000000000000101')
  })
})
