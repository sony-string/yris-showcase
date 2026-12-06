import { beforeEach, describe, expect, it } from 'vitest'
import { delay } from 'msw'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  addTvingSceneMock,
  attachTvingSceneMock,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 같이보기 작품 목록 (SPEC-FDH-230-web §4 케이스 4~8·10~16·159).
 *
 * 조건의 원천이 주소라 거의 모든 케이스가 **나간 요청의 쿼리**와 **주소**를 함께 본다.
 */

const requests: string[] = []
const writes: { url: string; body: unknown }[] = []

server.events.on('request:start', async ({ request }) => {
  if (request.url.includes('/v1/cowatch-titles')) requests.push(request.url)
  if (request.method === 'PUT' && request.url.includes('/auto-refresh')) {
    writes.push({
      url: request.url,
      body: await request
        .clone()
        .json()
        .catch(() => undefined),
    })
  }
})

beforeEach(() => {
  requests.length = 0
  writes.length = 0
  resetCowatchTitleMocks()
})

/** 목록 쪽 조회 — 「정기 갱신 {n}」을 세는 정기 갱신 대상 조회(`autoRefresh=true`)는 뺀다. */
function listRequests() {
  return requests
    .map((url) => new URL(url))
    .filter(
      (url) =>
        url.pathname.endsWith('/v1/cowatch-titles') &&
        !url.searchParams.has('autoRefresh'),
    )
}

function lastListQuery() {
  return listRequests().at(-1)?.searchParams ?? null
}

async function renderList(path = '/cowatch/titles') {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', { level: 1, name: '같이보기 작품' })
  return rendered
}

function rows() {
  return within(screen.getByRole('table', { name: '같이보기 작품 목록' }))
    .getAllByRole('row')
    .slice(1)
}

function rowOf(name: string) {
  const row = rows().find((candidate) => within(candidate).queryByText(name))
  if (!row) throw new Error(`행이 없다: ${name}`)
  return row
}

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock' },
    { status },
  )
}

describe('목록 조회', () => {
  it('케이스 4 — 첫 진입은 1쪽 20개를 받아 서버 순서대로 그리고 전체 작품 수를 보인다', async () => {
    await renderList()

    await waitFor(() => expect(rows()).toHaveLength(6))
    expect(lastListQuery()?.get('page')).toBe('1')
    expect(lastListQuery()?.get('size')).toBe('20')
    expect(
      rows().map((row) => within(row).getAllByRole('cell')[0].textContent),
    ).toStrictEqual([
      '약사의 혼잣말',
      '전생 귀족, 감정 스킬로 성공하다',
      '리틀 위치 아카데미아',
      '코타로는 1인 가구',
      '장송의 프리렌',
      // 영화 작품은 이름 옆에 「영화」 칩이 붙는다(SD-32).
      '벼랑 위의 포뇨영화',
    ])
    // 한 쪽에 다 보이므로 건수 줄은 회차 합까지 세고, 머리 칩은 공개 작품 수다(시안 230.0).
    // 끝에 정기 갱신 대상 수가 붙는다(목은 프리렌·약사의 혼잣말을 켰다).
    expect(
      await screen.findByText(
        /^최근 추가 순 · 6작품 · 회차 \d+건 · 정기 갱신 2$/,
      ),
    ).toBeInTheDocument()
    expect(screen.getByText('지원 1작품')).toBeInTheDocument()
  })

  it('케이스 5 — 프리렌 행은 넷플릭스 36/38 누락 · TVING 없음 · 38 / 38 · 38 / 38 · 누락 있음 · 공개 중 · 상대 시각(N일 전)이다', async () => {
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(6))

    const cells = within(rowOf('장송의 프리렌')).getAllByRole('cell')
    // 「넷플릭스 작품」·「회차 링크」 두 칸이 OTT마다 칩인 「OTT 링크」 한 칸이 됐다(SPEC-FDH-409-admin W12).
    const chips = within(cells[1])
    expect(chips.getByText('넷플릭스 36/38')).toBeInTheDocument()
    expect(chips.getByText('누락')).toHaveClass('text-orange-vivid')
    expect(chips.getByText('TVING 없음')).toBeInTheDocument()
    expect(cells.map((cell) => cell.textContent).slice(2, 6)).toStrictEqual([
      '38 / 38',
      '38 / 38',
      '누락 있음',
      '공개 중',
    ])
    // 시안 230.0 — 「3일 전」 꼴(30일이 넘으면 MM-DD HH:mm). 정확한 시각은 title 에 있다.
    // 「공개」 다음은 「정기 갱신」 토글이다(시안 230.7A).
    expect(within(cells[6]).getByRole('switch')).toHaveAttribute(
      'aria-checked',
      'true',
    )
    expect(cells[7].textContent).toMatch(
      /^(방금|\d+분 전|\d+시간 전|\d+일 전|\d{2}-\d{2} \d{2}:\d{2})$/,
    )
    expect(
      within(cells[7]).getByTitle(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}$/),
    ).toBeInTheDocument()
  })

  it('케이스 6 — 연결이 없으면 미연결이고, 넷플릭스를 다 끼운 작품은 누락 칩이 없다', async () => {
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(6))

    const row = within(rowOf('전생 귀족, 감정 스킬로 성공하다'))
    expect(row.getByText('미연결')).toBeInTheDocument()
    // 찾은 방법(「직접 입력」) 칸은 OTT 링크 칩으로 바뀌었다(SPEC-FDH-409-admin §3.11).
    expect(row.getByText('넷플릭스 24/24')).toBeInTheDocument()
    expect(row.queryByText('누락')).toBeNull()
  })

  it('케이스 7 — 수집 실패 행은 상태와 OTT별 실패 칩·사유·시각을 보인다', async () => {
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(6))

    const row = within(rowOf('리틀 위치 아카데미아'))
    expect(row.getByText('수집 실패')).toBeInTheDocument()
    // 넷플릭스 실패는 넷플릭스 상태 행에 따로 남고(SD-14) 칩·사유·시각을 OTT별로 보인다(W12).
    expect(row.getByText('넷플릭스 실패')).toBeInTheDocument()
    expect(
      row.getByText(/^넷플릭스 실패 · .+ · 페이지 구조 변경$/),
    ).toBeInTheDocument()
  })

  it('케이스 8 — 누락 행은 이어서 하기, 그 밖은 관리이고 둘 다 ① 단계로 가며 행 클릭은 없다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await waitFor(() => expect(rows()).toHaveLength(6))

    const continueLink = within(rowOf('장송의 프리렌')).getByRole('link', {
      name: '장송의 프리렌 이어서 하기',
    })
    expect(continueLink).toHaveTextContent('이어서 하기')
    expect(continueLink).toHaveAttribute('href', '/cowatch/titles/12?step=1')
    const manageLink = within(rowOf('코타로는 1인 가구')).getByRole('link', {
      name: '코타로는 1인 가구 관리',
    })
    expect(manageLink).toHaveAttribute('href', '/cowatch/titles/13?step=1')

    await user.click(rowOf('장송의 프리렌'))
    expect(router.state.location.pathname).toBe('/cowatch/titles')
  })
})

describe('좁히기', () => {
  it('케이스 10 — 검색어는 400ms 멈춘 뒤 한 번 조회하고 주소를 교체하며 입력 중에는 요청하지 않는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await waitFor(() => expect(rows()).toHaveLength(6))
    const historyLength = router.history.length

    await user.type(screen.getByLabelText('TMDB 작품명 검색'), '프리렌')
    expect(
      listRequests().filter((url) => url.searchParams.has('query')),
    ).toHaveLength(0)

    await waitFor(() => expect(lastListQuery()?.get('query')).toBe('프리렌'))
    expect(lastListQuery()?.get('page')).toBe('1')
    expect(
      listRequests().filter((url) => url.searchParams.has('query')),
    ).toHaveLength(1)
    // 검색 상태는 빈 조건을 `undefined` 키로 들고 있다 — 값만 본다(문의 목록 선례).
    expect(router.state.location.search).toEqual({ query: '프리렌', page: 1 })
    // 교체 이동이라 기록이 늘지 않는다.
    expect(router.history.length).toBe(historyLength)
    await waitFor(() => expect(rows()).toHaveLength(1))
  })

  it('케이스 11 — 상태를 고르면 그 상태로 1쪽을 받는다', async () => {
    const user = userEvent.setup()
    await renderList('/cowatch/titles?page=2')

    await user.selectOptions(screen.getByLabelText('상태'), 'FAILED')

    await waitFor(() => expect(lastListQuery()?.get('status')).toBe('FAILED'))
    expect(lastListQuery()?.get('page')).toBe('1')
    await waitFor(() => expect(rows()).toHaveLength(1))
  })

  it('케이스 15 — 주소의 값이 틀리면 버리고 전체 1쪽을 받는다', async () => {
    const { router } = await renderList('/cowatch/titles?status=DONE&page=0')

    await waitFor(() => expect(rows()).toHaveLength(6))
    expect(lastListQuery()?.get('status')).toBeNull()
    expect(lastListQuery()?.get('page')).toBe('1')
    expect(router.state.location.search).toEqual({ page: 1 })
  })

  it('케이스 14 — 조건이 400 invalid-query면 조건을 풀고 다시 받아 배너를 한 번 보인다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles', ({ request }) =>
        new URL(request.url).searchParams.has('status')
          ? problem(400, 'invalid-query')
          : undefined,
      ),
    )
    const { router } = await renderList('/cowatch/titles?status=OK')

    expect(
      await screen.findByText('조건을 적용할 수 없어 전체로 되돌렸다'),
    ).toBeInTheDocument()
    await waitFor(() => expect(rows()).toHaveLength(6))
    expect(router.state.location.search).toEqual({ page: 1 })
    expect(lastListQuery()?.get('status')).toBeNull()
  })
})

describe('빈 상태와 실패', () => {
  it('케이스 12 — 조건이 없으면 작품 추가로 시작하라고, 있으면 조건에 맞는 작품이 없다고 한다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles', () =>
        HttpResponse.json({ items: [], page: 1, size: 20, totalCount: 0 }),
      ),
    )
    await renderList()
    expect(
      await screen.findByText('같이보기 작품이 없다. 「작품 추가」로 시작한다'),
    ).toBeInTheDocument()
  })

  it('케이스 12 — 조건이 있는 0건', async () => {
    server.use(
      http.get('*/v1/cowatch-titles', () =>
        HttpResponse.json({ items: [], page: 1, size: 20, totalCount: 0 }),
      ),
    )
    await renderList('/cowatch/titles?query=없는작품')
    expect(
      await screen.findByText('조건에 맞는 작품이 없다'),
    ).toBeInTheDocument()
  })

  it('케이스 13 — 500이면 h1·조건 줄을 남기고 불러오지 못했다와 다시 시도를 보인다', async () => {
    server.use(
      http.get(
        '*/v1/cowatch-titles',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderList()

    expect(await screen.findByText('불러오지 못했다')).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '같이보기 작품 목록 다시 시도' }),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('TMDB 작품명 검색')).toBeInTheDocument()
    expect(screen.getByLabelText('상태')).toBeInTheDocument()
  })

  it('케이스 13 — 503 upstream-unavailable이면 DB 문구와 다시 시도를 보인다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    await renderList()

    expect(
      await screen.findByText('DB에 연결하지 못했다. 잠시 뒤 다시 한다'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '같이보기 작품 목록 다시 시도' }),
    ).toBeInTheDocument()
  })

  it('케이스 16 — 줄어든 전체 건수로 지금 쪽이 범위 밖이면 마지막 쪽으로 기록 없이 옮긴다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles', ({ request }) => {
        const page = Number(new URL(request.url).searchParams.get('page'))
        return HttpResponse.json({
          items: [],
          page,
          size: 20,
          totalCount: 30,
        })
      }),
    )
    const { router } = await renderList('/cowatch/titles?page=3')

    await waitFor(() => expect(router.state.location.search.page).toBe(2))
    expect(lastListQuery()?.get('page')).toBe('2')
    expect(router.history.canGoBack()).toBe(false)
  })
})

describe('정기 갱신 토글 (SD-40)', () => {
  function toggleOf(name: string) {
    return within(rowOf(name)).getByRole('switch', {
      name: `${name} 정기 갱신`,
    })
  }

  it('케이스 159 — 프리렌 토글을 끄면 {autoRefresh: false}를 보내고 응답으로 꺼지며 정기 갱신 수가 1이 된다', async () => {
    const user = userEvent.setup()
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(6))
    expect(await screen.findByText(/ · 정기 갱신 2$/)).toBeInTheDocument()
    expect(toggleOf('장송의 프리렌')).toHaveAttribute('aria-checked', 'true')
    expect(toggleOf('코타로는 1인 가구')).toHaveAttribute(
      'aria-checked',
      'false',
    )

    await user.click(toggleOf('장송의 프리렌'))

    await waitFor(() =>
      expect(toggleOf('장송의 프리렌')).toHaveAttribute(
        'aria-checked',
        'false',
      ),
    )
    expect(writes).toHaveLength(1)
    expect(new URL(writes[0].url).pathname).toBe(
      '/v1/cowatch-titles/12/auto-refresh',
    )
    expect(writes[0].body).toStrictEqual({ autoRefresh: false })
    expect(await screen.findByText(/ · 정기 갱신 1$/)).toBeInTheDocument()
  })

  it('케이스 159 — 응답을 기다리는 동안 그 토글만 꺼진다', async () => {
    let release: () => void = () => {}
    const held = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.put('*/v1/cowatch-titles/:id/auto-refresh', async () => {
        await held
        return undefined
      }),
    )
    const user = userEvent.setup()
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(6))

    await user.click(toggleOf('코타로는 1인 가구'))

    await waitFor(() => expect(toggleOf('코타로는 1인 가구')).toBeDisabled())
    expect(toggleOf('장송의 프리렌')).toBeEnabled()
    release()
    await waitFor(() =>
      expect(toggleOf('코타로는 1인 가구')).toHaveAttribute(
        'aria-checked',
        'true',
      ),
    )
    expect(toggleOf('코타로는 1인 가구')).toBeEnabled()
  })

  it('케이스 159 — 503이면 원래 값 그대로 DB 문구를 보인다', async () => {
    server.use(
      http.put('*/v1/cowatch-titles/:id/auto-refresh', async () => {
        await delay(10)
        return problem(503, 'upstream-unavailable')
      }),
    )
    const user = userEvent.setup()
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(6))

    await user.click(toggleOf('장송의 프리렌'))

    expect(
      await within(rowOf('장송의 프리렌')).findByText(
        'DB에 연결하지 못했다. 잠시 뒤 다시 한다',
      ),
    ).toBeInTheDocument()
    expect(toggleOf('장송의 프리렌')).toHaveAttribute('aria-checked', 'true')
    expect(toggleOf('장송의 프리렌')).toBeEnabled()
  })
})

describe('OTT별 링크 칩 (SPEC-FDH-409-admin W12)', () => {
  const JUJUTSU = '주술회전'

  beforeEach(() => {
    addTvingSceneMock()
    attachTvingSceneMock()
  })

  function chipsOf(name: string) {
    return within(within(rowOf(name)).getAllByRole('cell')[1])
  }

  it('W12 — 넷플릭스 24·TVING 47이면 「넷플릭스 24/47」 누락·「TVING 47/47」이다', async () => {
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(7))

    const chips = chipsOf(JUJUTSU)
    const [netflix, tving] = chips.getAllByRole('listitem')
    expect(netflix).toHaveTextContent(/^넷플릭스 24\/47누락$/)
    expect(tving).toHaveTextContent(/^TVING 47\/47$/)
    // 붙은 OTT의 누락이 있으니 작품은 누락 있음이다(SD-14).
    expect(within(rowOf(JUJUTSU)).getByText('누락 있음')).toBeInTheDocument()
  })

  it('W12 — TVING만 붙으면 「넷플릭스 없음」이고 안 붙은 OTT는 누락으로 세지 않는다', async () => {
    patchCowatchTitleMock(17, (title) => {
      title.netflixTitles = []
      for (const episode of title.episodes) {
        episode.netflixVideoId = null
        episode.netflixTitleId = null
        episode.linkSource = null
      }
    })
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(7))

    const chips = chipsOf(JUJUTSU)
    expect(chips.getByText('넷플릭스 없음')).toBeInTheDocument()
    expect(chips.getByText('TVING 47/47')).toBeInTheDocument()
    expect(chips.queryByText('누락')).toBeNull()
    expect(within(rowOf(JUJUTSU)).getByText('정상')).toBeInTheDocument()
  })

  it('W12 — TVING 실패면 「TVING 실패」 칩과 마지막 수집 칸에 TVING 사유·시각을 따로 남긴다', async () => {
    patchCowatchTitleMock(17, (title) => {
      title.ottErrors.TVING = {
        code: 'tving-unavailable',
        message: 'reported by admin extension: tving-unavailable',
        at: '2026-11-03T05:20:00Z',
      }
    })
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(7))

    expect(chipsOf(JUJUTSU).getByText('TVING 실패')).toBeInTheDocument()
    const row = within(rowOf(JUJUTSU))
    expect(row.getByText('수집 실패')).toBeInTheDocument()
    // 짧은 사유는 넷플릭스와 같은 꼴이다(SD-31).
    expect(
      row.getByText(/^TVING 실패 · .+ · TVING 연결 실패$/),
    ).toBeInTheDocument()
  })
})
