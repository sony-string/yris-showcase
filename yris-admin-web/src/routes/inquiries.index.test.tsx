import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { resetInquiryMocks } from '@/mocks/inquiry-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 문의 목록 — 좁히기·쪽 나누기·빈 상태·상세 진입.
 *
 * 조건의 원천이 주소라, 거의 모든 케이스가 **나간 요청의 쿼리**와 **주소**를 함께 본다. 화면만
 * 보면 「필터는 걸렸는데 조회는 전체였다」가 드러나지 않는다.
 */

const requests: string[] = []

server.events.on('request:start', ({ request }) => {
  if (request.url.includes('/v1/inquiries')) requests.push(request.url)
})

beforeEach(() => {
  requests.length = 0
  resetInquiryMocks()
})

function listRequests() {
  return requests.filter((url) => !/\/v1\/inquiries\/\d/.test(url))
}

function lastListQuery() {
  const url = listRequests().at(-1)
  return url === undefined ? null : new URL(url).searchParams
}

async function renderList(path = '/inquiries') {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', { name: '문의' })
  return rendered
}

function table() {
  return screen.getByRole('table', { name: '문의 목록' })
}

function rows() {
  return within(table()).getAllByRole('row').slice(1)
}

/** 그 제목 행의 신고 맥락 칸 — 열 순서(ID·카테고리·제목·신고 맥락)가 기준이다. */
function reportCell(displayTitle: string) {
  const row = rows().find((candidate) =>
    within(candidate).queryByRole('link', { name: displayTitle }),
  )
  return within(row as HTMLElement).getAllByRole('cell')[3]
}

describe('사이드바', () => {
  it('상세에서도 문의 메뉴만 활성이다', async () => {
    await renderAppWithSession({ initialPath: '/inquiries/1042' })

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    const active = within(sidebar)
      .getAllByRole('link')
      .filter((link) => link.getAttribute('aria-current') === 'page')

    expect(active.map((link) => link.textContent)).toEqual([
      '문의접수 · 신고 처리',
    ])
  })
})

describe('목록 조회', () => {
  it('첫 진입은 1쪽 10건을 받아 여덟 칸으로 그린다', async () => {
    await renderList()

    await waitFor(() => expect(rows()).toHaveLength(10))
    expect(lastListQuery()?.get('page')).toBe('1')
    expect(lastListQuery()?.get('size')).toBe('10')
    expect(within(table()).getAllByRole('columnheader')).toHaveLength(8)
    expect(screen.getByText('전체 23건')).toBeInTheDocument()
    expect(screen.getByText('1–10 / 전체 23건')).toBeInTheDocument()
  })

  it('신고 맥락 칸은 신고 행에만 값이 있다', async () => {
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(10))

    // 칸을 열 번호로 집는다 — 담당자 칸도 「—」를 그리므로 화면 전체에서 세면 증거가 되지 않는다.
    expect(reportCell('5화 이후 사건이 타임라인에 보여요')).toHaveTextContent(
      '진격의 거인 · S1 E5 · 최근 타임라인 · 스포일러',
    )
    expect(reportCell('광고 제휴 제안')).toHaveTextContent('—')
  })

  it('제목을 누르면 상세로 가고, 행 자체에는 클릭 처리가 없다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await waitFor(() => expect(rows()).toHaveLength(10))

    const firstRow = rows()[0]
    await user.click(firstRow)
    expect(router.state.location.pathname).toBe('/inquiries')

    await user.click(
      within(firstRow).getByRole('link', {
        name: '5화 이후 사건이 타임라인에 보여요',
      }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/inquiries/1042'),
    )
  })
})

describe('좁히기', () => {
  it('카테고리와 상태를 고르면 주소와 조회에 함께 실린다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await waitFor(() => expect(rows()).toHaveLength(10))

    await user.selectOptions(
      screen.getByLabelText('카테고리'),
      'guide-error-report',
    )
    await user.selectOptions(screen.getByLabelText('상태'), 'received')

    await waitFor(() => {
      expect(lastListQuery()?.get('status')).toBe('received')
    })
    expect(lastListQuery()?.get('category')).toBe('guide-error-report')
    expect(lastListQuery()?.get('page')).toBe('1')
    expect(router.state.location.search).toEqual({
      category: 'guide-error-report',
      status: 'received',
      page: 1,
    })
  })

  // 숨긴 카테고리로도 이미 접수된 문의를 걸러 봐야 한다 — 선택지에서 지우지 않는다.
  it('숨긴 카테고리는 그 사실을 달고 선택지에 남는다', async () => {
    await renderList()

    expect(
      await within(screen.getByLabelText('카테고리')).findByRole('option', {
        name: '베타 피드백 (숨김)',
      }),
    ).toBeInTheDocument()
  })

  it('3쪽에서 조건을 바꾸면 1쪽으로 돌아간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList('/inquiries?page=3')
    await waitFor(() => expect(rows().length).toBeGreaterThan(0))

    await user.selectOptions(screen.getByLabelText('상태'), 'received')

    await waitFor(() => expect(router.state.location.search.page).toBe(1))
    expect(lastListQuery()?.get('page')).toBe('1')
  })

  it('제출자 uid 를 넣고 Enter 를 누르면 그 회원의 문의만 남는다', async () => {
    const user = userEvent.setup()
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(10))

    await user.type(
      screen.getByLabelText('제출자 uid'),
      '3f1d2c4e-8a90-4b71-9c22-5d6e7f801234{Enter}',
    )

    await waitFor(() => expect(rows()).toHaveLength(3))
    expect(lastListQuery()?.get('submitterUid')).toBe(
      '3f1d2c4e-8a90-4b71-9c22-5d6e7f801234',
    )
  })

  // 형식 판정을 화면이 먼저 하는 이유는 그 400 이 필터를 통째로 푸는 배너로 이어지기 때문이다.
  it('uid 형식이 아니면 요청하지 않고 입력란 아래에 안내를 보인다', async () => {
    const user = userEvent.setup()
    await renderList()
    await waitFor(() => expect(rows()).toHaveLength(10))
    const before = listRequests().length

    await user.type(screen.getByLabelText('제출자 uid'), 'abc{Enter}')

    expect(
      await screen.findByText(
        'uid 형식이 아닙니다 — 계정 uid(UUID)를 그대로 붙여 넣으세요.',
      ),
    ).toBeInTheDocument()
    expect(listRequests()).toHaveLength(before)
  })

  it('서버가 조건을 거절하면 필터를 풀어 다시 받고 그 사실을 알린다', async () => {
    server.use(
      http.get('*/v1/inquiries', ({ request }) => {
        const url = new URL(request.url)
        if (url.searchParams.get('category') === null) {
          return HttpResponse.json({
            items: [],
            page: 1,
            size: 10,
            totalCount: 0,
          })
        }
        return HttpResponse.json(
          {
            type: 'invalid-query',
            title: 'invalid-query',
            status: 400,
            detail: 'mock',
          },
          { status: 400 },
        )
      }),
    )
    const { router } = await renderList('/inquiries?category=bug-report')

    expect(
      await screen.findByText('필터 값을 적용할 수 없어 전체로 되돌렸습니다.'),
    ).toBeInTheDocument()
    expect(router.state.location.search).toEqual({ page: 1 })
  })

  it('주소의 값이 어휘 밖이면 조용히 버린다', async () => {
    const { router } = await renderList('/inquiries?status=done&page=0')

    await waitFor(() => expect(rows()).toHaveLength(10))
    expect(router.state.location.search.status).toBeUndefined()
    expect(lastListQuery()?.get('status')).toBeNull()
    expect(lastListQuery()?.get('page')).toBe('1')
  })
})

describe('쪽 나누기', () => {
  it('2쪽으로 옮기면 그 쪽을 받고, 응답이 오기 전까지 이전 행이 남는다', async () => {
    let release: (() => void) | undefined
    server.use(
      http.get('*/v1/inquiries', async ({ request }) => {
        if (new URL(request.url).searchParams.get('page') !== '2')
          return undefined
        // 두 번째 쪽 응답을 붙잡아 전환 구간을 관측 가능하게 만든다.
        await new Promise<void>((resolve) => {
          release = resolve
        })
        return undefined
      }),
    )
    const user = userEvent.setup()
    const { router } = await renderList()
    await waitFor(() => expect(rows()).toHaveLength(10))
    const firstPageTitle = '5화 이후 사건이 타임라인에 보여요'

    await user.click(screen.getByRole('button', { name: '2페이지' }))

    // 표가 비었다 차면 눈이 자리를 잃는다 — 이전 쪽 행이 그대로 서 있어야 한다.
    await waitFor(() => expect(release).toBeDefined())
    expect(rows()).toHaveLength(10)
    expect(
      screen.getByRole('link', { name: firstPageTitle }),
    ).toBeInTheDocument()

    release?.()
    await waitFor(() => expect(lastListQuery()?.get('page')).toBe('2'))
    expect(router.state.location.search.page).toBe(2)
    expect(await screen.findByText('11–20 / 전체 23건')).toBeInTheDocument()
  })

  // 다른 어드민이 처리해 건수가 줄면 보고 있던 쪽이 범위 밖이 된다 — 빈 화면 대신 마지막 쪽이다.
  it('전체 건수가 줄어 지금 쪽이 범위 밖이면 마지막 쪽으로 옮긴다', async () => {
    server.use(
      http.get('*/v1/inquiries', () =>
        HttpResponse.json({ items: [], page: 3, size: 10, totalCount: 20 }),
      ),
    )
    const { router } = await renderList('/inquiries?page=3')

    await waitFor(() => expect(router.state.location.search.page).toBe(2))
  })
})

describe('빈 목록', () => {
  it('조건이 없으면 접수 자체가 없다고 말한다', async () => {
    server.use(
      http.get('*/v1/inquiries', () =>
        HttpResponse.json({ items: [], page: 1, size: 10, totalCount: 0 }),
      ),
    )
    await renderList()

    expect(
      await screen.findByText('접수된 문의가 없습니다'),
    ).toBeInTheDocument()
  })

  it('조건이 있으면 조건에 맞는 것이 없다고 말한다', async () => {
    server.use(
      http.get('*/v1/inquiries', () =>
        HttpResponse.json({ items: [], page: 1, size: 10, totalCount: 0 }),
      ),
    )
    await renderList('/inquiries?status=no-reply-needed')

    expect(
      await screen.findByText('조건에 맞는 문의가 없습니다'),
    ).toBeInTheDocument()
  })
})
