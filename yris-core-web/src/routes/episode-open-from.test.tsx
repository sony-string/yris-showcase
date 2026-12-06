import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import { episodesQueryOptions } from '@/api/episodes'
import { renderApp } from '@/test/test-utils'
import {
  inProgress,
  mockGet,
  mockPost,
  openRecallPanel,
  sendText,
  succeeded,
} from '@/test/recall'
import { givenSignedIn, openPanel, renderGuide } from '@/test/chat-page'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 모달을 연 곳 — 회차 선택 모달이 부르는 회차 목록 요청에만 `X-Yris-Open-From`을 싣는다. 모달 밖의 회차
 * 목록 요청(회차 추론 내부 조회·챗봇 근거 선택·신고 회차 칸)에는 싣지 않고, 캐시 키도 그대로다.
 */

const ANIME_ID = guideAnime.animeId

interface EpisodesCall {
  animeId: string
  openFrom: string | null
}

const calls: EpisodesCall[] = []
const authorizations: (string | null)[] = []

beforeEach(() => {
  calls.length = 0
  authorizations.length = 0
  server.events.on('request:start', ({ request }) => {
    const match = /^\/v1\/anime\/(\d+)\/episodes$/.exec(
      new URL(request.url).pathname,
    )
    if (match === null) return
    calls.push({
      animeId: match[1] ?? '',
      openFrom: request.headers.get('X-Yris-Open-From'),
    })
    authorizations.push(request.headers.get('Authorization'))
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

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

const GUIDE_CARD = {
  animeId: ANIME_ID,
  title: '장송의 프리렌',
  coverAssetUrl: null,
  genreCode: null,
  totalEpisodes: null,
}

function givenHomeCardForGuideAnime() {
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
            ...GUIDE_CARD,
            recommendationReason: null,
            hasViewableGuide: true,
          },
        ],
      }),
    ),
  )
}

async function openFromHomeCard() {
  useAuthStore.getState().clear()
  givenHomeCardForGuideAnime()
  await renderApp({ initialPath: '/' })
  const user = userEvent.setup()
  await user.click(
    await screen.findByRole('button', { name: ko['curation.card.viewGuide'] }),
  )
  await within(await screen.findByRole('dialog')).findByLabelText(
    ko['episodeDialog.episodeLabel'],
  )
  return user
}

async function openFromAnimeList() {
  useAuthStore.getState().clear()
  server.use(
    http.get('*/v1/anime', () =>
      HttpResponse.json({
        items: [{ ...GUIDE_CARD, recentView: null, hasViewableGuide: true }],
      }),
    ),
  )
  await renderApp({ initialPath: '/anime' })
  const user = userEvent.setup()
  const trigger = await screen.findByRole('button', {
    name: ko['anime.card.viewGuide'],
  })
  await waitFor(() => expect(trigger).toBeEnabled())
  await user.click(trigger)
  await within(await screen.findByRole('dialog')).findByLabelText(
    ko['episodeDialog.episodeLabel'],
  )
}

async function openFromGuide(buttonName: string) {
  useAuthStore.getState().clear()
  await renderApp({ initialPath: `/anime/${ANIME_ID}/guide/1/3` })
  await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })
  const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: buttonName }))
  await within(await screen.findByRole('dialog')).findByLabelText(
    ko['episodeDialog.episodeLabel'],
  )
}

describe('모달을 연 곳을 회차 목록 요청에 싣는다', () => {
  describe('모달 5곳이 연 곳을 회차 목록 요청에 싣는다', () => {
    it('홈 카드 → home', async () => {
      await openFromHomeCard()

      expect(calls).toStrictEqual([
        { animeId: String(ANIME_ID), openFrom: 'home' },
      ])
      expect(eventsNamed('episode_dialog_open')).toStrictEqual([
        { anime_id: ANIME_ID, open_from: 'home' },
      ])
    })

    it('작품 목록 → anime_list', async () => {
      await openFromAnimeList()

      expect(calls).toStrictEqual([
        { animeId: String(ANIME_ID), openFrom: 'anime_list' },
      ])
    })

    it.each([
      ['가이드 머리', ko['guide.header.changeEpisode'], 'guide_header'],
      ['회차 목록 버튼', ko['guide.pager.episodeList'], 'guide_pager'],
      ['비로그인 배너', ko['guide.banner.pickEpisode'], 'guide_banner'],
    ])(
      '가이드 미리 받기가 있어도 %s에서 모달을 처음 열면 연 곳(%s)을 실은 요청이 1번 나간다',
      async (_place, buttonName, openFrom) => {
        await openFromGuide(buttonName)

        // 가이드 미리 받기(표시 번호 — SPEC-FDH-371-core-web)가 있어도 모달은 제 키로 처음 열 때 연 곳을 싣는다.
        expect(calls).toStrictEqual([
          { animeId: String(ANIME_ID), openFrom: null },
          { animeId: String(ANIME_ID), openFrom },
        ])
        expect(eventsNamed('episode_dialog_open')).toStrictEqual([
          { anime_id: ANIME_ID, open_from: openFrom },
        ])
      },
    )
  })

  describe('모달 밖 회차 목록 요청에는 싣지 않는다', () => {
    it('회차 추론 내부 조회', async () => {
      mockPost(({ body }) =>
        inProgress('queued', { seq: (body as { seq: number }).seq }),
      )
      mockGet(
        succeeded({ candidates: [{ seasonNumber: 1, episodeNumber: 7 }] }),
      )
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

      // 모달의 첫 조회만 연 곳을 싣고, 후보를 누를 때의 다시 받기는 싣지 않는다.
      expect(calls.map((call) => call.openFrom)).toStrictEqual([
        'anime_list',
        null,
      ])
      expect(eventsNamed('episode_select')).toStrictEqual([
        {
          anime_id: 1,
          season: 1,
          episode: 7,
          select_method: 'recall',
          turn: 1,
        },
      ])
    })

    it('챗봇 근거 선택', async () => {
      givenSignedIn()
      const user = userEvent.setup()
      await renderGuide()
      const panel = await openPanel(user)
      await user.click(
        panel.getByRole('button', { name: ko['chat.basis.change'] }),
      )
      const dialog = within(
        panel.getByRole('dialog', { name: ko['chat.basisDialog.title'] }),
      )
      await dialog.findByRole('combobox', {
        name: ko['chat.basisDialog.episode'],
      })

      // 가이드 미리 받기(표시 번호 키)와 근거 선택(모달 키) 두 요청 모두 연 곳이 없다(SPEC-FDH-371-core-web).
      expect(calls.map((call) => call.openFrom)).toStrictEqual([null, null])
    })

    it('신고 회차 칸', async () => {
      setMockSignedIn(true)
      await renderApp({ initialPath: '/support?category=guide-error-report' })
      const user = userEvent.setup()
      await user.type(
        await screen.findByRole('searchbox', {
          name: ko['support.episode.animeSearch'],
        }),
        '진격',
      )
      await user.click(
        await screen.findByRole('button', { name: '진격의 거인' }),
      )
      await screen.findByLabelText(ko['episodeDialog.episodeLabel'])

      expect(calls).toHaveLength(1)
      expect(calls[0]?.openFrom).toBeNull()
    })
  })

  describe('토큰이 있으면 회차 목록 요청에 싣는다', () => {
    it('로그인 상태 → Bearer 토큰', async () => {
      givenSignedIn()
      server.use(
        http.get('*/v1/anime', () =>
          HttpResponse.json({
            items: [
              { ...GUIDE_CARD, recentView: null, hasViewableGuide: true },
            ],
          }),
        ),
      )
      await renderApp({ initialPath: '/anime' })
      const user = userEvent.setup()
      const trigger = await screen.findByRole('button', {
        name: ko['anime.card.viewGuide'],
      })
      await waitFor(() => expect(trigger).toBeEnabled())
      await user.click(trigger)
      await within(await screen.findByRole('dialog')).findByLabelText(
        ko['episodeDialog.episodeLabel'],
      )

      // 부트 재발급이 토큰을 바꾸므로 요청 시점의 저장소 값과 비교한다.
      const { accessToken } = useAuthStore.getState()
      expect(accessToken).not.toBeNull()
      expect(authorizations).toStrictEqual([`Bearer ${accessToken}`])
    })

    it('비로그인 → 헤더 없음', async () => {
      await openFromAnimeList()

      expect(authorizations).toStrictEqual([null])
    })
  })

  it('회차 목록이 신선하면 모달 재오픈에 요청이 없다', async () => {
    const user = await openFromHomeCard()
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', {
        name: ko['episodeDialog.close'],
      }),
    )
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())

    await user.click(
      screen.getByRole('button', { name: ko['curation.card.viewGuide'] }),
    )
    await within(await screen.findByRole('dialog')).findByLabelText(
      ko['episodeDialog.episodeLabel'],
    )

    expect(calls).toHaveLength(1)
  })

  it('회차 목록 캐시 키가 그대로다', () => {
    expect(episodesQueryOptions(6, 'ko', 'home').queryKey).toStrictEqual([
      'episodes',
      'ko',
      6,
    ])
  })
})
