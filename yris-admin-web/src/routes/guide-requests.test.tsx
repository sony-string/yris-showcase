import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 가이드 요청 목록 — 조회·좁히기·바로가기·빈 상태·오류.
 *
 * 조건의 원천이 주소라 좁히기 케이스는 **나간 요청의 쿼리**와 **주소**를 함께 본다.
 */

const requests: string[] = []

server.events.on('request:start', ({ request }) => {
  if (request.url.includes('/v1/guide-requests')) requests.push(request.url)
})

beforeEach(() => {
  requests.length = 0
})

function lastQuery() {
  const url = requests.at(-1)
  return url === undefined ? null : new URL(url).searchParams
}

async function renderList(path = '/guide-requests') {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', { level: 1, name: '가이드 요청' })
  return rendered
}

function rows() {
  const table = screen.getByRole('table', { name: '가이드 요청 목록' })
  return within(table).getAllByRole('row').slice(1)
}

describe('/guide-requests', () => {
  it('기본 조건은 준비 중·요청 많은 순이고 서버 순서대로 순위를 매겨 그린다', async () => {
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(8))

    expect(lastQuery()?.get('status')).toBe('preparing')
    expect(lastQuery()?.get('sort')).toBe('count')
    expect(screen.getByText('작품 8개 · 요청 157건')).toBeInTheDocument()

    const first = within(rows()[0]).getAllByRole('cell')
    expect(first.map((cell) => cell.textContent).slice(0, 7)).toStrictEqual([
      '1',
      '【최애의 아이】anime #21',
      '준비 중',
      '42',
      '17',
      '25',
      // 02:42Z 는 한국 시간 11:42 다.
      '10-16 11:42',
    ])
    expect(rows()[1]).toHaveTextContent('황천의 츠가이')
    expect(
      screen.getByText(/회원 수 = 계정당 1건\(믿을 수 있는 수\)/),
    ).toBeInTheDocument()
  })

  it('제목이 없는 작품은 anime #id 로 부른다', async () => {
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(8))

    const untitled = rows().find((row) => within(row).queryByText('anime #28'))
    expect(untitled).toBeDefined()
  })

  it('상태와 정렬을 고르면 주소와 조회에 함께 실린다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await waitFor(() => expect(rows()).toHaveLength(8))

    await user.selectOptions(screen.getByLabelText('상태'), 'all')
    await user.selectOptions(screen.getByLabelText('정렬'), 'recent')

    await waitFor(() => expect(lastQuery()?.get('sort')).toBe('recent'))
    expect(lastQuery()?.get('status')).toBe('all')
    // 라우터의 검색 객체는 평범한 객체가 아니라 엄격 비교가 원형 차이로 깨진다.
    expect(router.state.location.search).toEqual({
      status: 'all',
      sort: 'recent',
    })
    await waitFor(() => expect(rows()).toHaveLength(10))
    expect(within(rows()[0]).getAllByRole('cell')[0]).toHaveTextContent('1')
    expect(rows()[0]).toHaveTextContent('anime #28')
    expect(screen.getAllByText('가이드 공개')).toHaveLength(2)
  })

  it('주소의 조건으로 바로 진입하면 그 조건으로 조회한다', async () => {
    await renderList('/guide-requests?status=all&sort=recent')
    await waitFor(() => expect(rows()).toHaveLength(10))

    expect(screen.getByLabelText('상태')).toHaveValue('all')
    expect(screen.getByLabelText('정렬')).toHaveValue('recent')
  })

  it('바로가기는 작품 설정 편집과 그 작품의 가이드 생성 화면을 가리킨다', async () => {
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(8))

    expect(
      screen.getByRole('link', { name: '【최애의 아이】 작품 관리' }),
    ).toHaveAttribute('href', '/anime/manage/21')
    expect(
      screen.getByRole('link', { name: '【최애의 아이】 가이드 생성' }),
    ).toHaveAttribute('href', '/anime/generate?animeId=21')
  })

  it('요청이 없으면 빈 상태 안내를 보여 준다', async () => {
    server.use(
      http.get('*/v1/guide-requests', () => HttpResponse.json({ items: [] })),
    )
    await renderList()

    const empty = await screen.findByRole('status')
    expect(empty).toHaveTextContent('아직 들어온 가이드 요청이 없습니다')
    expect(empty).toHaveTextContent(
      '사용자 웹의 가이드 준비 중 작품 카드에서 「가이드 요청」을 누르면 여기에 모입니다.',
    )
    expect(screen.getByText('작품 0개 · 요청 0건')).toBeInTheDocument()
  })

  it('조회가 실패하면 오류와 다시 시도를 보여 주고 다시 시도하면 목록이 선다', async () => {
    const user = userEvent.setup()
    server.use(
      http.get(
        '*/v1/guide-requests',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderList()

    const retry = await screen.findByRole('button', {
      name: '가이드 요청 목록 다시 시도',
    })
    expect(screen.getByText('불러오지 못했습니다')).toBeInTheDocument()

    // 서버가 회복된 뒤 다시 시도한다 — 덮어쓴 실패 응답을 걷어 공용 목으로 되돌린다.
    server.resetHandlers()
    await user.click(retry)
    await waitFor(() => expect(rows()).toHaveLength(8))
  })

  it('사이드바에서 가이드 요청 메뉴만 활성이다', async () => {
    await renderList()

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    const active = within(sidebar)
      .getAllByRole('link')
      .filter((link) => link.getAttribute('aria-current') === 'page')
    expect(active.map((link) => link.textContent)).toStrictEqual([
      '가이드 요청준비 중 작품 수요',
    ])
  })
})
