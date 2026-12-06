import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { RegisteredAnime } from '@/schemas/registered-anime'

/**
 * 잡 실행 요청 — 작품 선택 목록·선택 동선·실행 작품 카드 (SPEC 케이스 1~10).
 *
 * 목록과 폼이 같은 조회 하나를 나눠 쓰므로 화면째 띄워 검증한다. 조회는 MSW로만 가른다.
 */

function registeredAnime(
  overrides: Partial<RegisteredAnime> & Pick<RegisteredAnime, 'animeId'>,
): RegisteredAnime {
  return {
    displayTitle: `작품 ${overrides.animeId}`,
    isWithdrawn: false,
    incompleteReasons: [],
    hasActiveJob: false,
    progressedThrough: 7,
    requestedRange: { start: 1, end: 12 },
    ...overrides,
  }
}

function serveRegistered(items: RegisteredAnime[]) {
  server.use(
    http.get('*/v1/anime/registered', () => HttpResponse.json({ items })),
  )
}

const listArea = () => screen.getByRole('region', { name: '작품 선택 목록' })
const formArea = () => screen.getByRole('region', { name: '발주 폼' })

describe('<AnimeGeneratePage />', () => {
  it('등록 목록을 서버가 내린 순서 그대로 그린다', async () => {
    const orderedTitles = [
      '스파이 패밀리',
      '주술회전',
      '체인소 맨',
      '봇치 더 록!',
    ]
    serveRegistered(
      orderedTitles.map((displayTitle, index) =>
        registeredAnime({ animeId: index + 1, displayTitle }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/generate' })
    const rows = await within(listArea()).findAllByRole('listitem')

    orderedTitles.forEach((displayTitle, index) => {
      expect(rows[index]).toHaveTextContent(displayTitle)
    })
  })

  it('철회·미완성 등록 작품에 상태 배지를 붙인다', async () => {
    serveRegistered([
      registeredAnime({
        animeId: 12,
        displayTitle: '주술회전',
        isWithdrawn: true,
      }),
      registeredAnime({
        animeId: 31,
        displayTitle: '강철의 연금술사',
        incompleteReasons: ['wiki_entrypoint_missing'],
      }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate' })
    const rows = await within(listArea()).findAllByRole('listitem')

    expect(rows[0]).toHaveTextContent('철회됨')
    expect(rows[1]).toHaveTextContent('미완성 등록')
  })

  it('검색어를 넣으면 표시명이 걸린 행만 남긴다', async () => {
    serveRegistered([
      registeredAnime({ animeId: 23, displayTitle: '스파이 패밀리' }),
      registeredAnime({ animeId: 41, displayTitle: '체인소 맨' }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate' })
    await within(listArea()).findByText('스파이 패밀리')
    await userEvent.type(
      within(listArea()).getByRole('textbox', { name: '작품 검색' }),
      '스파이',
    )

    expect(within(listArea()).getByText('스파이 패밀리')).toBeInTheDocument()
    expect(within(listArea()).queryByText('체인소 맨')).not.toBeInTheDocument()
  })

  it('검색어가 식별자와 맞아도 그 행을 남긴다', async () => {
    serveRegistered([
      registeredAnime({ animeId: 23, displayTitle: '스파이 패밀리' }),
      registeredAnime({ animeId: 41, displayTitle: '체인소 맨' }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate' })
    await within(listArea()).findByText('스파이 패밀리')
    await userEvent.type(
      within(listArea()).getByRole('textbox', { name: '작품 검색' }),
      '23',
    )

    expect(within(listArea()).getByText('스파이 패밀리')).toBeInTheDocument()
    expect(within(listArea()).queryByText('체인소 맨')).not.toBeInTheDocument()
  })

  it('거르기에 아무것도 걸리지 않으면 검색 결과 없음을 알린다', async () => {
    serveRegistered([
      registeredAnime({ animeId: 23, displayTitle: '스파이 패밀리' }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate' })
    await within(listArea()).findByText('스파이 패밀리')
    await userEvent.type(
      within(listArea()).getByRole('textbox', { name: '작품 검색' }),
      '없는작품',
    )

    expect(
      within(listArea()).getByText('검색 결과가 없습니다'),
    ).toBeInTheDocument()
  })

  it('등록 작품이 0건이면 시작 안내와 작품 관리 링크를 그린다', async () => {
    serveRegistered([])

    await renderAppWithSession({ initialPath: '/anime/generate' })

    expect(
      await within(listArea()).findByText(
        '등록된 작품이 없습니다 — 작품 관리에서 먼저 등록하세요',
      ),
    ).toBeInTheDocument()
    expect(
      within(listArea()).getByRole('link', { name: '작품 관리' }),
    ).toHaveAttribute('href', '/anime/manage')
  })

  it('부적격 작품을 고르면 사유와 작품 관리 링크를 보이고 실행을 잠근다', async () => {
    serveRegistered([
      registeredAnime({
        animeId: 31,
        displayTitle: '강철의 연금술사',
        progressedThrough: null,
        requestedRange: null,
        incompleteReasons: ['wiki_entrypoint_missing', 'block_selection_empty'],
      }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate' })
    await userEvent.click(
      await within(listArea()).findByRole('button', {
        name: /강철의 연금술사/,
      }),
    )

    expect(
      await within(formArea()).findByText('위키 진입점이 등록되지 않았습니다'),
    ).toBeInTheDocument()
    expect(
      within(formArea()).getByText('생성 블록 선택이 비어 있습니다'),
    ).toBeInTheDocument()
    expect(
      within(formArea()).getByRole('link', { name: '작품 관리로 이동' }),
    ).toHaveAttribute('href', '/anime/manage/31')
    expect(
      within(formArea()).getByRole('button', { name: '발주 실행' }),
    ).toBeDisabled()
  })

  it('모르는 결손 사유는 원문을 병기해 보인다', async () => {
    serveRegistered([
      registeredAnime({
        animeId: 31,
        displayTitle: '강철의 연금술사',
        incompleteReasons: ['music_source_missing'],
      }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate?animeId=31' })

    expect(
      await within(formArea()).findByText(
        '등록 정보가 미완성입니다 (music_source_missing)',
      ),
    ).toBeInTheDocument()
  })

  it('실행 작품 카드에 누적 요청과 진행을 나란히 그린다', async () => {
    serveRegistered([
      registeredAnime({
        animeId: 23,
        displayTitle: '스파이 패밀리',
        requestedRange: { start: 1, end: 12 },
        progressedThrough: 7,
      }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate?animeId=23' })
    const card = await screen.findByRole('region', { name: '실행 작품 카드' })

    expect(card).toHaveTextContent('누적 요청 1–12화')
    expect(card).toHaveTextContent('진행 7화')
  })

  it('요청 이력도 진행도 없으면 카드가 그 사실을 문구로 말한다', async () => {
    serveRegistered([
      registeredAnime({
        animeId: 99,
        displayTitle: '하이큐!!',
        requestedRange: null,
        progressedThrough: null,
      }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate?animeId=99' })
    const card = await screen.findByRole('region', { name: '실행 작품 카드' })

    expect(card).toHaveTextContent('요청 이력 없음')
    expect(card).toHaveTextContent('진행 없음 — 성공한 실행이 아직 없습니다')
  })

  it('작품을 고르면 주소의 검색 파라미터에 그 식별자가 실린다', async () => {
    serveRegistered([
      registeredAnime({ animeId: 41, displayTitle: '체인소 맨' }),
    ])

    const { router } = await renderAppWithSession({
      initialPath: '/anime/generate',
    })
    await userEvent.click(
      await within(listArea()).findByRole('button', { name: /체인소 맨/ }),
    )

    await waitFor(() => {
      expect(router.state.location.searchStr).toBe('?animeId=41')
    })
    // 설정 보기는 목록이 아니라 고른 작품의 편집으로 간다 — 목적지 고정이 없어 새던 회귀.
    expect(
      within(formArea()).getByRole('link', { name: '작품 설정 보기' }),
    ).toHaveAttribute('href', '/anime/manage/41')
  })

  it('주소에 실린 식별자로 들어오면 그 작품이 선택된 채로 열린다', async () => {
    serveRegistered([
      registeredAnime({ animeId: 23, displayTitle: '스파이 패밀리' }),
      registeredAnime({ animeId: 41, displayTitle: '체인소 맨' }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate?animeId=41' })

    expect(
      await within(formArea()).findByRole('region', { name: '실행 작품 카드' }),
    ).toHaveTextContent('체인소 맨')
    expect(
      within(listArea()).getByRole('button', { name: /체인소 맨/ }),
    ).toHaveAttribute('aria-pressed', 'true')
  })

  it('주소의 작품이 목록에 없으면 무선택으로 두고 한 줄로 알린다', async () => {
    serveRegistered([
      registeredAnime({ animeId: 23, displayTitle: '스파이 패밀리' }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate?animeId=999' })

    expect(
      await within(formArea()).findByText(
        '주소의 작품을 목록에서 찾지 못했습니다',
      ),
    ).toBeInTheDocument()
    expect(
      within(formArea()).queryByRole('button', { name: '발주 실행' }),
    ).not.toBeInTheDocument()
  })

  it('주소의 식별자가 숫자가 아니면 무선택으로 연다', async () => {
    serveRegistered([
      registeredAnime({ animeId: 23, displayTitle: '스파이 패밀리' }),
    ])

    await renderAppWithSession({ initialPath: '/anime/generate?animeId=abc' })

    expect(
      await within(formArea()).findByText('왼쪽 목록에서 작품을 선택하세요'),
    ).toBeInTheDocument()
  })
})
