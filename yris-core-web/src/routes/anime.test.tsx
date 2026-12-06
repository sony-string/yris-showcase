import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { animeCatalog, setMockSignedIn } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import { setEpisodePicker } from '@/lib/episode-picker'
import { readingHistoryAdapter } from '@/lib/reading-history'
import { markSessionHint } from '@/lib/session-hint'
import { STORAGE_KEYS } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'

/** 기본 핸들러 응답을 유지한 채 /v1/anime 요청 URL만 기록한다. */
function trackAnimeRequests() {
  const urls: URL[] = []
  server.use(
    http.get('*/v1/anime', ({ request }) => {
      urls.push(new URL(request.url))
      return HttpResponse.json({
        items: animeCatalog.map((anime) => ({
          animeId: anime.animeId,
          title: anime.title.ko,
          coverAssetUrl: anime.coverAssetUrl,
          genreCode: anime.genreCode,
          totalEpisodes: anime.totalEpisodes,
          recentView: null,
        })),
      })
    }),
  )
  return urls
}

/** 부트 refresh가 목 세션을 재확정해도 유지되도록 목·스토어를 함께 로그인으로 둔다. */
function givenSignedIn() {
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

/** 비로그인 확정 — 부트 refresh 대기 없이 곧바로 액션이 활성화된다. */
function givenAnonymous() {
  useAuthStore.getState().clear()
}

describe('AnimePage', () => {
  afterEach(() => {
    vi.useRealTimers()
    setEpisodePicker(null)
  })

  it('작품 3장이 응답 순서대로 렌더되고 선택 필드 결측은 그 필드만 생략된다 (#1·#2·#5·#6)', async () => {
    const urls = trackAnimeRequests()
    await renderApp({ initialPath: '/anime' })
    const cards = await screen.findAllByRole('article')
    expect(cards).toHaveLength(animeCatalog.length)
    // 가이드 유무가 같은 작품끼리는 응답 배열 순서 그대로다
    expect(within(cards[0]).getByRole('heading')).toHaveTextContent(
      '강철의 연금술사',
    )
    expect(within(cards[2]).getByRole('heading')).toHaveTextContent(
      '진격의 거인: 최종장',
    )
    // 커버 <img alt={title}> — 서버 조립 절대 URL 그대로, FE prepend 없음
    expect(
      within(cards[0]).getByRole('img', { name: '강철의 연금술사' }),
    ).toHaveAttribute('src', animeCatalog[0].coverAssetUrl)
    // degrade — 3번 카드는 장르·화수 결측이어도 제목·커버 렌더
    expect(within(cards[0]).getByText('총 64화')).toBeInTheDocument()
    expect(within(cards[2]).queryByText(/화$/)).not.toBeInTheDocument()
    // 빈 검색어면 q 파라미터를 붙이지 않는다 (#41)
    expect(urls.length).toBeGreaterThan(0)
    expect(urls.every((url) => !url.searchParams.has('q'))).toBe(true)
    // 결과 영역 aria-live 고지 (#47) — 결과 개수가 polite 리전으로 읽힌다
    expect(screen.getByText('작품 3개')).toHaveAttribute('aria-live', 'polite')
  })

  it('빈 목록이면 anime.list.empty 안내를 보인다 (#7)', async () => {
    server.use(http.get('*/v1/anime', () => HttpResponse.json({ items: [] })))
    await renderApp({ initialPath: '/anime' })
    expect(
      await screen.findByText('게시된 작품이 아직 없어요'),
    ).toBeInTheDocument()
  })

  it('5xx면 오류 안내로 대체되고 재시도가 동작하며 셸은 생존한다 (#11·#12·#38)', async () => {
    server.use(
      http.get('*/v1/anime', () => new HttpResponse(null, { status: 500 })),
    )
    await renderApp({ initialPath: '/anime' })
    expect(
      await screen.findByText('목록을 불러오지 못했어요'),
    ).toBeInTheDocument()
    expect(screen.getByRole('navigation')).toBeInTheDocument()
    // 서버 복구 후 재시도 → 목록 렌더
    server.resetHandlers()
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: '다시 시도' }))
    expect(await screen.findAllByRole('article')).toHaveLength(
      animeCatalog.length,
    )
  })

  it('required 필드 누락 응답은 degrade하지 않고 오류로 흐른다 (#8)', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [{ animeId: 1, coverAssetUrl: 'https://x/c.jpg' }],
        }),
      ),
    )
    await renderApp({ initialPath: '/anime' })
    expect(
      await screen.findByText('목록을 불러오지 못했어요'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
  })

  it('커버 없는 작품이 있어도 목록이 살아 있고 그 카드의 커버 자리에 「커버 준비 중」 자리표시가 선다 (#56)', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            {
              animeId: 6,
              title: '장송의 프리렌',
              coverAssetUrl: null,
              genreCode: null,
              totalEpisodes: null,
              recentView: null,
            },
            {
              animeId: 1,
              title: '강철의 연금술사',
              coverAssetUrl: 'https://cdn.yris.test/covers/1.jpg',
              genreCode: null,
              totalEpisodes: null,
              recentView: null,
            },
          ],
        }),
      ),
    )
    await renderApp({ initialPath: '/anime' })
    const cards = await screen.findAllByRole('article')
    expect(cards).toHaveLength(2)
    expect(
      screen.queryByText('목록을 불러오지 못했어요'),
    ).not.toBeInTheDocument()
    // 커버 없는 카드 — 그림 없이 자리표시, 제목·진입 액션은 그대로
    expect(within(cards[0]).getByText('커버 준비 중')).toBeInTheDocument()
    expect(within(cards[0]).queryByRole('img')).not.toBeInTheDocument()
    expect(within(cards[0]).getByRole('heading')).toHaveTextContent(
      '장송의 프리렌',
    )
    expect(
      within(cards[0]).getByRole('button', { name: '가이드 보기' }),
    ).toBeInTheDocument()
    // 커버 있는 카드는 영향이 없다
    expect(
      within(cards[1]).getByRole('img', { name: '강철의 연금술사' }),
    ).toBeInTheDocument()
    expect(within(cards[1]).queryByText('커버 준비 중')).not.toBeInTheDocument()
  })

  it('커버 그림을 불러오지 못하면 그 카드의 커버 자리에 「커버를 불러오지 못했어요」 표시가 선다 (#57)', async () => {
    await renderApp({ initialPath: '/anime' })
    const cards = await screen.findAllByRole('article')
    // 그림 로드 실패는 사용자 상호작용이 아니라 브라우저가 내는 이벤트라 userEvent로 만들 수 없다.
    fireEvent.error(
      within(cards[0]).getByRole('img', { name: '강철의 연금술사' }),
    )
    expect(
      within(cards[0]).getByText('커버를 불러오지 못했어요'),
    ).toBeInTheDocument()
    expect(within(cards[0]).queryByText('커버 준비 중')).not.toBeInTheDocument()
    // 다른 카드의 그림은 그대로다
    expect(within(cards[1]).getByRole('img')).toBeInTheDocument()
  })

  describe('볼 수 있는 가이드가 없는 작품 (SPEC-FDH-27-entry F11~F14)', () => {
    /** 가이드 열람 가능 여부만 다른 카드 한 장 — `hasViewableGuide`를 넘기지 않으면 필드 자체가 빠진다(구서버 응답). */
    function card(
      animeId: number,
      title: string,
      extra: Record<string, unknown> = {},
    ) {
      return {
        animeId,
        title,
        coverAssetUrl: `https://cdn.yris.test/covers/${animeId}.jpg`,
        genreCode: null,
        totalEpisodes: null,
        recentView: null,
        ...extra,
      }
    }

    function givenAnime(...items: ReturnType<typeof card>[]) {
      server.use(http.get('*/v1/anime', () => HttpResponse.json({ items })))
    }

    it('볼 수 있는 가이드가 없다고 확정된 작품은 「준비 중」 배지와 「가이드 요청」 버튼을 보이고 커버 그림은 그대로다', async () => {
      givenAnonymous()
      givenAnime(card(6, '장송의 프리렌', { hasViewableGuide: false }))
      await renderApp({ initialPath: '/anime' })
      const [frieren] = await screen.findAllByRole('article')
      expect(within(frieren).getByText('준비 중')).toBeInTheDocument()
      expect(
        await within(frieren).findByRole('button', {
          name: '가이드 요청',
          pressed: false,
        }),
      ).toBeEnabled()
      expect(
        within(frieren).queryByRole('button', { name: '가이드 보기' }),
      ).not.toBeInTheDocument()
      expect(
        within(frieren).getByRole('img', { name: '장송의 프리렌' }),
      ).toBeInTheDocument()
      expect(
        within(frieren).queryByText('가이드 준비 중'),
      ).not.toBeInTheDocument()
    })

    it('가이드 준비 중인 작품은 목록 뒤로 가고, 같은 쪽 안에서는 응답 순서가 유지된다 (F15)', async () => {
      givenAnime(
        card(1, '준비 중 A', { hasViewableGuide: false }),
        card(2, '있음', { hasViewableGuide: true }),
        card(3, '준비 중 B', { hasViewableGuide: false }),
        card(4, '모름', { hasViewableGuide: null }),
        card(5, '구서버'),
      )
      await renderApp({ initialPath: '/anime' })
      const cards = await screen.findAllByRole('article')
      expect(
        cards.map((each) => within(each).getByRole('heading').textContent),
      ).toEqual(['있음', '모름', '구서버', '준비 중 A', '준비 중 B'])
    })

    it('볼 수 있는 가이드가 있거나 판정하지 못한 작품은 평소 카드다 — true · null · 필드 부재 (F12)', async () => {
      givenAnime(
        card(1, '있음', { hasViewableGuide: true }),
        card(2, '모름', { hasViewableGuide: null }),
        card(3, '구서버'),
      )
      await renderApp({ initialPath: '/anime' })
      const cards = await screen.findAllByRole('article')
      expect(cards).toHaveLength(3)
      for (const each of cards) {
        expect(
          within(each).getByRole('button', { name: '가이드 보기' }),
        ).toBeEnabled()
      }
    })

    it('커버도 없는 작품은 커버 자리표시가 그대로 나오고 「준비 중」 배지가 함께 선다 (F13)', async () => {
      givenAnime(
        card(6, '장송의 프리렌', {
          coverAssetUrl: null,
          hasViewableGuide: false,
        }),
      )
      await renderApp({ initialPath: '/anime' })
      const [frieren] = await screen.findAllByRole('article')
      expect(within(frieren).getByText('커버 준비 중')).toBeInTheDocument()
      expect(within(frieren).getByText('준비 중')).toBeInTheDocument()
    })

    it('영어 화면에서는 배지와 요청 버튼 문구가 영어다 (F14)', async () => {
      givenAnime(card(6, 'Frieren', { hasViewableGuide: false }))
      await renderApp({ initialPath: '/anime', language: 'en' })
      const [frieren] = await screen.findAllByRole('article')
      expect(within(frieren).getByText('Coming soon')).toBeInTheDocument()
      expect(
        within(frieren).getByRole('button', { name: 'Request guide' }),
      ).toBeInTheDocument()
    })
  })

  it('디바운스 300ms — 글자 단위 연속 입력에 요청 1회, 입력 되감기 없음 (#36)', async () => {
    await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')
    const urls = trackAnimeRequests()
    vi.useFakeTimers()
    const input = screen.getByRole('searchbox', { name: '작품 검색' })
    // 키 입력을 글자 단위로 재현 — 값 일괄 주입은 입력 버퍼 되감기 결함을 놓친다(SPEC #36)
    for (const value of ['a', 'aa', 'aaa', 'aaaa', 'aaaaa']) {
      fireEvent.change(input, { target: { value } })
      await vi.advanceTimersByTimeAsync(50)
    }
    expect(urls.filter((url) => url.searchParams.has('q'))).toHaveLength(0)
    await vi.advanceTimersByTimeAsync(300)
    vi.useRealTimers()
    await waitFor(() =>
      expect(
        urls.filter((url) => url.searchParams.get('q') === 'aaaaa'),
      ).toHaveLength(1),
    )
    expect(urls.filter((url) => url.searchParams.has('q'))).toHaveLength(1)
    expect(input).toHaveValue('aaaaa')
  })

  it('IME 조합 중에는 요청·URL 동기화가 없고 조합 종료 후 1회 발행된다 (#54)', async () => {
    const { router } = await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')
    const urls = trackAnimeRequests()
    vi.useFakeTimers()
    const input = screen.getByRole('searchbox', { name: '작품 검색' })
    fireEvent.compositionStart(input)
    fireEvent.change(input, { target: { value: '연' } })
    fireEvent.change(input, { target: { value: '연금' } })
    await vi.advanceTimersByTimeAsync(500)
    // 조합 중 — 요청 0회 · URL 그대로 (?q= 자모 잔존 없음)
    expect(urls.filter((url) => url.searchParams.has('q'))).toHaveLength(0)
    expect(router.state.location.search).toEqual({})
    fireEvent.compositionEnd(input)
    await vi.advanceTimersByTimeAsync(300)
    vi.useRealTimers()
    await waitFor(() =>
      expect(
        urls.filter((url) => url.searchParams.get('q') === '연금'),
      ).toHaveLength(1),
    )
  })

  it('?q= 직접 진입이면 입력이 복원되고 요청 1회로 결과를 렌더한다 (#40)', async () => {
    const urls = trackAnimeRequests()
    await renderApp({ initialPath: '/anime?q=%EC%97%B0%EA%B8%88' })
    await screen.findAllByRole('article')
    expect(screen.getByRole('searchbox', { name: '작품 검색' })).toHaveValue(
      '연금',
    )
    expect(urls).toHaveLength(1)
    expect(urls[0].searchParams.get('q')).toBe('연금')
  })

  it('0건을 본 뒤 검색어를 지우면 placeholder 구간에 빈 목록 안내가 새지 않는다 (#55·#31·#37)', async () => {
    let release: (() => void) | undefined
    server.use(
      http.get('*/v1/anime', ({ request }) => {
        const q = new URL(request.url).searchParams.get('q')
        if (q === 'zzzz') {
          return HttpResponse.json({ items: [] })
        }
        // 검색어를 지운 뒤의 재조회를 지연시켜 placeholder 구간을 고정한다
        return new Promise((resolve) => {
          release = () =>
            resolve(
              HttpResponse.json({
                items: animeCatalog.map((anime) => ({
                  animeId: anime.animeId,
                  title: anime.title.ko,
                  coverAssetUrl: anime.coverAssetUrl,
                  genreCode: anime.genreCode,
                  totalEpisodes: anime.totalEpisodes,
                  recentView: null,
                })),
              }),
            )
        })
      }),
    )
    await renderApp({ initialPath: '/anime?q=zzzz' })
    // 결과 없음 안내 + 검색어 지우기 어포던스 (#31) — FDH-14가 안내에 검색어를 넣고 지우기를
    // 입력칸 안으로 옮겼다. 상자가 사라진 뒤에도 지울 수 있어야 한다는 것이 그 이유다.
    expect(
      await screen.findByText('‘zzzz’에 맞는 작품이 없어요'),
    ).toBeInTheDocument()
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: '검색어 지우기' }))
    // placeholder(이전 키의 빈 배열) 구간 — 빈 목록 안내 억제
    await waitFor(() => expect(release).toBeDefined())
    expect(
      screen.queryByText('게시된 작품이 아직 없어요'),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByText('‘zzzz’에 맞는 작품이 없어요'),
    ).not.toBeInTheDocument()
    release?.()
    // 새 응답 도착 후 전량 렌더
    expect(await screen.findAllByRole('article')).toHaveLength(
      animeCatalog.length,
    )
  })

  it('언어를 전환하면 ?q=는 유지된 채 lang 세그먼트만 바뀌어 재조회한다 (#45)', async () => {
    const { router } = await renderApp({
      initialPath: '/anime?q=%EC%97%B0%EA%B8%88',
    })
    await screen.findByRole('heading', { name: '강철의 연금술사' })
    const user = userEvent.setup()
    await user.selectOptions(
      screen.getByRole('combobox', { name: '표시 언어' }),
      'en',
    )
    // 기본 목이 lang을 해소하므로 같은 작품이 영문 제목으로 렌더된다
    expect(
      await screen.findByRole('heading', { name: 'Fullmetal Alchemist' }),
    ).toBeInTheDocument()
    expect(router.state.location.search).toEqual({ q: '연금' })
  })

  it('헤더 검색 진입점으로 착지하면 검색어가 실리고 검색 입력에 초점이 온다 (#42)', async () => {
    const { router } = await renderApp({ initialPath: '/' })
    const user = userEvent.setup()
    await user.type(
      screen.getByRole('searchbox', { name: '작품, 가이드 검색' }),
      '연금',
    )
    await user.click(screen.getByRole('button', { name: '검색' }))
    const input = await screen.findByRole('searchbox', { name: '작품 검색' })
    expect(router.state.location.pathname).toBe('/anime')
    expect(router.state.location.search).toEqual({ q: '연금' })
    expect(input).toHaveValue('연금')
    await waitFor(() => expect(input).toHaveFocus())
  })

  it('네비 진입점 착지는 /anime로 이동하되 초점을 옮기지 않는다 (#43)', async () => {
    const { router } = await renderApp({ initialPath: '/' })
    const user = userEvent.setup()
    await user.click(screen.getByRole('link', { name: '애니 가이드' }))
    const input = await screen.findByRole('searchbox', { name: '작품 검색' })
    expect(router.state.location.pathname).toBe('/anime')
    expect(input).not.toHaveFocus()
  })

  // ── FDH-111(entry) — 판정·모달·보류 (SPEC-FDH-27-entry §4 F1~F10 · E-f: 진입 = 항상 모달) ──

  it('F1 — 로그인 판정값(recentView)이 모달의 초기 문맥이 되고 추가 조회 왕복이 없다', async () => {
    givenSignedIn()
    const listRequests: string[] = []
    server.events.on('request:start', ({ request }) => {
      if (new URL(request.url).pathname.endsWith('/v1/anime')) {
        listRequests.push(request.url)
      }
    })
    try {
      const { router } = await renderApp({ initialPath: '/anime' })
      await screen.findAllByRole('article')
      // 셸 호스트가 실물을 등록한 뒤 픽스처로 덮는다 — 진입 로직의 계약(포트 입력·반환 소비)
      // 검증이 목적이라 실물 모달 UI는 EpisodePickerHost.test가 따로 본다.
      const openedWith: Array<{ season: number; episode: number }> = []
      setEpisodePicker({
        open: (request) => {
          openedWith.push(request.current)
          return Promise.resolve({ season: 1, episode: 9, method: 'list' })
        },
      })
      const entry = screen.getAllByRole('button', { name: '가이드 보기' })[0]
      await waitFor(() => expect(entry).toBeEnabled())
      const requestsBeforeClick = listRequests.length
      const user = userEvent.setup()
      await user.click(entry)
      // 기본 목: 인증 요청이면 1번 작품에 recentView {1, 8} — 직행이 아니라 초기 문맥이다(E-f).
      expect(openedWith).toEqual([{ season: 1, episode: 8 }])
      await waitFor(() =>
        expect(router.state.location.pathname).toBe('/anime/1/guide/1/9'),
      )
      // 판정값 해소는 재조회를 만들지 않는다 — 목록 요청 수 불변(F1 "추가 조회 왕복 없음").
      expect(listRequests.length).toBe(requestsBeforeClick)
      // 진입은 로컬 이력을 만지지 않는다(F10 · SC-3 — D-40 로그인 중 로컬 무기록).
      expect(
        window.localStorage.getItem(STORAGE_KEYS.readingHistory),
      ).toBeNull()
    } finally {
      server.events.removeAllListeners('request:start')
    }
  })

  it('F2 — 비로그인이면 로컬 어댑터의 최근 조회가 같은 방식으로 초기 문맥이 된다(출처만 로컬)', async () => {
    givenAnonymous()
    readingHistoryAdapter.recordRecentView(2, { season: 2, episode: 3 })
    const { router } = await renderApp({ initialPath: '/anime' })
    const cards = await screen.findAllByRole('article')
    const openedWith: Array<{ season: number; episode: number }> = []
    setEpisodePicker({
      open: (request) => {
        openedWith.push(request.current)
        return Promise.resolve({ season: 2, episode: 4, method: 'list' })
      },
    })
    const entry = within(cards[1]).getByRole('button', { name: '가이드 보기' })
    await waitFor(() => expect(entry).toBeEnabled())
    const user = userEvent.setup()
    await user.click(entry)
    expect(openedWith).toEqual([{ season: 2, episode: 3 }])
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/2/guide/2/4'),
    )
  })

  it('F3 — 이력이 없으면 모달이 1화 초기값으로 열리고 확정 회차의 정규형 URL로 이동한다', async () => {
    givenAnonymous()
    const openedWith: Array<{ season: number; episode: number }> = []
    const { router } = await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')
    setEpisodePicker({
      open: (request) => {
        openedWith.push(request.current)
        return Promise.resolve({ season: 2, episode: 5, method: 'list' })
      },
    })
    const entry = screen.getAllByRole('button', { name: '가이드 보기' })[0]
    await waitFor(() => expect(entry).toBeEnabled())
    const user = userEvent.setup()
    await user.click(entry)
    expect(openedWith).toEqual([{ season: 1, episode: 1 }])
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/1/guide/2/5'),
    )
  })

  it('F4 — 모달을 미선택으로 닫으면 라우팅이 없고 로컬 이력도 변하지 않는다', async () => {
    givenAnonymous()
    const snapshotBefore = window.localStorage.getItem(
      STORAGE_KEYS.readingHistory,
    )
    const { router } = await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')
    setEpisodePicker({ open: () => Promise.resolve(null) })
    const entry = screen.getAllByRole('button', { name: '가이드 보기' })[0]
    await waitFor(() => expect(entry).toBeEnabled())
    const user = userEvent.setup()
    await user.click(entry)
    // 취소는 무동작이다(FR-6) — 이동도, 이력 기록도 없다(F10 · SC-3).
    expect(router.state.location.pathname).toBe('/anime')
    expect(window.localStorage.getItem(STORAGE_KEYS.readingHistory)).toBe(
      snapshotBefore,
    )
  })

  it('F5 — picker 미등록이면 착지 리다이렉트를 거쳐 정규형 가이드 URL에 도착한다(방어 폴백)', async () => {
    givenAnonymous()
    const { router } = await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')
    // FDH-100 도착으로 셸 호스트가 항상 등록한다 — 미등록은 명시 해제로만 재현되는 방어 경로다.
    act(() => setEpisodePicker(null))
    const entry = screen.getAllByRole('button', { name: '가이드 보기' })[0]
    await waitFor(() => expect(entry).toBeEnabled())
    const user = userEvent.setup()
    // 비로그인 + 이력 없음 + picker 미등록 → 착지 리다이렉트가 1화로 해소한다(FDH-7 케이스 5b 계열)
    await user.click(entry)
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/1/guide/1/1'),
    )
  })

  it("F6 — 보조 '회차 선택' 액션은 존재하지 않는다(E-f — 진입 액션이 곧 회차 선택이다)", async () => {
    givenAnonymous()
    await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')
    expect(
      screen.queryByRole('button', { name: '회차 선택' }),
    ).not.toBeInTheDocument()
  })

  it('F7 — auth 미확정 동안 진입 액션이 disabled이고 확정되면 해제된다', async () => {
    // 스토어를 미확정 초기 상태로 두고 부트 refresh를 지연시켜 보류 구간을 고정한다(E-d).
    // 부팅이 refresh를 보내려면 로그인 흔적이 있어야 한다(FDH-234 SD-33).
    markSessionHint()
    let releaseRefresh: (() => void) | undefined
    server.use(
      http.post(
        '*/auth/refresh',
        () =>
          new Promise((resolve) => {
            releaseRefresh = () =>
              resolve(
                HttpResponse.json({ code: 'unauthenticated' }, { status: 401 }),
              )
          }),
      ),
    )
    await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')
    expect(
      screen.getAllByRole('button', { name: '가이드 보기' })[0],
    ).toBeDisabled()
    await waitFor(() => expect(releaseRefresh).toBeDefined())
    releaseRefresh?.()
    await waitFor(() =>
      expect(
        screen.getAllByRole('button', { name: '가이드 보기' })[0],
      ).toBeEnabled(),
    )
  })

  it('F8 — anon 응답 표시 중 로그인이 확정되면 member 키로 재조회하고 도착한 판정값이 초기 문맥이 된다', async () => {
    givenAnonymous()
    const urls = trackAnimeRequests()
    const { router } = await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')
    expect(urls).toHaveLength(1)
    // trackAnimeRequests는 recentView 없는(전부 null) 응답이라 member 재조회를 기본 목으로 돌린다.
    server.resetHandlers()
    act(() => {
      givenSignedIn()
    })
    const openedWith: Array<{ season: number; episode: number }> = []
    setEpisodePicker({
      open: (request) => {
        openedWith.push(request.current)
        return Promise.resolve({ season: 1, episode: 8, method: 'list' })
      },
    })
    // authScope 키 전이 → 재조회. placeholder(익명 응답) 구간이 걷히면 액션이 활성화된다(E-d).
    const entry = screen.getAllByRole('button', { name: '가이드 보기' })[0]
    await waitFor(() => expect(entry).toBeEnabled())
    const user = userEvent.setup()
    await user.click(entry)
    expect(openedWith).toEqual([{ season: 1, episode: 8 }])
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/1/guide/1/8'),
    )
  })
})
