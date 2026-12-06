import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { UserEvent } from '@testing-library/user-event'
import { focusManager } from '@tanstack/react-query'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import { guideQueryOptions } from '@/api/guide'
import { saveLoginReturn } from '@/lib/login-return'
import { setLanguage } from '@/lib/i18n'
import { startPageViewTracking } from '@/lib/page-view'
import { renderApp } from '@/test/test-utils'
import {
  mockGet,
  mockPost,
  openRecallPanel,
  sendText,
  succeeded,
  inProgress,
} from '@/test/recall'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 진입 경로 — 가이드로 들어온 방법을 라우터 이동 상태로 넘겨 그 이동이 일으킨 가이드 요청의
 * `X-Yris-Entry` 헤더로만 싣는다. 새로고침·뒤로/앞으로·재조회에는 싣지 않는다.
 */

const ANIME_ID = guideAnime.animeId
const GUIDE = `/anime/${ANIME_ID}/guide`

interface GuideCall {
  path: string
  season: string | null
  episode: string | null
  lang: string | null
  entry: string | null
}

const calls: GuideCall[] = []

beforeEach(() => {
  calls.length = 0
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (!/^\/v1\/anime\/\d+\/guide$/.test(url.pathname)) return
    calls.push({
      path: url.pathname,
      season: url.searchParams.get('season'),
      episode: url.searchParams.get('episode'),
      lang: url.searchParams.get('lang'),
      entry: request.headers.get('X-Yris-Entry'),
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.useRealTimers()
})

function callsFor(season: number, episode: number): GuideCall[] {
  return calls.filter(
    (call) =>
      call.season === String(season) && call.episode === String(episode),
  )
}

function eventsNamed(name: string): Record<string, unknown>[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params as Record<string, unknown>]
      : [],
  )
}

/** 작품 목록이 가이드 목 작품 하나만 보이게 한다 — 모달에서 고른 회차가 실제 가이드 화면이 된다. */
function givenGuideAnimeInList() {
  server.use(
    http.get('*/v1/anime', () =>
      HttpResponse.json({
        items: [
          {
            animeId: ANIME_ID,
            title: '장송의 프리렌',
            coverAssetUrl: null,
            genreCode: null,
            totalEpisodes: null,
            recentView: null,
            hasViewableGuide: true,
          },
        ],
      }),
    ),
  )
}

async function findGuideHeading() {
  return screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })
}

/** 열린 회차 선택 모달에서 회차를 고르고 CTA로 확정한다. */
async function confirmInDialog(user: UserEvent, episode: number) {
  const dialog = await screen.findByRole('dialog')
  const episodeSelect = await within(dialog).findByLabelText(
    ko['episodeDialog.episodeLabel'],
  )
  await user.selectOptions(episodeSelect, String(episode))
  await user.click(
    within(dialog).getByRole('button', { name: ko['episodeDialog.confirm'] }),
  )
}

/** 작품 목록 → 「가이드 보기」 → 모달 → CTA로 1화 N을 연다(비로그인). */
async function enterFromAnimeList(episode = 3) {
  useAuthStore.getState().clear()
  givenGuideAnimeInList()
  const app = await renderApp({ initialPath: '/anime' })
  const user = userEvent.setup()
  const trigger = await screen.findByRole('button', {
    name: ko['anime.card.viewGuide'],
  })
  await waitFor(() => expect(trigger).toBeEnabled())
  await user.click(trigger)
  await confirmInDialog(user, episode)
  await waitFor(() =>
    expect(app.router.state.location.pathname).toBe(`${GUIDE}/1/${episode}`),
  )
  await findGuideHeading()
  return { ...app, user }
}

/** 가이드 화면을 연 채로 시작한다(비로그인). */
async function openGuide(episode = 3) {
  useAuthStore.getState().clear()
  const app = await renderApp({ initialPath: `${GUIDE}/1/${episode}` })
  await findGuideHeading()
  return { ...app, user: userEvent.setup() }
}

/** 기록 상태의 진입 경로가 지워질 때까지 기다린다. */
async function waitForEntryCleared(router: {
  state: { location: { state: object } }
}) {
  await waitFor(() =>
    expect(
      (router.state.location.state as { guideEntry?: unknown }).guideEntry,
    ).toBeUndefined(),
  )
}

describe('가이드 진입 경로를 가이드 요청에 싣는다', () => {
  it('모달 폼 확정 → picker_list', async () => {
    await enterFromAnimeList(3)

    expect(callsFor(1, 3).map((call) => call.entry)).toStrictEqual([
      'picker_list',
    ])
  })

  it('회차 추론 후보 → picker_finder', async () => {
    mockPost(({ body }) =>
      inProgress('queued', { seq: (body as { seq: number }).seq }),
    )
    mockGet(succeeded({ candidates: [{ seasonNumber: 1, episodeNumber: 7 }] }))
    const { user, panel, queryClient, router } = await openRecallPanel()
    await waitFor(() =>
      expect(queryClient.getQueryData(['episodes', 'ko', 1])).toBeDefined(),
    )
    await sendText(user, '장면')
    await within(panel).findByText(ko['recall.result.candidates'])

    await user.click(screen.getByRole('button', { name: /^시즌 1 · 7화/ }))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/1/guide/1/7'),
    )
    await waitFor(() => expect(callsFor(1, 7)).toHaveLength(1))
    expect(callsFor(1, 7)[0]?.entry).toBe('picker_finder')
  })

  describe('모달 5곳 모두 고른 방법을 넘긴다', () => {
    it('홈 카드', async () => {
      useAuthStore.getState().clear()
      server.use(
        http.get('*/v1/main', () =>
          HttpResponse.json({
            guideSections: [
              {
                slug: 'pick',
                title: '추천',
                sectionSubtitle: null,
                displayOrder: 0,
                itemCount: 1,
              },
            ],
            recentlyViewedGuides: [],
          }),
        ),
        http.get('*/v1/curation-sections/:slug/items', () =>
          HttpResponse.json({
            items: [
              {
                animeId: ANIME_ID,
                title: '장송의 프리렌',
                coverAssetUrl: null,
                genreCode: null,
                totalEpisodes: null,
                recommendationReason: null,
                hasViewableGuide: true,
              },
            ],
          }),
        ),
      )
      const { router } = await renderApp({ initialPath: '/' })
      const user = userEvent.setup()
      const trigger = await screen.findByRole('button', {
        name: ko['curation.card.viewGuide'],
      })
      await user.click(trigger)
      await confirmInDialog(user, 4)

      await waitFor(() =>
        expect(router.state.location.pathname).toBe(`${GUIDE}/1/4`),
      )
      await findGuideHeading()
      expect(callsFor(1, 4).map((call) => call.entry)).toStrictEqual([
        'picker_list',
      ])
    })

    it('작품 목록', async () => {
      await enterFromAnimeList(5)

      expect(callsFor(1, 5).map((call) => call.entry)).toStrictEqual([
        'picker_list',
      ])
    })

    it.each([
      ['가이드 머리', ko['guide.header.changeEpisode']],
      ['회차 목록 버튼', ko['guide.pager.episodeList']],
      ['비로그인 배너', ko['guide.banner.pickEpisode']],
    ])('%s', async (_place, buttonName) => {
      const { user, router } = await openGuide(3)
      await user.click(await screen.findByRole('button', { name: buttonName }))
      await confirmInDialog(user, 6)

      await waitFor(() =>
        expect(router.state.location.pathname).toBe(`${GUIDE}/1/6`),
      )
      await waitFor(() => expect(callsFor(1, 6)).toHaveLength(1))
      expect(callsFor(1, 6)[0]?.entry).toBe('picker_list')
    })
  })

  it('이전·다음 화 링크', async () => {
    const { user, router } = await openGuide(3)

    await user.click(
      screen.getByRole('link', { name: new RegExp(ko['guide.pager.next']) }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/4`),
    )
    await waitFor(() => expect(callsFor(1, 4)).toHaveLength(1))
    await waitForEntryCleared(router)

    await user.click(
      screen.getByRole('link', { name: new RegExp(ko['guide.pager.prev']) }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/3`),
    )

    expect(callsFor(1, 4)[0]?.entry).toBe('pager_next')
    // 3화는 처음 연 화면(헤더 없음)의 캐시가 신선해 다시 묻지 않는다 — 이전 링크 값은 4화 → 2화로 본다.
    await waitForEntryCleared(router)
    await user.click(
      screen.getByRole('link', { name: new RegExp(ko['guide.pager.prev']) }),
    )
    await waitFor(() => expect(callsFor(1, 2)).toHaveLength(1))
    expect(callsFor(1, 2)[0]?.entry).toBe('pager_prev')
  })

  it('착지 리다이렉트', async () => {
    useAuthStore.getState().clear()
    const { router } = await renderApp({ initialPath: GUIDE })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/1`),
    )
    await findGuideHeading()
    expect(callsFor(1, 1).map((call) => call.entry)).toStrictEqual([
      'resume_redirect',
    ])
  })

  it('로그인 복귀', async () => {
    saveLoginReturn(`${GUIDE}/1/3`)
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/3`),
    )
    await findGuideHeading()
    expect(callsFor(1, 3).map((call) => call.entry)).toStrictEqual([
      'login_return',
    ])
  })

  it('주소 직접 진입은 헤더가 없다', async () => {
    await openGuide(3)

    expect(callsFor(1, 3).map((call) => call.entry)).toStrictEqual([null])
  })

  it('읽은 값은 기록에서 지운다', async () => {
    const { router } = await openGuide(3)
    const reportPrefill = { blockType: null, quote: '인용' }

    await act(() =>
      router.navigate({
        to: '/anime/$animeId/guide/$season/$episode',
        params: { animeId: ANIME_ID, season: 1, episode: 4 },
        state: { guideEntry: 'picker_list', reportPrefill },
      }),
    )
    await waitFor(() => expect(callsFor(1, 4)).toHaveLength(1))
    await waitForEntryCleared(router)

    expect(callsFor(1, 4)[0]?.entry).toBe('picker_list')
    expect(router.state.location.pathname).toBe(`${GUIDE}/1/4`)
    expect(router.state.location.state.reportPrefill).toStrictEqual(
      reportPrefill,
    )
    // 기록 자체(새로고침·뒤로가 읽는 값)에서도 지워졌다.
    expect(router.history.location.state.guideEntry).toBeUndefined()
  })

  it('뒤로/앞으로·새로고침은 값을 다시 보내지 않는다', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    const { user, router } = await enterFromAnimeList(3)
    await waitForEntryCleared(router)
    await user.click(
      screen.getByRole('link', { name: new RegExp(ko['guide.pager.next']) }),
    )
    await waitFor(() => expect(callsFor(1, 4)).toHaveLength(1))
    await waitForEntryCleared(router)

    vi.setSystemTime(Date.now() + 61_000)
    await act(async () => {
      router.history.back()
    })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/3`),
    )
    await waitFor(() => expect(callsFor(1, 3)).toHaveLength(2))
    expect(callsFor(1, 3).map((call) => call.entry)).toStrictEqual([
      'picker_list',
      null,
    ])
  })

  it('탭 복귀 재조회에는 싣지 않는다', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    const { router } = await enterFromAnimeList(3)
    await waitForEntryCleared(router)

    vi.setSystemTime(Date.now() + 61_000)
    act(() => {
      focusManager.setFocused(false)
      focusManager.setFocused(true)
    })

    await waitFor(() => expect(callsFor(1, 3)).toHaveLength(2))
    expect(callsFor(1, 3).map((call) => call.entry)).toStrictEqual([
      'picker_list',
      null,
    ])
    focusManager.setFocused(undefined)
  })

  it('언어 전환 재조회에는 싣지 않는다', async () => {
    const { router } = await enterFromAnimeList(3)
    await waitForEntryCleared(router)

    await act(() => setLanguage('en'))

    await waitFor(() =>
      expect(callsFor(1, 3).filter((call) => call.lang === 'en')).toHaveLength(
        1,
      ),
    )
    expect(callsFor(1, 3).find((call) => call.lang === 'en')?.entry).toBeNull()
  })

  it('신선한 캐시면 요청이 없다', async () => {
    const { user, router } = await enterFromAnimeList(3)
    await user.click(
      screen.getByRole('link', { name: new RegExp(ko['guide.pager.next']) }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/4`),
    )
    await waitForEntryCleared(router)

    await user.click(
      screen.getByRole('button', { name: ko['guide.header.changeEpisode'] }),
    )
    await confirmInDialog(user, 3)
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/3`),
    )
    await waitForEntryCleared(router)

    expect(callsFor(1, 3)).toHaveLength(1)
  })

  describe('낡은 캐시 재방문은 한 번만, 값을 싣고 묻는다', () => {
    it('다른 회차에 다녀와 모달로 원래 회차', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      const { user, router } = await enterFromAnimeList(3)
      await user.click(
        screen.getByRole('link', { name: new RegExp(ko['guide.pager.next']) }),
      )
      await waitFor(() => expect(callsFor(1, 4)).toHaveLength(1))
      await waitForEntryCleared(router)

      vi.setSystemTime(Date.now() + 61_000)
      await user.click(
        screen.getByRole('button', { name: ko['guide.header.changeEpisode'] }),
      )
      await confirmInDialog(user, 3)
      await waitFor(() =>
        expect(router.state.location.pathname).toBe(`${GUIDE}/1/3`),
      )
      await waitForEntryCleared(router)

      await waitFor(() => expect(callsFor(1, 3)).toHaveLength(2))
      expect(callsFor(1, 3)[1]?.entry).toBe('picker_list')
    })

    it('보던 회차에서 모달로 같은 회차', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      const { user, router } = await enterFromAnimeList(3)
      await waitForEntryCleared(router)

      vi.setSystemTime(Date.now() + 61_000)
      await user.click(
        screen.getByRole('button', { name: ko['guide.header.changeEpisode'] }),
      )
      await confirmInDialog(user, 3)
      await waitForEntryCleared(router)

      await waitFor(() => expect(callsFor(1, 3)).toHaveLength(2))
      expect(callsFor(1, 3)[1]?.entry).toBe('picker_list')
    })
  })

  it('가이드 캐시 키에 진입 경로가 없다', () => {
    expect(
      guideQueryOptions('ko', 6, 1, 3, 'picker_list').queryKey,
    ).toStrictEqual(['guide', 'ko', 6, 1, 3])
  })

  it('목록 밖 값은 버린다', async () => {
    const { router } = await openGuide(3)

    await act(() =>
      router.navigate({
        to: '/anime/$animeId/guide/$season/$episode',
        params: { animeId: ANIME_ID, season: 1, episode: 4 },
        state: { guideEntry: 'evil' as never },
      }),
    )

    await waitFor(() => expect(callsFor(1, 4)).toHaveLength(1))
    expect(callsFor(1, 4)[0]?.entry).toBeNull()
    expect(await findGuideHeading()).toBeVisible()
  })

  it('미리 불러오기는 가이드를 요청하지 않는다 · 올림 뒤 누르면 값을 싣고 한 번 묻는다', async () => {
    useAuthStore.getState().clear()
    const { router } = await renderApp({
      initialPath: `${GUIDE}/1/3`,
      defaultPreload: 'intent',
    })
    await findGuideHeading()
    const user = userEvent.setup()
    const next = screen.getByRole('link', {
      name: new RegExp(ko['guide.pager.next']),
    })

    await user.hover(next)
    await act(() => new Promise((resolve) => setTimeout(resolve, 150)))
    expect(callsFor(1, 4)).toHaveLength(0)

    await user.click(next)
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/4`),
    )
    await findGuideHeading()
    await waitForEntryCleared(router)
    expect(callsFor(1, 4).map((call) => call.entry)).toStrictEqual([
      'pager_next',
    ])
  })

  it('랜딩 포스터에 마우스만 올리면 가이드를 요청하지 않는다', async () => {
    useAuthStore.getState().clear()
    await renderApp({ initialPath: '/landing', defaultPreload: 'intent' })
    const user = userEvent.setup()
    const posters = (await screen.findAllByRole('link')).filter((link) =>
      /^\/anime\/\d+\/guide$/.test(link.getAttribute('href') ?? ''),
    )
    expect(posters.length).toBeGreaterThan(0)

    await user.hover(posters[0] as HTMLElement)
    await act(() => new Promise((resolve) => setTimeout(resolve, 150)))

    expect(calls).toHaveLength(0)
  })

  it('자동 재시도는 싣고 「다시 시도」는 싣지 않는다', async () => {
    let failures = 0
    server.use(
      http.get('*/v1/anime/:animeId/guide', ({ request }) => {
        const url = new URL(request.url)
        if (url.searchParams.get('episode') === '3' && failures < 2) {
          failures += 1
          return new HttpResponse(null, { status: 500 })
        }
        return undefined
      }),
    )
    useAuthStore.getState().clear()
    givenGuideAnimeInList()
    const { router, queryClient } = await renderApp({ initialPath: '/anime' })
    queryClient.setDefaultOptions({
      ...queryClient.getDefaultOptions(),
      queries: {
        ...queryClient.getDefaultOptions().queries,
        retry: 1,
        retryDelay: 0,
      },
    })
    const user = userEvent.setup()
    await user.click(
      await screen.findByRole('button', { name: ko['anime.card.viewGuide'] }),
    )
    await confirmInDialog(user, 3)

    const retry = await screen.findByRole('button', {
      name: ko['common.retry'],
    })
    await waitForEntryCleared(router)
    expect(callsFor(1, 3).map((call) => call.entry)).toStrictEqual([
      'picker_list',
      'picker_list',
    ])
    expect(router.history.location.state.guideEntry).toBeUndefined()

    await user.click(retry)

    await findGuideHeading()
    expect(callsFor(1, 3).map((call) => call.entry)).toStrictEqual([
      'picker_list',
      'picker_list',
      null,
    ])
  })

  describe('오류 난 도착에 돌아와도 다시 싣지 않는다', () => {
    function givenEpisode3NotFound() {
      server.use(
        http.get('*/v1/anime/:animeId/guide', ({ request }) =>
          new URL(request.url).searchParams.get('episode') === '3'
            ? HttpResponse.json(
                {
                  type: 'guide-not-found',
                  title: 'guide-not-found',
                  status: 404,
                },
                { status: 404 },
              )
            : undefined,
        ),
      )
    }

    async function arriveAtNotFound() {
      givenEpisode3NotFound()
      useAuthStore.getState().clear()
      givenGuideAnimeInList()
      const app = await renderApp({ initialPath: '/anime' })
      const user = userEvent.setup()
      await user.click(
        await screen.findByRole('button', {
          name: ko['anime.card.viewGuide'],
        }),
      )
      await confirmInDialog(user, 3)
      await screen.findByRole('button', { name: ko['common.retry'] })
      await waitForEntryCleared(app.router)
      return app
    }

    it('다른 회차에 갔다가 뒤로', async () => {
      const { router } = await arriveAtNotFound()

      await act(() =>
        router.navigate({
          to: '/anime/$animeId/guide/$season/$episode',
          params: { animeId: ANIME_ID, season: 1, episode: 4 },
        }),
      )
      await findGuideHeading()
      await act(async () => {
        router.history.back()
      })
      await waitFor(() => expect(callsFor(1, 3)).toHaveLength(2))

      expect(callsFor(1, 3).map((call) => call.entry)).toStrictEqual([
        'picker_list',
        null,
      ])
    })

    it('404 화면의 기록에 값이 남지 않아 새로고침이 다시 싣지 않는다', async () => {
      const { router } = await arriveAtNotFound()

      // 메모리 기록은 새로고침이 없다 — 새로고침이 다시 읽는 그 기록 항목의 상태를 본다.
      expect(router.history.location.state.guideEntry).toBeUndefined()
      expect(callsFor(1, 3)).toHaveLength(1)
    })
  })

  it('GA 페이지 조회가 한 번이다', async () => {
    useAuthStore.getState().clear()
    givenGuideAnimeInList()
    const { router } = await renderApp({ initialPath: '/anime' })
    const stop = startPageViewTracking(router, '')
    const user = userEvent.setup()
    await user.click(
      await screen.findByRole('button', { name: ko['anime.card.viewGuide'] }),
    )
    await confirmInDialog(user, 3)
    await findGuideHeading()
    await waitForEntryCleared(router)

    const guideViews = eventsNamed('page_view').filter((params) =>
      String(params.page_location).endsWith(`${GUIDE}/1/3`),
    )
    expect(guideViews).toHaveLength(1)
    expect(eventsNamed('guide_view')).toHaveLength(1)
    stop()
  })

  it('GA 모달 사건이 그대로다', async () => {
    await enterFromAnimeList(3)

    expect(eventsNamed('episode_dialog_open')).toStrictEqual([
      { anime_id: ANIME_ID, open_from: 'anime_list' },
    ])
    expect(eventsNamed('episode_select')).toStrictEqual([
      { anime_id: ANIME_ID, season: 1, episode: 3, select_method: 'list' },
    ])
  })

  it('모달 취소는 이동이 없다', async () => {
    useAuthStore.getState().clear()
    givenGuideAnimeInList()
    const { router } = await renderApp({ initialPath: '/anime' })
    const user = userEvent.setup()
    await user.click(
      await screen.findByRole('button', { name: ko['anime.card.viewGuide'] }),
    )
    const dialog = await screen.findByRole('dialog')
    await within(dialog).findByLabelText(ko['episodeDialog.episodeLabel'])

    await user.click(
      within(dialog).getByRole('button', { name: ko['episodeDialog.close'] }),
    )

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(router.state.location.pathname).toBe('/anime')
    expect(calls).toHaveLength(0)
  })
})
