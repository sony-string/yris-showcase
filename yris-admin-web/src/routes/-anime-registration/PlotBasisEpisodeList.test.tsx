import { describe, expect, it, vi } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderWithProviders } from '@/test/test-utils'
import type { PlotBasisEpisode, SubtitleBasis } from '@/schemas/anime'
import { PlotBasisEpisodeList } from './PlotBasisEpisodeList'

/**
 * 회차 목록 (SPEC-FDH-135-plot-basis-ui §4 케이스 5·7·10·18).
 *
 * 저장 본문까지 가는 지정 케이스는 폼 테스트(`RegistrationForm.test.tsx`)가 본다 — 여기서는 칸을 고르면
 * 무엇이 보이는지만 고정한다.
 */

/** 1화부터 `last`화까지 — `decidedThrough`화까지 원천이 정해졌고 53화는 위키가 얇아 자막이다. */
function episodesOf(last: number, decidedThrough: number): PlotBasisEpisode[] {
  return Array.from({ length: last }, (_, index): PlotBasisEpisode => {
    const episodeOrdinal = index + 1
    if (episodeOrdinal > decidedThrough) {
      return {
        episodeOrdinal,
        state: 'pending',
        reason: null,
        wikiEnglishChars: null,
      }
    }
    return episodeOrdinal === 53
      ? {
          episodeOrdinal,
          state: 'subtitle',
          reason: 'thin_wiki_plot',
          wikiEnglishChars: 112,
        }
      : {
          episodeOrdinal,
          state: 'wiki',
          reason: 'wiki_plot_sufficient',
          wikiEnglishChars: 2400,
        }
  })
}

const NO_BASIS: SubtitleBasis = { ordinals: [], fromOrdinal: null }

function renderList(episodes: PlotBasisEpisode[], value = NO_BASIS) {
  const onChange = vi.fn()
  renderWithProviders(
    <PlotBasisEpisodeList
      episodes={episodes}
      value={value}
      onChange={onChange}
    />,
  )
  return onChange
}

const panel = () => screen.getByRole('region', { name: '고른 회차' })

describe('<PlotBasisEpisodeList />', () => {
  /** 케이스 5 */
  it('정해진 회차를 고르면 원천·위키 분량·잠금이 보이고 라디오는 없다', async () => {
    renderList(episodesOf(120, 94))

    await userEvent.click(screen.getByRole('button', { name: '53화 자막' }))

    expect(within(panel()).getByText('53화')).toBeInTheDocument()
    expect(within(panel()).getByText('자막')).toBeInTheDocument()
    expect(
      within(panel()).getByText('영어 112자 · 기준 미만'),
    ).toBeInTheDocument()
    expect(
      within(panel()).getByText('수집 때 정해져 바꿀 수 없음'),
    ).toBeInTheDocument()
    expect(
      within(panel()).queryByRole('radiogroup', { name: '수집 때 원천' }),
    ).not.toBeInTheDocument()
  })

  it('수집 전 회차를 고르면 자동 / 자막 라디오가 보인다', async () => {
    renderList(episodesOf(120, 94), { ordinals: [101], fromOrdinal: null })

    await userEvent.click(
      screen.getByRole('button', { name: '101화 수집 전 자막 지정' }),
    )

    const radios = within(panel()).getByRole('radiogroup', {
      name: '수집 때 원천',
    })
    expect(within(radios).getByRole('radio', { name: '자막' })).toBeChecked()
    expect(within(panel()).getByText('—')).toBeInTheDocument()
  })

  /** 케이스 7 */
  it('Shift+클릭 구간은 수집 전 회차에만 적용하고 정해진 회차 수를 함께 알린다', async () => {
    const user = userEvent.setup()
    renderList(episodesOf(120, 94))

    await user.click(screen.getByRole('button', { name: '90화 위키' }))
    await user.keyboard('{Shift>}')
    await user.click(screen.getByRole('button', { name: '100화 수집 전 자동' }))
    await user.keyboard('{/Shift}')

    expect(within(panel()).getByText('90–100화 (11화)')).toBeInTheDocument()
    expect(
      within(panel()).getByText('수집 전 6화에 적용 · 정해진 5화는 제외'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '95화 수집 전 자동' }),
    ).toHaveAttribute('aria-pressed', 'true')
  })

  it('정해진 회차만 고른 구간은 라디오 대신 잠금 문구다', async () => {
    const user = userEvent.setup()
    renderList(episodesOf(120, 94))

    await user.click(screen.getByRole('button', { name: '10화 위키' }))
    await user.keyboard('{Shift>}')
    await user.click(screen.getByRole('button', { name: '12화 위키' }))
    await user.keyboard('{/Shift}')

    expect(
      within(panel()).getByText('수집 때 정해져 바꿀 수 없음'),
    ).toBeInTheDocument()
    expect(within(panel()).queryByRole('radiogroup')).not.toBeInTheDocument()
  })

  /** 케이스 10 */
  it('30화가 넘으면 찾기로 그 칸을 고른다', async () => {
    const user = userEvent.setup()
    renderList(episodesOf(120, 94))

    await user.type(screen.getByLabelText('찾을 회차'), '53')
    await user.click(screen.getByRole('button', { name: '찾기' }))

    const cell = screen.getByRole('button', { name: '53화 자막' })
    expect(cell).toHaveAttribute('aria-pressed', 'true')
    expect(cell).toHaveFocus()
  })

  it('찾기 입력의 Enter는 찾기로 돈다', async () => {
    const user = userEvent.setup()
    renderList(episodesOf(120, 94))

    await user.type(screen.getByLabelText('찾을 회차'), '101{Enter}')

    expect(
      screen.getByRole('button', { name: '101화 수집 전 자동' }),
    ).toHaveAttribute('aria-pressed', 'true')
  })

  it('30화 이하 작품은 찾기 입력이 없다', () => {
    renderList(episodesOf(12, 8))

    expect(screen.queryByLabelText('찾을 회차')).not.toBeInTheDocument()
  })

  /** 케이스 18 */
  it('칸은 이름 있는 버튼이고 고른 상태를 aria-pressed로 알린다', async () => {
    renderList(episodesOf(120, 94))

    const cell = screen.getByRole('button', { name: '53화 자막' })
    expect(cell).toHaveAttribute('aria-pressed', 'false')

    await userEvent.click(cell)

    expect(cell).toHaveAttribute('aria-pressed', 'true')
  })

  it('끝 줄은 마지막 회차 다음부터를 가리킨다', () => {
    renderList(episodesOf(120, 94), { ordinals: [], fromOrdinal: 121 })

    const tail = screen.getByRole('radiogroup', { name: '121화 이후' })
    expect(within(tail).getByRole('radio', { name: '자막' })).toBeChecked()
  })

  it('회차가 없으면 「1화 이후」 한 줄만 있다', () => {
    renderList([])

    expect(
      screen.getByRole('radiogroup', { name: '1화 이후' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('group', { name: '회차 목록' }),
    ).not.toBeInTheDocument()
  })
})
