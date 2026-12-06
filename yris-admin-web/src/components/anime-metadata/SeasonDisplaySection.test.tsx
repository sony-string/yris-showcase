import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetAnimeSeasonMocks } from '@/mocks/anime-season-handlers'
import { renderWithProviders } from '@/test/test-utils'
import { SeasonDisplaySection } from './SeasonDisplaySection'

/**
 * 시즌 표시 번호 영역 (SPEC-FDH-371-admin-web 케이스 1~8).
 *
 * 기본 목은 S1 통산 1~23(시작 1), S2 통산 24~26(시작 0)이다. 저장은 목 값을 실제로 고친다.
 */

const SEASONS_PATH = '*/v1/anime/:animeId/seasons'
const SAVE_PATH = '*/v1/anime/:animeId/seasons/:seasonNumber/display-start'

function renderSection() {
  renderWithProviders(<SeasonDisplaySection animeId="17" />)
  return screen.findByRole('table', { name: '시즌 표시 번호 목록' })
}

function rowOf(table: HTMLElement, season: string) {
  const row = within(table).getByText(season).closest('tr')
  if (!row) throw new Error(`${season} 줄이 없다`)
  return row
}

/** 저장 요청 본문을 모은다 — 응답은 목에 넘긴다. */
function recordSaves() {
  const bodies: unknown[] = []
  server.use(
    http.put(SAVE_PATH, async ({ request }) => {
      bodies.push(await request.clone().json())
      return undefined
    }),
  )
  return bodies
}

describe('<SeasonDisplaySection />', () => {
  beforeEach(() => {
    resetAnimeSeasonMocks()
  })

  it('시즌마다 통산 구간·시작 번호·보이는 번호를 그린다', async () => {
    server.use(
      http.get(SEASONS_PATH, () =>
        HttpResponse.json({
          seasons: [
            {
              seasonNumber: 1,
              displayStartNumber: 1,
              episodes: Array.from({ length: 23 }, (_, index) => ({
                absoluteNumber: index + 1,
                episodeNumber: index + 1,
                displayEpisodeNumber: index + 1,
              })),
            },
            {
              seasonNumber: 2,
              displayStartNumber: 1,
              episodes: [
                {
                  absoluteNumber: 24,
                  episodeNumber: 1,
                  displayEpisodeNumber: 1,
                },
              ],
            },
          ],
        }),
      ),
    )
    const table = await renderSection()

    const first = rowOf(table, '시즌 1')
    expect(first).toHaveTextContent('1 ~ 23화 (23개)')
    expect(first).toHaveTextContent('1(기본)')
    expect(first).toHaveTextContent('S1 · 1화 ~ S1 · 23화')
    const second = rowOf(table, '시즌 2')
    expect(second).toHaveTextContent('24화 (1개)')
    expect(second).toHaveTextContent('S2 · 1화')
  })

  it('고친 값을 저장하면 그 값만 보내고 다시 읽은 번호로 그린다', async () => {
    const user = userEvent.setup()
    const bodies = recordSaves()
    const table = await renderSection()

    await user.click(screen.getByRole('button', { name: '시즌 2 고치기' }))
    const input = screen.getByRole('textbox', { name: '시즌 2 시작 번호' })
    await user.clear(input)
    await user.type(input, '1')
    await user.click(screen.getByRole('button', { name: '시즌 2 저장' }))

    await waitFor(() =>
      expect(rowOf(table, '시즌 2')).toHaveTextContent('S2 · 1화 ~ S2 · 3화'),
    )
    expect(bodies).toEqual([{ displayStartNumber: 1 }])
    expect(
      screen.queryByRole('textbox', { name: '시즌 2 시작 번호' }),
    ).not.toBeInTheDocument()
  })

  it('입력하는 동안 보이는 번호를 옛 구간 → 새 구간으로 미리 보인다', async () => {
    const user = userEvent.setup()
    const table = await renderSection()

    await user.click(screen.getByRole('button', { name: '시즌 1 고치기' }))
    const input = screen.getByRole('textbox', { name: '시즌 1 시작 번호' })
    await user.clear(input)
    await user.type(input, '0')

    const row = rowOf(table, '시즌 1')
    expect(row.querySelector('s')).toHaveTextContent('S1 · 1화 ~ S1 · 23화')
    expect(row.querySelector('b')).toHaveTextContent('S1 · 0화 ~ S1 · 22화')
    // 다른 줄은 한 번에 한 줄만 고치므로 잠긴다.
    expect(screen.getByRole('button', { name: '시즌 2 고치기' })).toBeDisabled()
  })

  it.each(['-1', '1.5', '', '10000'])(
    '0 이상 정수가 아닌 값(%j)은 보내지 않고 사유를 보인다',
    async (value) => {
      const user = userEvent.setup()
      const bodies = recordSaves()
      await renderSection()

      await user.click(screen.getByRole('button', { name: '시즌 2 고치기' }))
      const input = screen.getByRole('textbox', { name: '시즌 2 시작 번호' })
      await user.clear(input)
      if (value) await user.type(input, value)
      await user.click(screen.getByRole('button', { name: '시즌 2 저장' }))

      expect(
        screen.getByText('0~9999 사이 정수를 넣어 주세요'),
      ).toBeInTheDocument()
      expect(bodies).toEqual([])
    },
  )

  it('취소하면 보내지 않고 원래 값으로 돌아간다', async () => {
    const user = userEvent.setup()
    const bodies = recordSaves()
    const table = await renderSection()

    await user.click(screen.getByRole('button', { name: '시즌 2 고치기' }))
    await user.type(
      screen.getByRole('textbox', { name: '시즌 2 시작 번호' }),
      '5',
    )
    await user.click(screen.getByRole('button', { name: '시즌 2 취소' }))

    expect(rowOf(table, '시즌 2')).toHaveTextContent('S2 · 0화 ~ S2 · 2화')
    expect(bodies).toEqual([])
  })

  it('적재된 시즌이 없으면 메타 게시가 먼저라고 안내한다', async () => {
    server.use(http.get(SEASONS_PATH, () => HttpResponse.json({ seasons: [] })))
    renderWithProviders(<SeasonDisplaySection animeId="17" />)

    expect(
      await screen.findByText(
        '작품 게시 후에 정할 수 있습니다 — 운영 DB에 시즌이 아직 없습니다',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
  })

  it('조회가 실패하면 영역 안에 오류와 다시 시도를 보인다', async () => {
    server.use(
      http.get(SEASONS_PATH, () => new HttpResponse(null, { status: 500 })),
    )
    renderWithProviders(<SeasonDisplaySection animeId="17" />)

    expect(
      await screen.findByRole('button', { name: '시즌 표시 번호 다시 시도' }),
    ).toBeInTheDocument()
  })

  it('없는 시즌이라는 거절을 받으면 그 사유를 보이고 다시 읽는다', async () => {
    const user = userEvent.setup()
    let reads = 0
    server.use(
      http.get(SEASONS_PATH, () => {
        reads += 1
        return undefined
      }),
      http.put(SAVE_PATH, () =>
        HttpResponse.json(
          { type: 'season-not-found', title: 'x', status: 404, detail: 'x' },
          { status: 404 },
        ),
      ),
    )
    await renderSection()

    await user.click(screen.getByRole('button', { name: '시즌 2 고치기' }))
    await user.click(screen.getByRole('button', { name: '시즌 2 저장' }))

    expect(
      await screen.findByText(
        '이 시즌이 운영 DB에 없습니다 — 목록을 다시 읽습니다',
      ),
    ).toBeInTheDocument()
    await waitFor(() => expect(reads).toBe(2))
  })
})
