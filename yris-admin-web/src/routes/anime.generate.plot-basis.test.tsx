import { describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { PlotBasis, PlotBasisEpisode } from '@/schemas/anime'
import type { RegisteredAnime } from '@/schemas/registered-anime'

/**
 * 잡 실행 카드의 줄거리 원천 (SPEC-FDH-135-plot-basis-ui §4 케이스 14~17).
 *
 * 원천은 작품 설정의 회차 지정에서 오고 발주 본문에는 실리지 않는다 — 이번 실행이 어느 회차를 무엇으로
 * 만들지 보이기만 한다. 그래서 조회가 실패해도 발주는 막지 않는다.
 */

const ANIME_ID = 23

/** 1~36화 · 24화까지 원천이 정해진 작품 — 진행 24화와 짝이다. */
function episodesThrough(last: number, decidedThrough: number) {
  return Array.from({ length: last }, (_, index): PlotBasisEpisode => {
    const episodeOrdinal = index + 1
    return episodeOrdinal <= decidedThrough
      ? {
          episodeOrdinal,
          state: 'wiki',
          reason: 'wiki_plot_sufficient',
          wikiEnglishChars: 2400,
        }
      : {
          episodeOrdinal,
          state: 'pending',
          reason: null,
          wikiEnglishChars: null,
        }
  })
}

function servePlotBasis(body: PlotBasis | 'error') {
  server.use(
    http.get('*/v1/anime/:animeId/plot-basis', () =>
      body === 'error'
        ? new HttpResponse(null, { status: 500 })
        : HttpResponse.json(body),
    ),
  )
}

async function renderFor(plotBasis: PlotBasis | 'error') {
  const anime: RegisteredAnime = {
    animeId: ANIME_ID,
    displayTitle: '주술회전',
    isWithdrawn: false,
    incompleteReasons: [],
    hasActiveJob: false,
    progressedThrough: 24,
    requestedRange: { start: 1, end: 24 },
  }
  server.use(
    http.get('*/v1/anime/registered', () =>
      HttpResponse.json({ items: [anime] }),
    ),
  )
  servePlotBasis(plotBasis)
  await renderAppWithSession({
    initialPath: `/anime/generate?animeId=${ANIME_ID}`,
  })
  return screen.findByRole('region', { name: '실행 작품 카드' })
}

async function chooseManualRange(start: string, end: string) {
  const user = userEvent.setup()
  await user.click(screen.getByRole('radio', { name: '직접 지정' }))
  const startInput = screen.getByRole('textbox', { name: '시작 회차' })
  const endInput = screen.getByRole('textbox', { name: '끝 회차' })
  await user.clear(startInput)
  await user.type(startInput, start)
  await user.clear(endInput)
  await user.type(endInput, end)
}

const cellsOf = (box: HTMLElement) =>
  within(within(box).getByRole('list', { name: '회차 칸' })).getAllByRole(
    'listitem',
  )

describe('<JobLaunchForm /> — 줄거리 원천', () => {
  /** 케이스 14 */
  it('직접 지정 범위의 회차마다 원천을 칠하고 원천별 개수를 센다', async () => {
    await renderFor({
      useSubtitle: true,
      subtitleBasis: {
        ordinals: [30, 31, 32, 33, 34, 35, 36],
        fromOrdinal: null,
      },
      episodes: episodesThrough(36, 24),
    })

    await chooseManualRange('25', '36')

    const box = screen.getByRole('region', { name: '이번 범위의 줄거리 원천' })
    expect(within(box).getByText('수집 때 자동 판정 5')).toBeInTheDocument()
    expect(within(box).getByText('자막 지정 7')).toBeInTheDocument()
    expect(within(box).queryByText(/^위키 \d/)).not.toBeInTheDocument()
    expect(cellsOf(box)).toHaveLength(12)
    expect(within(box).getByLabelText('30화 수집 전 자막 지정')).toBeVisible()
    expect(
      within(box).getByRole('link', { name: '회차별 설정 ›' }),
    ).toHaveAttribute('href', `/anime/manage/${ANIME_ID}`)
  })

  it('범위가 회차 목록보다 길면 목록 밖 회차는 수집 전으로 보고 지정으로 칠한다', async () => {
    await renderFor({
      useSubtitle: true,
      subtitleBasis: { ordinals: [], fromOrdinal: 37 },
      episodes: episodesThrough(36, 24),
    })

    await chooseManualRange('25', '40')

    const box = screen.getByRole('region', { name: '이번 범위의 줄거리 원천' })
    expect(within(box).getByText('수집 때 자동 판정 12')).toBeInTheDocument()
    expect(within(box).getByText('자막 지정 4')).toBeInTheDocument()
    expect(within(box).getByLabelText('40화 수집 전 자막 지정')).toBeVisible()
  })

  /** 케이스 15 */
  it('자동 결정이면 진행 다음 회차부터 목록 끝까지와 「N화 이후」를 보인다', async () => {
    await renderFor({
      useSubtitle: true,
      subtitleBasis: { ordinals: [], fromOrdinal: 37 },
      episodes: episodesThrough(36, 24),
    })

    const box = await screen.findByRole('region', {
      name: '이번 실행 예상 회차(25화부터)의 줄거리 원천',
    })
    const cells = cellsOf(box)
    expect(cells).toHaveLength(12)
    expect(cells[0]).toHaveAccessibleName('25화 수집 전 자동')
    expect(cells.at(-1)).toHaveAccessibleName('36화 수집 전 자동')
    expect(within(box).getByText('37화 이후 자막')).toBeInTheDocument()
  })

  /** 케이스 16 */
  it('자막 보충이 꺼진 작품은 다섯째 칸이 「위키」이고 상자가 없다', async () => {
    const card = await renderFor({
      useSubtitle: false,
      subtitleBasis: { ordinals: [], fromOrdinal: null },
      episodes: episodesThrough(36, 24),
    })

    expect(await within(card).findByText('위키')).toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: /줄거리 원천$/ }),
    ).not.toBeInTheDocument()
  })

  it('자막 보충이 켜진 작품은 다섯째 칸이 「위키 + 자막 보충」이다', async () => {
    const card = await renderFor({
      useSubtitle: true,
      subtitleBasis: { ordinals: [], fromOrdinal: null },
      episodes: episodesThrough(36, 24),
    })

    expect(
      await within(card).findByText('위키 + 자막 보충'),
    ).toBeInTheDocument()
  })

  /** 케이스 17 */
  it('조회가 실패하면 실패 문구만 보이고 발주는 막지 않는다', async () => {
    const card = await renderFor('error')

    expect(
      await within(card).findByText('줄거리 원천을 불러오지 못했습니다'),
    ).toBeInTheDocument()
    expect(
      within(screen.getByRole('region', { name: '회차 범위' })).getByText(
        '줄거리 원천을 불러오지 못했습니다',
      ),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '발주 실행' })).toBeEnabled()
  })
})
