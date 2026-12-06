import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { blockViewFixtures } from '@/mocks/block-views'
import { CurrentAnimeContext } from '@/blocks/current-anime'
import { TimelineBlock } from '@/blocks/renderers'
import { timelineSchema } from '@/schemas/blocks'
import { controlledNdjson } from '@/mocks/chat'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import { onChatSend } from '@/test/chat-fixtures'
import { ask, givenSignedIn, openPanel } from '@/test/chat-page'
import {
  inProgress,
  mockGet,
  mockPost,
  openRecallPanel,
  sendText,
  succeeded,
} from '@/test/recall'
import {
  preloadRouteChunks,
  renderApp,
  renderWithProviders,
} from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 표시 회차 번호 (SPEC-FDH-371-core-web §4 케이스 5~13) — 글은 표시 번호, 주소·값·챗봇 기준은 시즌 안 번호다.
 *
 * 회차 목록은 테스트마다 시작 번호를 정해 덮는다(기본: 시즌 1은 1화부터, 시즌 2는 0화부터).
 */

const ANIME_ID = guideAnime.animeId
const GUIDE = `/anime/${ANIME_ID}/guide`

let episodeRequests = 0

beforeAll(async () => {
  await preloadRouteChunks(
    '/anime/$animeId/guide/$season/$episode',
    '/anime/',
    '/support',
  )
})

/** 2시즌 × 12화 회차 목록 — 시즌마다 시작 번호를 받는다. */
function givenDisplayStarts(starts: Record<number, number>) {
  server.use(
    http.get('*/v1/anime/:animeId/episodes', () =>
      HttpResponse.json({
        publishedCeiling: { seasonNumber: 2, episodeNumber: 12 },
        seasons: [1, 2].map((seasonNumber) => ({
          seasonNumber,
          episodes: Array.from({ length: 12 }, (_, index) => ({
            episodeNumber: index + 1,
            displayEpisodeNumber: index + (starts[seasonNumber] ?? 1),
            title: null,
          })),
        })),
      }),
    ),
  )
}

beforeEach(() => {
  episodeRequests = 0
  server.events.on('request:start', ({ request }) => {
    if (new URL(request.url).pathname.endsWith('/episodes'))
      episodeRequests += 1
  })
  givenDisplayStarts({ 1: 1, 2: 0 })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

async function renderGuideAt(path: string) {
  const app = await renderApp({ initialPath: path })
  await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })
  return app
}

describe('가이드 — 표시 번호로 적고 주소는 그대로 둔다', () => {
  it('케이스 5 — 머리와 페이저 글은 표시 번호이고 페이저 링크는 시즌 안 번호다', async () => {
    useAuthStore.getState().clear()
    await renderGuideAt(`${GUIDE}/2/2`)

    expect(screen.getByText('시즌 2 · 1화 — 검의 마을')).toBeInTheDocument()
    const pager = within(
      screen.getByRole('navigation', { name: ko['guide.pager.regionLabel'] }),
    )
    expect(pager.getByRole('link', { name: /S2 · 0화/ })).toHaveAttribute(
      'href',
      `${GUIDE}/2/1`,
    )
    expect(pager.getByRole('link', { name: /S2 · 2화/ })).toHaveAttribute(
      'href',
      `${GUIDE}/2/3`,
    )
    // 첫 화면 전에 가이드와 함께 한 번 받는다.
    expect(episodeRequests).toBe(1)
  })

  it('케이스 6 — 탭 제목은 표시 번호이고 주소는 그대로다', async () => {
    useAuthStore.getState().clear()
    const { router } = await renderGuideAt(`${GUIDE}/2/1`)

    await waitFor(() => expect(document.title).toContain('시즌 2 0화'))
    expect(router.state.location.pathname).toBe(`${GUIDE}/2/1`)
  })

  it('케이스 7 — 회차 선택 모달의 선택지 글은 표시 번호, 값은 시즌 안 번호이고 고르면 시즌 안 번호 주소로 간다', async () => {
    useAuthStore.getState().clear()
    const user = userEvent.setup()
    const { router } = await renderGuideAt(`${GUIDE}/2/2`)

    await user.click(
      screen.getByRole('button', { name: ko['guide.header.changeEpisode'] }),
    )
    const dialog = within(await screen.findByRole('dialog'))
    const episodeSelect = await dialog.findByLabelText(
      ko['episodeDialog.episodeLabel'],
    )
    const first = within(episodeSelect).getAllByRole('option')[0]
    expect(first).toHaveTextContent('0화')
    expect(first).toHaveValue('1')

    await user.selectOptions(episodeSelect, '1')
    await user.click(
      dialog.getByRole('button', { name: ko['episodeDialog.confirm'] }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`${GUIDE}/2/1`),
    )
  })

  it('케이스 8 — 단서 블록 회차 칩은 표시 번호다', async () => {
    useAuthStore.getState().clear()
    givenDisplayStarts({ 1: 0, 2: 0 })
    await renderGuideAt(`${GUIDE}/1/12`)

    // 단서 (1, 10) → 「S1 · 9화」.
    expect(await screen.findByText('S1 · 9화')).toBeInTheDocument()
    expect(screen.queryByText('S1 · 10화')).toBeNull()
  })

  it('케이스 8 — 타임라인 칩은 표시 번호이고 「지금 여기」는 시즌 안 번호로 가린다', async () => {
    givenDisplayStarts({ 1: 0, 2: 0 })
    const view = timelineSchema.parse(blockViewFixtures.timeline)
    renderWithProviders(
      <CurrentAnimeContext value={ANIME_ID}>
        <TimelineBlock view={view} />
      </CurrentAnimeContext>,
    )

    const entries = screen.getAllByRole('listitem')
    // 경계 회차 (1, 12)의 항목이 「S1 · 11화」로 적히고 「지금 여기」가 붙는다.
    expect(await within(entries[2]).findByText('S1 · 11화')).toBeInTheDocument()
    expect(within(entries[2]).getByText('지금 여기')).toBeInTheDocument()
    expect(within(entries[0]).getByText('S1 · 7화')).toBeInTheDocument()
  })

  it('케이스 9 — 시작 번호가 모두 1이면 표기가 시즌 안 번호와 같다', async () => {
    useAuthStore.getState().clear()
    givenDisplayStarts({ 1: 1, 2: 1 })
    await renderGuideAt(`${GUIDE}/2/1`)

    expect(screen.getByText('시즌 2 · 1화 — 검의 마을')).toBeInTheDocument()
  })

  it('케이스 10 — 회차 목록 조회가 실패해도 가이드를 그리고 시즌 안 번호로 적는다', async () => {
    useAuthStore.getState().clear()
    server.use(
      http.get('*/v1/anime/:animeId/episodes', () =>
        HttpResponse.json({}, { status: 500 }),
      ),
    )
    await renderGuideAt(`${GUIDE}/2/1`)

    expect(screen.getByText('시즌 2 · 1화 — 검의 마을')).toBeInTheDocument()
  })
})

describe('챗봇 — 표시 번호로 적고 기준은 그대로 보낸다', () => {
  it('케이스 11 — 배지·안내 문구·입력바는 표시 번호이고 전송 기준은 시즌 안 번호다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    await renderGuideAt(`${GUIDE}/2/1`)

    expect(
      screen.getByRole('textbox', {
        name: '시즌 2 · 0화까지의 내용을 물어보세요',
      }),
    ).toBeInTheDocument()
    const panel = await openPanel(user)
    expect(panel.getByText('S2 · 0화 기준')).toBeInTheDocument()
    expect(
      await panel.findByText('시즌 2 · 0화까지의 내용을 물어보세요'),
    ).toBeInTheDocument()

    const stream = controlledNdjson()
    const sends = onChatSend(() => stream.response)
    await ask(user, '검은 어디에 있어?')
    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0]?.body.basis).toMatchObject({ season: 2, episode: 1 })
  })
})

describe('회차 찾기·문의 — 글은 표시 번호, 값은 시즌 안 번호', () => {
  it('케이스 12 — 회차 찾기 후보는 표시 번호로 적고 누르면 시즌 안 번호 주소로 간다', async () => {
    mockPost(({ body }) =>
      inProgress('queued', { seq: (body as { seq: number }).seq }),
    )
    mockGet(succeeded({ candidates: [{ seasonNumber: 2, episodeNumber: 1 }] }))
    const { user, panel, router } = await openRecallPanel()
    await sendText(user, '장면')
    await within(panel).findByText(ko['recall.result.candidates'])

    await user.click(screen.getByRole('button', { name: /^시즌 2 · 0화/ }))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/1/guide/2/1'),
    )
  })

  it('케이스 13 — 문의 회차 칸의 선택지 글은 표시 번호, 값은 시즌 안 번호다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: '/support?category=guide-error-report' })
    const user = userEvent.setup()
    await user.type(
      await screen.findByRole('searchbox', {
        name: ko['support.episode.animeSearch'],
      }),
      '진격',
    )
    await user.click(await screen.findByRole('button', { name: '진격의 거인' }))
    const seasonSelect = await screen.findByLabelText(
      ko['episodeDialog.seasonLabel'],
    )
    await waitFor(() =>
      expect(
        within(seasonSelect).getAllByRole('option').length,
      ).toBeGreaterThan(1),
    )
    await user.selectOptions(seasonSelect, '2')

    const option = within(
      screen.getByLabelText(ko['episodeDialog.episodeLabel']),
    ).getByRole('option', { name: '0화' })
    expect(option).toHaveValue('1')
  })
})
