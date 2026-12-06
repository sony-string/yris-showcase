import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'
import { HttpResponse, http } from 'msw'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { server } from '@/mocks/server'
import { renderWithProviders } from '@/test/test-utils'
import type { ExternalAnimeCandidates } from '@/schemas/anime'
import { CandidatePicker } from './CandidatePicker'

/**
 * 후보 비교·선택 (SPEC-FDH-135-candidate-ui §4).
 *
 * 두 열의 독립이 이 컴포넌트의 요점이라, 한쪽 상태만 바꾼 응답을 여러 개 두고 다른 쪽이 그대로인지
 * 본다.
 */

const BOTH_OK: ExternalAnimeCandidates = {
  anilist: {
    status: 'ok',
    candidates: [
      {
        providerId: 21,
        title: 'ONE PIECE',
        year: 1999,
        format: 'TV',
        episodeCount: null,
        isLiveAction: false,
        conflict: null,
      },
      {
        providerId: 171630,
        title: 'THE ONE PIECE',
        year: 2027,
        format: null,
        episodeCount: 7,
        isLiveAction: false,
        conflict: { animeId: 3 },
      },
    ],
  },
  tmdb: {
    status: 'ok',
    candidates: [
      {
        providerId: 37854,
        title: '원피스',
        year: 1999,
        format: 'TV',
        episodeCount: 24,
        isLiveAction: false,
        conflict: null,
      },
      {
        providerId: 111110,
        title: '원피스 실사판',
        year: 2023,
        format: 'TV',
        episodeCount: 8,
        isLiveAction: true,
        conflict: null,
      },
    ],
  },
}

/** 선택 상태의 소유는 폼이다 — 테스트도 같은 구도로 감싼다(§5). */
function PickerHarness({
  onSelectionChange,
}: {
  onSelectionChange?: (value: unknown) => void
} = {}) {
  const [value, setValue] = useState<{
    anilistMediaIds: { season: number; mediaId: number }[]
    tmdbSeriesId: number | null
  }>({ anilistMediaIds: [], tmdbSeriesId: null })

  return (
    <>
      <CandidatePicker
        value={value}
        onChange={(next) => {
          setValue(next)
          onSelectionChange?.(next)
        }}
      />
      <output data-testid="selection">{JSON.stringify(value)}</output>
    </>
  )
}

function stubCandidates(
  response: ExternalAnimeCandidates,
  onCall?: () => void,
) {
  server.use(
    http.get('*/v1/external-anime-candidates', () => {
      onCall?.()
      return HttpResponse.json(response)
    }),
  )
}

async function search(term = 'One Piece') {
  const user = userEvent.setup()
  await user.type(screen.getByLabelText('작품 검색어'), term)
  await user.click(screen.getByRole('button', { name: '후보 검색' }))
  return user
}

describe('CandidatePicker', () => {
  it('입력만으로는 호출하지 않고, 검색어가 비면 버튼이 비활성이다', async () => {
    const onCall = vi.fn()
    stubCandidates(BOTH_OK, onCall)
    const user = userEvent.setup()
    renderWithProviders(<PickerHarness />)

    expect(screen.getByRole('button', { name: '후보 검색' })).toBeDisabled()

    await user.type(screen.getByLabelText('작품 검색어'), 'One Piece')

    // 자동 검색을 두면 타이핑 한 글자마다 남의 서비스를 부른다(ARCH §5 — 명시적 실행).
    expect(onCall).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: '후보 검색' })).toBeEnabled()
  })

  it('검색을 실행하면 한 번 호출하고 두 열을 그린다', async () => {
    const onCall = vi.fn()
    stubCandidates(BOTH_OK, onCall)
    renderWithProviders(<PickerHarness />)

    await search()

    await screen.findByText('ONE PIECE')
    expect(onCall).toHaveBeenCalledTimes(1)
    expect(screen.getByRole('heading', { name: 'AniList' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'TMDB' })).toBeInTheDocument()
    // 후보마다 연도·매체·회차 수가 붙는다.
    expect(screen.getByText(/1999 · TV · 24화/)).toBeInTheDocument()
  })

  it('실사 후보를 구분해 표시한다 — 화면이 다시 판정하지 않는다', async () => {
    stubCandidates(BOTH_OK)
    renderWithProviders(<PickerHarness />)

    await search()
    await screen.findByText('원피스 실사판')

    expect(screen.getByText('실사')).toBeInTheDocument()
  })

  it('값이 비는 필드를 0화·빈칸으로 그리지 않는다', async () => {
    stubCandidates(BOTH_OK)
    renderWithProviders(<PickerHarness />)

    await search()
    await screen.findByText('ONE PIECE')

    // 방영 중 작품(회차 수 없음)·미방영작(매체 종류 없음)이 실제로 이렇게 온다.
    expect(screen.getByText(/1999 · TV · 방영 중 \/ 미정/)).toBeInTheDocument()
    expect(screen.getByText(/2027 · — · 7화/)).toBeInTheDocument()
  })

  it('한쪽 열만 실패하면 그 열에만 안내가 뜨고 다른 열은 그대로다', async () => {
    stubCandidates({
      anilist: BOTH_OK.anilist,
      tmdb: { status: 'failed', candidates: [] },
    })
    renderWithProviders(<PickerHarness />)

    await search()
    await screen.findByText('ONE PIECE')

    expect(
      screen.getByText(/식별자를 직접 입력할 수 있습니다/),
    ).toBeInTheDocument()
    expect(screen.getByText('THE ONE PIECE')).toBeInTheDocument()
  })

  it('후보 0건은 실패와 다른 문면이다', async () => {
    stubCandidates({
      anilist: BOTH_OK.anilist,
      tmdb: { status: 'ok', candidates: [] },
    })
    renderWithProviders(<PickerHarness />)

    await search()
    await screen.findByText('ONE PIECE')

    expect(screen.getByText(/후보 없음/)).toBeInTheDocument()
    expect(screen.queryByText(/조회에 실패했습니다/)).not.toBeInTheDocument()
  })

  it('양쪽이 다 실패해도 두 열에 사유만 뜬다', async () => {
    stubCandidates({
      anilist: { status: 'failed', candidates: [] },
      tmdb: { status: 'failed', candidates: [] },
    })
    renderWithProviders(<PickerHarness />)

    await search()

    await waitFor(() => {
      expect(screen.getAllByText(/조회에 실패했습니다/)).toHaveLength(2)
    })
  })

  /** 호출은 성공하고 후보만 비어 «조회 실패»로도 그릴 수 없는 상태다(§3.3). */
  it('AniList 열이 0건이면 영문·일본어 검색 안내를 붙인다', async () => {
    stubCandidates({
      anilist: { status: 'ok', candidates: [] },
      tmdb: BOTH_OK.tmdb,
    })
    renderWithProviders(<PickerHarness />)

    await search('원피스')

    expect(
      await screen.findByText(/AniList는 영문·일본어 제목으로 검색해 보세요/),
    ).toBeInTheDocument()
  })

  it('AniList는 여러 개를 시즌과 짝지어 올린다', async () => {
    stubCandidates(BOTH_OK)
    const user = await (async () => {
      renderWithProviders(<PickerHarness />)
      return search()
    })()
    await screen.findByText('ONE PIECE')

    await user.click(screen.getByRole('checkbox', { name: 'ONE PIECE 선택' }))
    await user.click(
      screen.getByRole('checkbox', { name: 'THE ONE PIECE 선택' }),
    )

    const selection = JSON.parse(
      screen.getByTestId('selection').textContent ?? '{}',
    ) as { anilistMediaIds: { season: number; mediaId: number }[] }
    expect(selection.anilistMediaIds).toStrictEqual([
      { season: 1, mediaId: 21 },
      { season: 2, mediaId: 171630 },
    ])
  })

  it('TMDB는 하나만 유지한다 — 다시 고르면 대체된다', async () => {
    stubCandidates(BOTH_OK)
    renderWithProviders(<PickerHarness />)
    const user = await search()
    await screen.findByText('원피스')

    await user.click(screen.getByRole('radio', { name: '원피스 선택' }))
    await user.click(screen.getByRole('radio', { name: '원피스 실사판 선택' }))

    const selection = JSON.parse(
      screen.getByTestId('selection').textContent ?? '{}',
    ) as { tmdbSeriesId: number | null }
    expect(selection.tmdbSeriesId).toBe(111110)
  })

  /** 제목은 비교용 표시일 뿐이라 어디에도 채우지 않는다(PRD NFR-4). */
  it('선택 결과에 식별자만 담기고 제목은 담기지 않는다', async () => {
    stubCandidates(BOTH_OK)
    renderWithProviders(<PickerHarness />)
    const user = await search()
    await screen.findByText('ONE PIECE')

    await user.click(screen.getByRole('checkbox', { name: 'ONE PIECE 선택' }))

    const raw = screen.getByTestId('selection').textContent ?? ''
    expect(raw).toContain('"mediaId":21')
    expect(raw).not.toContain('ONE PIECE')
  })

  it('겹치는 후보를 알리되 선택은 막지 않는다', async () => {
    stubCandidates(BOTH_OK)
    renderWithProviders(<PickerHarness />)
    const user = await search()
    await screen.findByText('THE ONE PIECE')

    expect(
      screen.getByText(/이미 작품 #3이\(가\) 쓰는 식별자입니다/),
    ).toBeInTheDocument()

    // 최종 차단은 저장 요청의 서버 판정이 한다(ARCH §6 D-3).
    const checkbox = screen.getByRole('checkbox', {
      name: 'THE ONE PIECE 선택',
    })
    expect(checkbox).toBeEnabled()
    await user.click(checkbox)
    expect(screen.getByTestId('selection').textContent).toContain('171630')
  })

  it('TMDB 열에 로고와 고지문이 함께 보인다', async () => {
    stubCandidates(BOTH_OK)
    renderWithProviders(<PickerHarness />)

    await search()
    await screen.findByText('원피스')

    expect(screen.getByRole('img', { name: 'TMDB' })).toBeInTheDocument()
    expect(
      screen.getByText(/This product uses TMDB and the TMDB APIs/),
    ).toBeInTheDocument()
  })
})
