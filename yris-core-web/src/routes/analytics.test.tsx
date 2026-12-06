import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { browserNavigation } from '@/lib/navigation'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 방문 분석 이벤트 — 화면에서 행동이 확정된 순간에 데이터 영역에 들어가는가.
 *
 * GA로 보내는 것은 GTM 몫이라, 여기서는 데이터 영역(`window.dataLayer`)에 들어간 이벤트만 본다.
 */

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

const LOGIN_START_KEY = 'yris.analytics.loginStart'
const GUIDE = `/anime/${guideAnime.animeId}/guide`

afterEach(() => {
  vi.restoreAllMocks()
})

describe('로그인', () => {
  it('헤더에서 연 로그인 창의 Google 버튼은 시작한 안내와 함께 login_start를 남긴다', async () => {
    const user = userEvent.setup()
    vi.spyOn(browserNavigation, 'assign').mockImplementation(() => {})
    await renderApp({ initialPath: '/' })

    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    )
    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.google'] }),
    )

    expect(eventsNamed('login_start')).toEqual([
      { entry_point: 'account_menu' },
    ])
    expect(window.sessionStorage.getItem(LOGIN_START_KEY)).toBe('account_menu')
  })

  it('로그인 시작 표시가 있는 채로 Google에서 돌아오면 login을 한 번 보내고 표시를 지운다', async () => {
    window.sessionStorage.setItem(LOGIN_START_KEY, 'guide_chat')
    setMockSignedIn(true)
    await renderApp({ initialPath: '/' })

    await waitFor(() => {
      expect(eventsNamed('login')).toEqual([
        { method: 'google', entry_point: 'guide_chat' },
      ])
    })
    expect(window.sessionStorage.getItem(LOGIN_START_KEY)).toBeNull()
  })

  it('로그인한 채로 새로고침하면 login을 보내지 않는다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: '/' })

    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).not.toBeNull()
    })
    expect(eventsNamed('login')).toEqual([])
  })
})

describe('가이드', () => {
  it('가이드 열람은 회차 하나에 한 번이고, 회차 선택 창에서 고른 회차는 목록 선택으로 남는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: `${GUIDE}/1/3` })
    await screen.findByRole('button', {
      name: ko['guide.header.changeEpisode'],
    })

    await waitFor(() => {
      expect(eventsNamed('guide_view')).toEqual([
        expect.objectContaining({
          anime_id: guideAnime.animeId,
          season: 1,
          episode: 3,
          guide_state: 'ready',
        }),
      ])
    })

    await user.click(
      screen.getByRole('button', { name: ko['guide.header.changeEpisode'] }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.click(
      await within(dialog).findByRole('button', {
        name: ko['episodeDialog.confirm'],
      }),
    )

    expect(eventsNamed('episode_dialog_open')).toEqual([
      { anime_id: guideAnime.animeId, open_from: 'guide_header' },
    ])
    expect(eventsNamed('episode_select')).toEqual([
      expect.objectContaining({
        anime_id: guideAnime.animeId,
        select_method: 'list',
      }),
    ])
  })

  it('준비 안 된 회차는 not_ready로 센다', async () => {
    await renderApp({
      initialPath: `/anime/${guideAnime.notReadyId}/guide/1/3`,
    })

    await screen.findByText(ko['guide.notReady.title'])
    expect(eventsNamed('guide_view')).toEqual([
      expect.objectContaining({ guide_state: 'not_ready' }),
    ])
  })

  it('비회원도 가이드 챗봇을 열면 chat_open으로 센다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: `${GUIDE}/1/3` })

    const inputBar = await screen.findByRole('form', {
      name: ko['chat.inputBar.label'],
    })
    await user.click(
      within(inputBar).getByRole('button', { name: ko['chat.input.send'] }),
    )

    expect(eventsNamed('chat_open')).toEqual([
      {
        chat_type: 'guide',
        anime_id: guideAnime.animeId,
        open_method: 'empty_submit',
      },
    ])
    expect(eventsNamed('chat_send')).toEqual([])
  })
})

describe('검색', () => {
  it('작품 목록 검색어는 결과가 도착하고 잠시 그대로일 때 한 번 센다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/anime' })
    await screen.findAllByRole('article')

    await user.type(
      screen.getByRole('searchbox', { name: '작품 검색' }),
      '진격',
    )

    await waitFor(
      () => {
        expect(eventsNamed('search')).toEqual([
          expect.objectContaining({
            search_term: '진격',
            search_from: 'anime_list',
          }),
        ])
      },
      { timeout: 3000 },
    )
    expect(eventsNamed('search')[0]?.result_count).toEqual(expect.any(Number))
  })

  it('헤더 검색창에서 넘어온 검색어는 header로 센다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/' })

    await user.type(
      screen.getByRole('searchbox', { name: ko['nav.searchPlaceholder'] }),
      '진격의 거인{Enter}',
    )

    await waitFor(
      () => {
        expect(eventsNamed('search')).toEqual([
          expect.objectContaining({
            search_term: '진격의 거인',
            search_from: 'header',
          }),
        ])
      },
      { timeout: 3000 },
    )
  })
})
