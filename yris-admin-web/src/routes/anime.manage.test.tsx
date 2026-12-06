import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import {
  MOCK_UNREGISTERED_ANIME_ID,
  resetAnimeMocks,
} from '@/mocks/anime-handlers'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 작품 관리 세 라우트 — 목록·등록·편집 (SPEC-FDH-135-list-ui §4 · SPEC-FDH-135-form §3.1).
 *
 * 폼 자체는 `-anime-registration/RegistrationForm.test.tsx`가 본다. 여기서 보는 것은 목록과
 * **라우팅**이다 — 등록·편집 라우트가 목록의 자식이 아니라는 것까지.
 */

const requests: { method: string; url: URL }[] = []
server.events.on('request:start', ({ request }) => {
  const url = new URL(request.url)
  if (url.pathname.includes('/v1/anime')) {
    requests.push({ method: request.method, url })
  }
})

function listRequests() {
  return requests
    .filter((request) =>
      request.url.pathname.endsWith('/v1/anime/registrations'),
    )
    .map((request) => request.url.searchParams)
}

beforeEach(() => {
  requests.length = 0
  resetAnimeMocks()
})

async function openList() {
  const rendered = await renderAppWithSession({ initialPath: '/anime/manage' })
  await screen.findByRole('link', { name: '목 작품 25' })
  return rendered
}

function rowCount() {
  return within(screen.getByRole('list', { name: '등록된 작품' })).getAllByRole(
    'listitem',
  ).length
}

describe('작품 관리 목록', () => {
  it('제목·등록 링크·작품 행이 서고 등록 폼은 없다 (케이스 1)', async () => {
    await openList()

    expect(
      screen.getByRole('heading', { name: '작품 관리' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '작품 등록' })).toHaveAttribute(
      'href',
      '/anime/manage/new',
    )
    expect(rowCount()).toBe(20)
    expect(screen.queryByLabelText('위키 진입점')).not.toBeInTheDocument()
  })

  it('행을 누르면 그 작품의 설정 편집으로 간다 (케이스 2)', async () => {
    const user = userEvent.setup()
    const { router } = await openList()

    await user.click(screen.getByRole('link', { name: '목 작품 25' }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime/manage/25')
    })
    expect(
      await screen.findByRole('heading', { name: '작품 설정 편집' }),
    ).toBeInTheDocument()
  })

  it('결손 사유마다 칩, 철회는 「철회됨」 칩이다 (케이스 3)', async () => {
    const user = userEvent.setup()
    await openList()
    await user.click(screen.getByRole('button', { name: '더 불러오기' }))
    await screen.findByText('마지막 작품입니다')

    const incomplete = screen.getByRole('link', { name: '목 작품 3' })
      .parentElement as HTMLElement
    expect(
      within(incomplete).getByText('위키 진입점이 등록되지 않았습니다'),
    ).toBeInTheDocument()
    expect(
      within(incomplete).getByText('생성 블록 선택이 비어 있습니다'),
    ).toBeInTheDocument()
    const withdrawn = screen.getByRole('link', { name: '목 작품 5' })
      .parentElement as HTMLElement
    expect(within(withdrawn).getByText('철회됨')).toBeInTheDocument()
  })

  it('「더 불러오기」는 커서로 다음 묶음을 아래에 붙이고 끝을 알린다 (케이스 4)', async () => {
    const user = userEvent.setup()
    await openList()

    await user.click(screen.getByRole('button', { name: '더 불러오기' }))

    expect(await screen.findByText('마지막 작품입니다')).toBeInTheDocument()
    expect(rowCount()).toBe(25)
    expect(listRequests().map((params) => params.get('cursor'))).toEqual([
      null,
      '6',
    ])
  })

  it('이어 받기가 실패하면 붙은 행을 두고 「다시 시도」로 잇는다 (케이스 5)', async () => {
    const user = userEvent.setup()
    await openList()
    server.use(
      http.get(
        '*/v1/anime/registrations',
        () => HttpResponse.json({}, { status: 500 }),
        { once: true },
      ),
    )

    await user.click(screen.getByRole('button', { name: '더 불러오기' }))

    expect(await screen.findByText('불러오지 못했습니다')).toBeInTheDocument()
    expect(rowCount()).toBe(20)

    await user.click(
      screen.getByRole('button', { name: '작품 목록 이어 불러오기 다시 시도' }),
    )
    expect(await screen.findByText('마지막 작품입니다')).toBeInTheDocument()
    expect(rowCount()).toBe(25)
  })

  it('검색어는 멈춘 뒤 한 번 나가고 맞는 행만 남는다 (케이스 6)', async () => {
    const user = userEvent.setup()
    await openList()

    await user.type(screen.getByLabelText('작품 검색'), '프리렌')

    await waitFor(() => expect(rowCount()).toBe(1))
    expect(
      screen.getByRole('link', { name: '장송의 프리렌' }),
    ).toBeInTheDocument()
    expect(listRequests().filter((params) => params.has('query'))).toHaveLength(
      1,
    )
    expect(listRequests().at(-1)?.get('query')).toBe('프리렌')
  })

  it('검색 결과가 없으면 검색어를 담아 알린다 (케이스 7)', async () => {
    const user = userEvent.setup()
    await openList()

    await user.type(screen.getByLabelText('작품 검색'), '없는작품')

    expect(
      await screen.findByText('‘없는작품’에 맞는 작품이 없습니다'),
    ).toBeInTheDocument()
  })
})

describe('작품 등록·편집 라우트', () => {
  /** 케이스 9 — 성공하면 방금 만든 작품의 편집 화면으로 간다. */
  it('목록의 「작품 등록」에서 등록하면 편집 화면으로 이동한다', async () => {
    const user = userEvent.setup()
    const { router } = await openList()

    await user.click(screen.getByRole('link', { name: '작품 등록' }))
    expect(
      await screen.findByRole('heading', { name: '작품 등록' }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime/manage/new')

    await user.type(screen.getByLabelText('위키 진입점'), 'onepiece.fandom.com')
    await user.type(screen.getByLabelText('AniList 미디어 ID'), '21')
    await user.type(screen.getByLabelText('시즌'), '1')
    await user.click(
      screen.getByRole('button', { name: 'AniList 식별자 추가' }),
    )
    await user.type(screen.getByLabelText('TMDB 시리즈 ID'), '37854')
    await user.click(screen.getByRole('checkbox', { name: '회차 줄거리' }))
    await user.click(screen.getByRole('button', { name: /^저장/ }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime/manage/7')
    })
    expect(
      await screen.findByRole('heading', { name: '작품 설정 편집' }),
    ).toBeInTheDocument()
  })

  /**
   * 프리필은 라우터 pending으로 기다린다(SPEC-FDH-135-form §3.3).
   *
   * 이 테스트가 곧 **편집 라우트 파일명의 밑줄 검사**다. 밑줄이 없으면 이 라우트가 목록의
   * 자식이 되고, 목록에는 `<Outlet/>`이 없어 여기서 아무것도 그려지지 않는다.
   */
  it('편집 라우트는 목록의 자식이 아니고 프리필이 채워진 채 열린다', async () => {
    await renderAppWithSession({ initialPath: '/anime/manage/7' })

    expect(
      await screen.findByRole('heading', { name: '작품 설정 편집' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: '작품 관리' }),
    ).not.toBeInTheDocument()

    expect(screen.getByLabelText('위키 진입점')).toHaveValue(
      'onepiece.fandom.com',
    )
    expect(screen.getByRole('checkbox', { name: '연표' })).toBeChecked()
    // 목이 `anilistImage: false`로 주는 값이 그대로 열린다.
    expect(
      screen.getByRole('checkbox', { name: /AniList 이미지 수집/ }),
    ).not.toBeChecked()
    expect(screen.getByRole('button', { name: /^저장/ })).toBeDisabled()
  })

  it('등록 설정이 없는 작품은 빈 폼과 안내로 열리고 저장이 PUT 한 번이다 (케이스 8)', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({
      initialPath: `/anime/manage/${MOCK_UNREGISTERED_ANIME_ID}`,
    })

    expect(
      await screen.findByText(
        '등록 설정이 실리지 않은 작품입니다 — 저장하면 등록 설정을 싣습니다',
      ),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('위키 진입점')).toHaveValue('')

    await user.type(screen.getByLabelText('위키 진입점'), 'onepiece.fandom.com')
    await user.type(screen.getByLabelText('AniList 미디어 ID'), '21')
    await user.type(screen.getByLabelText('시즌'), '1')
    await user.click(
      screen.getByRole('button', { name: 'AniList 식별자 추가' }),
    )
    await user.type(screen.getByLabelText('TMDB 시리즈 ID'), '37854')
    await user.click(screen.getByRole('checkbox', { name: '회차 줄거리' }))
    await user.click(screen.getByRole('button', { name: /^저장/ }))

    await waitFor(() => {
      expect(
        screen.queryByText(
          '등록 설정이 실리지 않은 작품입니다 — 저장하면 등록 설정을 싣습니다',
        ),
      ).not.toBeInTheDocument()
    })
    expect(
      requests.filter(
        (request) =>
          request.method === 'PUT' &&
          request.url.pathname.endsWith(
            `/v1/anime/${MOCK_UNREGISTERED_ANIME_ID}/registration`,
          ),
      ),
    ).toHaveLength(1)
  })
})

/** 자막 보충 — 편집 라우트가 회차 원천을 함께 받아 지정을 맞춘다(SPEC-FDH-135-plot-basis-ui §2). */
describe('작품 설정 편집 — 자막 보충', () => {
  /** 120화 · 94화까지 원천이 정해진 작품. */
  const PLOT_BASIS = {
    useSubtitle: true,
    subtitleBasis: { ordinals: [], fromOrdinal: 101 },
    episodes: Array.from({ length: 120 }, (_, index) => {
      const episodeOrdinal = index + 1
      return episodeOrdinal <= 94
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
    }),
  }

  function serveSubtitleSettings(subtitleBasis: {
    ordinals: number[]
    fromOrdinal: number | null
  }) {
    server.use(
      http.get('*/v1/anime/7/registration', () =>
        HttpResponse.json({
          wikiEntrypoint: 'onepiece.fandom.com',
          sourceToggles: { subs: true, anilistImage: false },
          anilistMediaIds: [{ season: 1, mediaId: 21 }],
          tmdbSeriesId: 37854,
          blockSelection: ['episode-summary'],
          musicSource: 'wiki_catalog',
          useSubtitle: true,
          subtitleBasis,
          withdrawnAt: null,
          withdrawnBy: null,
        }),
      ),
      http.get('*/v1/anime/7/plot-basis', () =>
        HttpResponse.json({ ...PLOT_BASIS, subtitleBasis }),
      ),
    )
  }

  /** 케이스 11 */
  it('목록 안으로 들어온 「N화 이후」를 칸 지정으로 옮겨 열고, 열기만 해서는 저장이 켜지지 않는다', async () => {
    serveSubtitleSettings({ ordinals: [], fromOrdinal: 101 })

    await renderAppWithSession({ initialPath: '/anime/manage/7' })

    expect(
      await screen.findByRole('button', { name: '101화 수집 전 자막 지정' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '120화 수집 전 자막 지정' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '100화 수집 전 자동' }),
    ).toBeInTheDocument()
    expect(
      within(screen.getByRole('radiogroup', { name: '121화 이후' })).getByRole(
        'radio',
        { name: '자막' },
      ),
    ).toBeChecked()
    expect(screen.getByRole('button', { name: /^저장/ })).toBeDisabled()
  })

  it('저장하면 회차 원천과 개요 카드의 등록 설정을 새로 읽힌다', async () => {
    serveSubtitleSettings({ ordinals: [], fromOrdinal: null })
    const user = userEvent.setup()
    const { queryClient } = await renderAppWithSession({
      initialPath: '/anime/manage/7',
    })
    // 개요 탭이 받아 둔 같은 작품의 등록 설정 — 편집 저장 뒤 낡은 값으로 남으면 안 된다.
    queryClient.setQueryData(['anime', '7', 'registration'], {})

    await user.click(
      await screen.findByRole('button', { name: '101화 수집 전 자동' }),
    )
    await user.click(
      within(
        screen.getByRole('radiogroup', { name: '수집 때 원천' }),
      ).getByRole('radio', { name: '자막' }),
    )
    await user.click(screen.getByRole('button', { name: /^저장/ }))

    await screen.findByText('저장했습니다.')
    expect(
      requests.filter(
        (request) =>
          request.method === 'GET' &&
          request.url.pathname.endsWith('/v1/anime/7/plot-basis'),
      ),
    ).toHaveLength(2)
    expect(
      queryClient.getQueryState(['anime', '7', 'registration'])?.isInvalidated,
    ).toBe(true)
  })
})
