import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import { setIntersecting } from '@/test/intersection-observer'
import { setMatchingMediaQueries } from '@/test/match-media'
import { renderApp } from '@/test/test-utils'
import { setEpisodePicker } from '@/lib/episode-picker'
import { readingHistoryAdapter } from '@/lib/reading-history'
import { setLanguage } from '@/lib/i18n'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 셸 (FDH-117 · SPEC-FDH-7-guide-shell §4 케이스 1~14 · 16 · 17).
 *
 * 케이스 15(반응형 3뷰포트)는 jsdom이 실제 레이아웃을 계산하지 않아 이 티어에서 공허하다 —
 * e2e(playwright) 몫으로 남긴다(SPEC 역반영 대상).
 */

const GUIDE = `/anime/${guideAnime.animeId}/guide`
const requestedUrls: string[] = []

beforeEach(() => {
  requestedUrls.length = 0
  server.events.on('request:start', ({ request }) => {
    requestedUrls.push(request.url)
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  setEpisodePicker(null)
})

function givenAnonymous() {
  useAuthStore.getState().clear()
}

function givenSignedIn() {
  // 부트 refresh(ensureBootSession·AuthGate)가 목 세션을 갱신할 수 있어야 로그인 상태가 유지된다.
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

function guideRequests() {
  return requestedUrls.filter((url) => url.includes('/guide?'))
}

async function findHeading() {
  return screen.findByRole('heading', {
    level: 1,
    name: ko['guide.block.episode-summary'] ? '장송의 프리렌' : '장송의 프리렌',
  })
}

describe('가이드 셸', () => {
  it('케이스 1 — 헤더·목차·컨테이너·페이저·챗봇 입력바가 조립된다', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    expect(await findHeading()).toBeInTheDocument()
    expect(screen.getByText('시즌 1 · 3화 — 검의 마을')).toBeInTheDocument()
    expect(
      screen.getByRole('navigation', { name: ko['guide.toc.regionLabel'] }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('region', { name: ko['guide.blocks.regionLabel'] }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('navigation', { name: ko['guide.pager.regionLabel'] }),
    ).toBeInTheDocument()
    // 「준비 중」 티저 자리에 챗봇 진입 입력바가 선다(FDH-12 · SPEC-FDH-12-fe-panel §3.4). 패널은 닫혀 있다.
    expect(
      screen.getByRole('form', { name: ko['chat.inputBar.label'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('complementary', { name: ko['chat.title'] }),
    ).not.toBeInTheDocument()
  })

  // jsdom에는 레이아웃이 없어 「어느 블록이 화면 위쪽인가」는 실기 확인 몫이다 — 여기서는 화면에
  // 걸친 블록 가운데 맨 위 것이 활성 줄이 되는 규칙만 본다(스텁은 모든 블록을 걸친 것으로 알린다).
  it('목차의 활성 줄은 화면에 걸친 블록 가운데 맨 위 것이다', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/1/3` })
    await findHeading()

    const toc = within(
      screen.getByRole('navigation', { name: ko['guide.toc.regionLabel'] }),
    )
    expect(toc.getAllByRole('link')[0]).not.toHaveAttribute('aria-current')

    act(() => setIntersecting(true))

    const links = toc.getAllByRole('link')
    expect(links[0]).toHaveAttribute('aria-current', 'true')
    for (const link of links.slice(1)) {
      expect(link).not.toHaveAttribute('aria-current')
    }
  })

  it('케이스 2 — 진행도를 나타내는 요소가 존재하지 않는다 (D-31)', async () => {
    givenSignedIn()
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    await findHeading()
    expect(screen.queryByText(/진행도/)).not.toBeInTheDocument()
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument()
  })

  it('케이스 3 — 완결 여부 표시가 없다 (PRD R-7)', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    await findHeading()
    expect(screen.queryByText('완결')).not.toBeInTheDocument()
  })

  it('케이스 16 — 장르 chip: 코드 → 번들 표시명, null·미지 코드는 생략 (SD-12)', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/1/3` })
    // 기본 픽스처 genreCode = 'fantasy'
    expect(await screen.findByText(ko['genre.fantasy'])).toBeInTheDocument()
  })

  it('케이스 16b — 미지 장르 코드는 chip을 만들지 않는다(깨진 키 비노출)', async () => {
    givenAnonymous()
    server.use(
      http.get('*/v1/anime/:animeId/guide', ({ request }) => {
        const url = new URL(request.url)
        return HttpResponse.json({
          anime: {
            animeId: guideAnime.animeId,
            title: '장송의 프리렌',
            coverAssetUrl: 'https://cdn.mock.example/covers/frieren.jpg',
            totalEpisodes: 24,
            genreCode: 'space-western',
          },
          episode: {
            seasonNumber: Number(url.searchParams.get('season')),
            episodeNumber: Number(url.searchParams.get('episode')),
            title: null,
            prev: null,
            next: null,
          },
          publishedCeiling: { seasonNumber: 1, episodeNumber: 12 },
          blocks: [],
        })
      }),
    )
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    await findHeading()
    expect(screen.queryByText(/space-western/)).not.toBeInTheDocument()
    expect(screen.queryByText(/genre\./)).not.toBeInTheDocument()
  })

  it('커버 없는 작품의 가이드도 열리고 헤더 커버 자리에 「커버 준비 중」 자리표시가 선다', async () => {
    givenAnonymous()
    server.use(
      http.get('*/v1/anime/:animeId/guide', ({ request }) => {
        const url = new URL(request.url)
        return HttpResponse.json({
          anime: {
            animeId: guideAnime.animeId,
            title: '장송의 프리렌',
            coverAssetUrl: null,
            totalEpisodes: 24,
            genreCode: null,
          },
          episode: {
            seasonNumber: Number(url.searchParams.get('season')),
            episodeNumber: Number(url.searchParams.get('episode')),
            title: null,
            prev: null,
            next: null,
          },
          publishedCeiling: { seasonNumber: 1, episodeNumber: 12 },
          blocks: [],
        })
      }),
    )
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    const heading = await findHeading()
    const header = heading.closest('header')
    expect(header).not.toBeNull()
    expect(header).toHaveTextContent(ko['cover.pending'])
    expect(header?.querySelector('img')).toBeNull()
  })

  it('케이스 4 — 회차 제목 null이면 제목 줄이 생략된다', async () => {
    givenAnonymous()
    server.use(
      http.get('*/v1/anime/:animeId/guide', ({ request }) => {
        const url = new URL(request.url)
        return HttpResponse.json({
          anime: {
            animeId: guideAnime.animeId,
            title: '장송의 프리렌',
            coverAssetUrl: 'https://cdn.mock.example/covers/frieren.jpg',
            totalEpisodes: 24,
            genreCode: null,
          },
          episode: {
            seasonNumber: Number(url.searchParams.get('season')),
            episodeNumber: Number(url.searchParams.get('episode')),
            title: null,
            prev: null,
            next: null,
          },
          publishedCeiling: { seasonNumber: 1, episodeNumber: 12 },
          blocks: [],
        })
      }),
    )
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    // Hero 서브와 "지금 보는 회차" 기준 박스 둘 다 번호만 표기한다(시안 정합으로 표기가 2곳).
    expect((await screen.findAllByText('시즌 1 · 3화')).length).toBeGreaterThan(
      0,
    )
    expect(screen.queryByText(/시즌 1 · 3화 —/)).not.toBeInTheDocument()
  })

  it('케이스 5 — 착지: 로그인 + landing 있음 → 그 회차로 redirect', async () => {
    givenSignedIn()
    server.use(
      http.get('*/v1/users/me/reading-history', () =>
        HttpResponse.json({
          // 서버 계약 전량(SPEC-FDH-121-progress-be §3.2) — `landing`만 쓰더라도 스키마가
          // 응답 전체를 검증한다. 조각만 실으면 parse가 막고 착지가 1화로 떨어진다.
          items: [
            {
              animeId: guideAnime.animeId,
              title: { ko: '장송의 프리렌', en: 'Frieren' },
              landing: { season: 2, episode: 5 },
              progress: null,
              recentView: {
                season: 2,
                episode: 5,
                updatedAt: '2026-07-22T01:00:00Z',
              },
            },
          ],
        }),
      ),
    )
    await renderApp({ initialPath: GUIDE })

    // 목은 시즌 2를 0화부터 적는다 — 주소 (2, 5)가 「4화」로 보인다(SPEC-FDH-371-core-web).
    expect(
      await screen.findByText('시즌 2 · 4화 — 검의 마을'),
    ).toBeInTheDocument()
  })

  it('케이스 5b — 착지: 로그인 + 그 작품 이력 없음 → 1화', async () => {
    givenSignedIn()
    await renderApp({ initialPath: GUIDE }) // 기본 목: items []

    expect(
      await screen.findByText('시즌 1 · 1화 — 검의 마을'),
    ).toBeInTheDocument()
  })

  it('케이스 6 — 착지: 비로그인은 로컬 어댑터만 본다(서버 착지 조회 0회)', async () => {
    givenAnonymous()
    readingHistoryAdapter.recordRecentView(guideAnime.animeId, {
      season: 2,
      episode: 3,
    })
    await renderApp({ initialPath: GUIDE })

    // 목은 시즌 2를 0화부터 적는다 — 주소 (2, 3)이 「2화」로 보인다(SPEC-FDH-371-core-web).
    expect(
      await screen.findByText('시즌 2 · 2화 — 검의 마을'),
    ).toBeInTheDocument()
    expect(
      requestedUrls.filter((url) => url.includes('reading-history')),
    ).toHaveLength(0)
  })

  it('케이스 6b — 비로그인 조회 성공은 로컬 최근 조회를 갱신한다(D-7 FE 배선)', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    await findHeading()
    await waitFor(() => {
      expect(readingHistoryAdapter.landing(guideAnime.animeId)).toEqual({
        season: 1,
        episode: 3,
      })
    })
  })

  it('케이스 7 — 착지 입력 실패 → 1화(열람 비차단)', async () => {
    givenSignedIn()
    server.use(
      http.get('*/v1/users/me/reading-history', () =>
        HttpResponse.json({ title: 'boom', status: 500 }, { status: 500 }),
      ),
    )
    await renderApp({ initialPath: GUIDE })

    expect(
      await screen.findByText('시즌 1 · 1화 — 검의 마을'),
    ).toBeInTheDocument()
  })

  it('케이스 8 — 페이저: 경계는 비활성, 나머지는 정규형 Link다', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/1/1` })

    await findHeading()
    const pager = screen.getByRole('navigation', {
      name: ko['guide.pager.regionLabel'],
    })
    // 첫 화 — prev 비활성(링크 아님), next는 Link.
    expect(pager.querySelector('[aria-disabled="true"]')).not.toBeNull()
    const nextLink = screen.getByRole('link', { name: /다음 회차/ })
    expect(nextLink.getAttribute('href')).toContain(`${GUIDE}/1/2`)
  })

  it('케이스 8b — 페이저 제목: prev/next의 title이 있으면 함께, null이면 번호만(2026-07-30 확장)', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/1/5` })

    await findHeading()
    // 목: episode 4에만 제목이 있다. 화살표는 페이저 시안 문구(Figma 619:189)다.
    expect(
      screen.getByText('← S1 · 4화 · 마차 여정과 휴식'),
    ).toBeInTheDocument()
    expect(screen.getByText('S1 · 6화 →')).toBeInTheDocument()
  })

  it('케이스 27 — 링크의 미리 받기는 가이드를 조회하지 않고, 실제로 들어가면 조회한다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: `${GUIDE}/1/1` })

    await findHeading()
    requestedUrls.length = 0
    // 앱 라우터의 `defaultPreload: 'intent'`가 페이저 링크에 마우스를 올릴 때 부르는 것과 같은 호출이다.
    await act(async () => {
      await router.preloadRoute({
        to: '/anime/$animeId/guide/$season/$episode',
        params: { animeId: guideAnime.animeId, season: 1, episode: 2 },
      })
    })
    expect(guideRequests()).toHaveLength(0)

    await user.click(screen.getByRole('link', { name: /다음 회차/ }))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/1/2`),
    )
    expect(guideRequests()).toHaveLength(1)
  })

  it('페이저로 다음 회차에 가면 진입 경로를 지운 뒤 맨 위로 부드럽게 올라가고, 주소로 바로 연 회차는 스크롤을 옮기지 않는다', async () => {
    givenAnonymous()
    const user = userEvent.setup()
    const scrollTo = vi.spyOn(window, 'scrollTo')
    const { router } = await renderApp({ initialPath: `${GUIDE}/1/1` })

    await findHeading()
    expect(scrollTo).not.toHaveBeenCalledWith(
      expect.objectContaining({ behavior: 'smooth' }),
    )

    await user.click(screen.getByRole('link', { name: /다음 회차/ }))

    await waitFor(() =>
      expect(scrollTo).toHaveBeenCalledWith({ top: 0, behavior: 'smooth' }),
    )
    expect(router.state.location.pathname).toBe(`${GUIDE}/1/2`)
    expect(router.state.location.state.guideEntry).toBeUndefined()
    scrollTo.mockRestore()
  })

  it('움직임 줄이기면 페이저로 옮긴 회차는 맨 위로 바로 간다', async () => {
    givenAnonymous()
    setMatchingMediaQueries(['(prefers-reduced-motion: reduce)'])
    const user = userEvent.setup()
    const scrollTo = vi.spyOn(window, 'scrollTo')
    await renderApp({ initialPath: `${GUIDE}/1/2` })

    await findHeading()
    await user.click(screen.getByRole('link', { name: /이전 회차/ }))

    await waitFor(() =>
      expect(scrollTo).toHaveBeenCalledWith({ top: 0, behavior: 'instant' }),
    )
    scrollTo.mockRestore()
  })

  it('케이스 9 — 준비 중: blocks []면 안내 + 헤더·페이저 생존·폴백 없음', async () => {
    givenAnonymous()
    await renderApp({
      initialPath: `/anime/${guideAnime.notReadyId}/guide/1/3`,
    })

    expect(
      await screen.findByText(ko['guide.notReady.title']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('navigation', { name: ko['guide.pager.regionLabel'] }),
    ).toBeInTheDocument()
    // 다른 회차로 자동 리다이렉트되지 않았다.
    expect(guideRequests()).toHaveLength(1)
  })

  it('케이스 10 — 조회 실패는 본문만 오류가 되고 공통 셸은 생존한다', async () => {
    givenAnonymous()
    server.use(
      http.get('*/v1/anime/:animeId/guide', () =>
        HttpResponse.json({ title: 'boom', status: 500 }, { status: 500 }),
      ),
    )
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    expect(
      await screen.findByText(ko['error.boundary.title']),
    ).toBeInTheDocument()
    // __root 셸(글로벌 내비게이션)은 살아 있다.
    expect(screen.getByText(ko['nav.main'])).toBeInTheDocument()
  })

  it('케이스 11 — 형식 위반 URL은 서버 호출 없이 404 화면이다', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/0/abc` })

    expect(
      await screen.findByText(ko['error.notFound.title']),
    ).toBeInTheDocument()
    expect(guideRequests()).toHaveLength(0)
  })

  it('케이스 12 — 모달 트리거: 결합면은 정규형 URL로의 navigate 하나다 (LD-3)', async () => {
    givenAnonymous()
    const user = userEvent.setup()
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    await findHeading()
    // 셸 호스트(FDH-100)가 실물을 등록한 뒤 픽스처로 덮는다 — 결합면(navigate) 검증이 목적.
    setEpisodePicker({
      open: () => Promise.resolve({ season: 2, episode: 5, method: 'list' }),
    })
    await user.click(
      screen.getByRole('button', { name: ko['guide.header.changeEpisode'] }),
    )

    // 목은 시즌 2를 0화부터 적는다 — 주소 (2, 5)가 「4화」로 보인다(SPEC-FDH-371-core-web).
    expect(
      await screen.findByText('시즌 2 · 4화 — 검의 마을'),
    ).toBeInTheDocument()
  })

  it('케이스 13 — 언어 전환은 쿼리 키 분리로 재조회를 만든다', async () => {
    givenAnonymous()
    await renderApp({ initialPath: `${GUIDE}/1/3` })
    await findHeading()

    await act(async () => {
      await setLanguage('en')
    })

    await screen.findByRole('heading', {
      level: 1,
      name: "Frieren: Beyond Journey's End",
    })
    const langs = guideRequests().map((url) =>
      new URL(url).searchParams.get('lang'),
    )
    expect(langs).toEqual(['ko', 'en'])
    // 이전 언어 본문 잔존 없음(구 D-53).
    expect(screen.queryByText('장송의 프리렌')).not.toBeInTheDocument()
  })

  it('케이스 14 — 챗봇 입력바는 패널을 열기 전까지 네트워크를 쓰지 않는다(네트워크 0)', async () => {
    givenAnonymous()
    const user = userEvent.setup()
    await renderApp({ initialPath: `${GUIDE}/1/3` })
    await findHeading()

    const before = requestedUrls.length
    await user.type(
      screen.getByRole('textbox', {
        name: '시즌 1 · 3화까지의 내용을 물어보세요',
      }),
      '그 검은 어디에 있어?',
    )

    expect(requestedUrls.length).toBe(before)
  })

  it('케이스 17 — 비로그인 배너: 노출·회차 직접 고르기 배선, 로그인이면 부재', async () => {
    givenAnonymous()
    const user = userEvent.setup()
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    expect(
      await screen.findByText(ko['guide.banner.title']),
    ).toBeInTheDocument()
    setEpisodePicker({
      open: () => Promise.resolve({ season: 1, episode: 7, method: 'list' }),
    })
    await user.click(
      screen.getByRole('button', { name: ko['guide.banner.pickEpisode'] }),
    )
    expect(
      await screen.findByText('시즌 1 · 7화 — 검의 마을'),
    ).toBeInTheDocument()
  })

  it('케이스 17b — 로그인 상태에서는 배너가 없다', async () => {
    givenSignedIn()
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    await findHeading()
    expect(screen.queryByText(ko['guide.banner.title'])).not.toBeInTheDocument()
  })
})
