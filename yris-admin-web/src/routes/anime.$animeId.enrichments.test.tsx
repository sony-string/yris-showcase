import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import {
  EMPTY_ENRICHMENT_ANIME_ID,
  ENRICHMENT_ANIME_ID,
  resetEnrichmentMocks,
} from '@/mocks/enrichment-handlers'
import { renderApp, renderAppWithSession } from '@/test/test-utils'
import { EPISODE_RANGE_DEBOUNCE_MS } from './-enrichment/EnrichmentFilters'

/**
 * 보강 후보 탭 — 목록·좁히기·쪽 (SPEC-FDH-143-web §4 케이스 1·13·28~36·38·39·41).
 *
 * 기본 목(`mocks/enrichment-handlers`)이 곧 계약 예시라 대부분의 케이스가 그 위에서 선다 —
 * 작품 21은 후보 121건, 작품 22는 0건이다. 좁히기·정렬·쪽 나누기는 목이 서버 규칙대로 하고,
 * 이 파일이 보는 것은 **화면이 무엇을 요청하고 무엇을 그리는가**다.
 */

const TAB_PATH = `/anime/${ENRICHMENT_ANIME_ID}/enrichments`
const EMPTY_TAB_PATH = `/anime/${EMPTY_ENRICHMENT_ANIME_ID}/enrichments`
const LIST_URL = '*/v1/anime/:animeId/enrichment-candidates'

const cards = () => screen.findAllByRole('article')
const cardLabels = () =>
  screen.getAllByRole('article').map((card) => card.getAttribute('aria-label'))

/** 목록 요청의 쿼리스트링을 기록한다 — 응답은 기본 목이 그대로 낸다. */
function captureRequests() {
  const seen: URLSearchParams[] = []
  server.use(
    http.get(LIST_URL, ({ request }) => {
      seen.push(new URL(request.url).searchParams)
      return undefined
    }),
  )
  return { last: () => seen[seen.length - 1], count: () => seen.length }
}

interface RowSeed {
  candidateId: string
  episodeN: number
  blockType: string
}

/** 응답 순서를 이 파일이 직접 정할 때 쓰는 최소 행 — 화면이 다시 정렬하는지 보는 자리다. */
function row({ candidateId, episodeN, blockType }: RowSeed) {
  return {
    candidateId,
    episodeN,
    targetLabel: `${episodeN}화`,
    blockType,
    confidenceScore: 0.5,
    thresholdT: 0.85,
    candidateContent: `${episodeN}화 후보 본문`,
    candidatePayload: { content: `${episodeN}화 후보 본문` },
    citationLines: [1],
    entityRefs: [],
    conditionLineCite: true,
    conditionConfidence: false,
    conditionNoForwardBleed: true,
    conditionHarness: true,
    conditionNoNewEntity: true,
    harnessStopReason: 'pass',
    harnessFindings: [],
    decision: 'none',
  }
}

function respondWith(
  items: ReturnType<typeof row>[],
  totalCount = items.length,
) {
  server.use(
    http.get(LIST_URL, () =>
      HttpResponse.json({ items, page: 1, size: 20, totalCount }),
    ),
  )
}

function failWith(status: number, type: string) {
  server.use(
    http.get(LIST_URL, () =>
      HttpResponse.json(
        { type, title: type, status, detail: 'diagnostic' },
        { status },
      ),
    ),
  )
}

beforeEach(() => {
  resetEnrichmentMocks()
})

afterEach(() => {
  server.events.removeAllListeners()
})

describe('<AnimeEnrichmentsPage /> 목록', () => {
  it('받은 순서 그대로 카드를 세운다 — 화면이 다시 정렬하지 않는다 (케이스 1)', async () => {
    respondWith([
      row({ candidateId: 'a', episodeN: 1, blockType: 'ability-table' }),
      row({ candidateId: 'b', episodeN: 1, blockType: 'clue-board' }),
      row({ candidateId: 'c', episodeN: 5, blockType: 'timeline' }),
    ])
    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(await cards()).toHaveLength(3)
    expect(cardLabels()).toStrictEqual([
      '1화 · 능력 정리 후보',
      '1화 · 단서 정리 후보',
      '5화 · 최근 타임라인 후보',
    ])
  })

  it('서버가 회차 역순으로 내려도 그 순서를 지킨다 — 정렬은 서버가 확정한다 (케이스 1)', async () => {
    respondWith([
      row({ candidateId: 'c', episodeN: 5, blockType: 'timeline' }),
      row({ candidateId: 'a', episodeN: 1, blockType: 'ability-table' }),
    ])
    await renderAppWithSession({ initialPath: TAB_PATH })

    await cards()
    expect(cardLabels()).toStrictEqual([
      '5화 · 최근 타임라인 후보',
      '1화 · 능력 정리 후보',
    ])
  })

  it('소화된 후보는 재조회 응답에서 빠지면 목록에서 사라진다 — 화면이 상태로 거르지 않는다 (케이스 13)', async () => {
    let call = 0
    server.use(
      http.get(LIST_URL, () => {
        call += 1
        const items =
          call === 1
            ? [
                row({ candidateId: 'a', episodeN: 1, blockType: 'timeline' }),
                row({ candidateId: 'b', episodeN: 2, blockType: 'clue-board' }),
              ]
            : [row({ candidateId: 'b', episodeN: 2, blockType: 'clue-board' })]
        return HttpResponse.json({
          items,
          page: 1,
          size: 20,
          totalCount: items.length,
        })
      }),
    )
    const { queryClient } = await renderAppWithSession({
      initialPath: TAB_PATH,
    })
    expect(await cards()).toHaveLength(2)

    await act(async () => {
      await queryClient.resetQueries()
    })

    await waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(1))
    expect(cardLabels()).toStrictEqual(['2화 · 단서 정리 후보'])
  })
})

describe('<AnimeEnrichmentsPage /> 빈 상태와 조회 실패', () => {
  it('좁히기 없이 0건이면 큐가 실제로 비었다고 알린다 (케이스 28)', async () => {
    await renderAppWithSession({ initialPath: EMPTY_TAB_PATH })

    expect(await screen.findByRole('status')).toHaveTextContent(
      '대기 후보가 없습니다',
    )
  })

  it('좁힌 결과만 0건이면 다른 문면으로 적는다 (케이스 28)', async () => {
    await renderAppWithSession({
      initialPath: `${TAB_PATH}?episodeFrom=900&episodeTo=901`,
    })

    expect(await screen.findByRole('status')).toHaveTextContent(
      '조건에 맞는 후보가 없습니다',
    )
  })

  it('조회가 503이면 빈 큐가 아니라 조회 실패로 그리고 재시도 수단을 낸다 (케이스 29)', async () => {
    failWith(503, 'upstream-unavailable')
    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(
      await screen.findByText('잠시 후 다시 시도해 주세요'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '보강 후보 다시 시도' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('대기 후보가 없습니다')).not.toBeInTheDocument()
  })

  it('조회 조건이 거부되면 좁히기를 기본값으로 되돌려 다시 읽고 그 사실을 알린다 (케이스 41)', async () => {
    server.use(
      http.get(LIST_URL, ({ request }) => {
        const search = new URL(request.url).searchParams
        if (search.get('blockType') === null) return undefined
        return HttpResponse.json(
          {
            type: 'invalid-query',
            title: 'invalid-query',
            status: 400,
            detail: 'blockType',
          },
          { status: 400 },
        )
      }),
    )
    const { router } = await renderAppWithSession({
      initialPath: `${TAB_PATH}?blockType=timeline`,
    })

    expect(
      await screen.findByText('조회 조건이 올바르지 않습니다'),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(router.state.location.search).toEqual({
        page: 1,
        blockType: undefined,
      }),
    )
    // 빈 화면·조회 실패로 끝나지 않는다 — 되돌린 조건으로 목록이 다시 선다.
    expect(await cards()).not.toHaveLength(0)
  })

  it('세션 없이 진입하면 가드가 로그인으로 보내고 목록 조회가 나가지 않는다 (케이스 39)', async () => {
    const requests = captureRequests()
    const { router } = await renderApp({ initialPath: TAB_PATH })

    expect(router.state.location.pathname).toBe('/login')
    expect(requests.count()).toBe(0)
    expect(screen.queryByRole('article')).not.toBeInTheDocument()
  })
})

describe('<AnimeEnrichmentsPage /> 좁히기', () => {
  it('드롭다운을 고르면 즉시 재조회하고 주소에 값이 남는다 (케이스 30)', async () => {
    const requests = captureRequests()
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    await cards()
    const before = requests.count()

    await userEvent.selectOptions(
      screen.getByRole('combobox', { name: '블록 종류' }),
      'timeline',
    )
    await waitFor(() =>
      expect(requests.last().get('blockType')).toBe('timeline'),
    )
    expect(requests.count()).toBe(before + 1)
    expect(router.state.location.search).toMatchObject({
      blockType: 'timeline',
    })

    await userEvent.selectOptions(
      screen.getByRole('combobox', { name: '미통과 조건' }),
      'harness',
    )
    await waitFor(() =>
      expect(requests.last().get('failedCondition')).toBe('harness'),
    )
    expect(router.state.location.search).toMatchObject({
      failedCondition: 'harness',
    })
  })

  it('미통과 조건 5종이 각각 계약 슬러그 그대로 나간다 (케이스 31)', async () => {
    const requests = captureRequests()
    await renderAppWithSession({ initialPath: TAB_PATH })
    await cards()

    const slugs = [
      'line-cite',
      'confidence',
      'no-forward-bleed',
      'harness',
      'no-new-entity',
    ]
    for (const slug of slugs) {
      await userEvent.selectOptions(
        screen.getByRole('combobox', { name: '미통과 조건' }),
        slug,
      )
      await waitFor(() =>
        expect(requests.last().get('failedCondition')).toBe(slug),
      )
    }
  })

  it('3쪽에서 좁히기를 바꾸면 1쪽으로 돌아간다 (케이스 34)', async () => {
    const requests = captureRequests()
    const { router } = await renderAppWithSession({
      initialPath: `${TAB_PATH}?page=3`,
    })
    await cards()

    await userEvent.selectOptions(
      screen.getByRole('combobox', { name: '블록 종류' }),
      'clue-board',
    )

    await waitFor(() => expect(requests.last().get('page')).toBe('1'))
    expect(router.state.location.search).toMatchObject({ page: 1 })
  })

  it('좁히기·쪽을 건 주소로 다시 들어가면 같은 조건으로 복원되고, 어휘 밖 값은 그 축만 접힌다 (케이스 35)', async () => {
    const requests = captureRequests()
    await renderAppWithSession({
      initialPath: `${TAB_PATH}?blockType=timeline&failedCondition=harness&page=2`,
    })
    await waitFor(() => expect(requests.count()).toBeGreaterThan(0))

    expect(requests.last().get('blockType')).toBe('timeline')
    expect(requests.last().get('failedCondition')).toBe('harness')
    expect(requests.last().get('page')).toBe('2')

    const bogus = captureRequests()
    const { router } = await renderAppWithSession({
      initialPath: `${TAB_PATH}?failedCondition=bogus&page=abc`,
    })
    await waitFor(() => expect(bogus.count()).toBeGreaterThan(0))

    // 그 축만 기본값으로 접히고 화면은 산다.
    expect(bogus.last().get('failedCondition')).toBeNull()
    expect(bogus.last().get('page')).toBe('1')
    expect(router.state.location.pathname).toBe(TAB_PATH)
    expect(await cards()).not.toHaveLength(0)
  })
})

describe('<AnimeEnrichmentsPage /> 회차 구간', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  async function setUpRange() {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const user = userEvent.setup({
      advanceTimers: (ms) => vi.advanceTimersByTime(ms),
    })
    const requests = captureRequests()
    await renderAppWithSession({ initialPath: TAB_PATH })
    await cards()
    return { user, requests }
  }

  async function passDebounce() {
    await act(async () => {
      await vi.advanceTimersByTimeAsync(EPISODE_RANGE_DEBOUNCE_MS)
    })
  }

  it('연달아 입력해도 400ms 뒤 한 번만 재조회한다 (케이스 32)', async () => {
    const { user, requests } = await setUpRange()
    const before = requests.count()

    await user.type(screen.getByRole('spinbutton', { name: '회차 시작' }), '12')
    expect(requests.count()).toBe(before)

    await passDebounce()

    await waitFor(() => expect(requests.count()).toBe(before + 1))
    expect(requests.last().get('episodeFrom')).toBe('12')
  })

  it('구간이 역순이면 요청을 보내지 않고 입력칸에 사유를 붙인다 (케이스 33)', async () => {
    const { user, requests } = await setUpRange()
    const before = requests.count()

    await user.type(screen.getByRole('spinbutton', { name: '회차 시작' }), '9')
    await user.type(screen.getByRole('spinbutton', { name: '회차 끝' }), '2')
    await passDebounce()

    expect(
      screen.getByText('시작 회차가 끝 회차보다 큽니다'),
    ).toBeInTheDocument()
    // 시작만 친 시점에 한 번 나간 뒤로는 역순인 동안 더 나가지 않는다.
    expect(requests.count()).toBeLessThanOrEqual(before + 1)
    expect(requests.last().get('episodeTo')).toBeNull()
  })
})

describe('<AnimeEnrichmentsPage /> 쪽 나누기', () => {
  it('쪽을 넘기면 이전 목록을 둔 채 갱신을 표시하고 새 쪽으로 바꾼다 (케이스 36)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const first = (await cards())[0]
    const firstLabel = first.getAttribute('aria-label')

    await userEvent.click(screen.getByRole('button', { name: '2페이지' }))

    // 화면이 비지 않는다 — 이전 목록이 남은 채 갱신 표시가 붙는다.
    expect(screen.getAllByRole('article').length).toBeGreaterThan(0)
    await waitFor(() =>
      expect(screen.getByText(/21–40 \/ 121건/)).toBeInTheDocument(),
    )
    expect(
      screen.getAllByRole('article')[0].getAttribute('aria-label'),
    ).not.toBe(firstLabel)
  })

  it('마지막 쪽에서 다음이 막히고 쪽당 건수는 응답 값으로 선다 (케이스 38)', async () => {
    await renderAppWithSession({ initialPath: `${TAB_PATH}?page=7` })
    await cards()

    expect(screen.getByText(/121건 · 쪽당 20건/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '다음 페이지' })).toBeDisabled()
    expect(screen.getByRole('button', { name: '이전 페이지' })).toBeEnabled()
  })

  it('쪽 크기를 요청에 싣지 않는다 — 서버 기본값을 그대로 쓴다', async () => {
    const requests = captureRequests()
    await renderAppWithSession({ initialPath: TAB_PATH })
    await waitFor(() => expect(requests.count()).toBeGreaterThan(0))

    expect(requests.last().get('size')).toBeNull()
  })

  it('쪽 이동은 주소에 남는다 — 좁히기 갱신과 달리 히스토리를 쌓는다', async () => {
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    await cards()

    await userEvent.click(screen.getByRole('button', { name: '3페이지' }))

    await waitFor(() =>
      expect(router.state.location.search).toMatchObject({ page: 3 }),
    )
    expect(
      within(
        screen.getByRole('navigation', { name: '보강 후보 목록 페이지' }),
      ).getByRole('button', { name: '3페이지' }),
    ).toHaveAttribute('aria-current', 'page')
  })
})
