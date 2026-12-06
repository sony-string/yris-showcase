import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  CHATBOT_MOCK_MEMBER_A,
  chatbotMockTurn,
  resetChatbotMocks,
} from '@/mocks/chatbot-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 챗봇 기록 목록 화면 (SPEC-FDH-356-admin-web 케이스 1~6 · 8~13 · 16·17·19).
 *
 * 목은 처음 요청을 받은 분을 기준으로 턴을 만든다 — 테스트마다 시계를 고정하고 목을 그 시계에서
 * 다시 세운다. 고정은 `Date`만 한다(디바운스·복사 알림 타이머는 실제로 흐른다).
 */

/** 2026-10-26 22:00:37 KST — SPEC 케이스 1의 지금. */
const NOW = new Date('2026-10-26T22:00:37+09:00')
const DEFAULT_SEARCH = {
  range: '7d',
  from: '2026-10-19T22:01+09:00',
  to: '2026-10-26T22:01+09:00',
}
const DEFAULT_QUERY = new URLSearchParams(DEFAULT_SEARCH).toString()
/**
 * 첫 렌더는 라우트 청크(`autoCodeSplitting`)를 받은 뒤라, 전체 묶음이 함께 돌 때 기본 1초를 넘기기도
 * 한다 — 화면이 서는 단언만 넉넉히 기다린다.
 */
const FIRST_RENDER = { timeout: 5000 }

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  resetChatbotMocks()
})

afterEach(() => {
  vi.useRealTimers()
})

/** 경로에 맞는 요청 주소를 모은다 — 기록만 하고 목 응답으로 흘려보낸다. */
function recordRequests(path: string) {
  const urls: URL[] = []
  server.use(
    http.get(`*${path}`, ({ request }) => {
      urls.push(new URL(request.url))
    }),
  )
  return urls
}

function turnTable() {
  return screen.getByRole('table', { name: '턴 목록' })
}

/** 표의 데이터 행(머리 행·펼친 자세히 보기 행 제외). */
function turnRows() {
  return within(turnTable())
    .getAllByRole('row')
    .filter((row) => /^#\d+$/.test(row.getAttribute('aria-label') ?? ''))
}

async function renderList(query = DEFAULT_QUERY) {
  const app = await renderAppWithSession({ initialPath: `/chatbot?${query}` })
  await screen.findByRole('table', { name: '턴 목록' }, FIRST_RENDER)
  await waitFor(
    () => expect(turnRows().length).toBeGreaterThan(0),
    FIRST_RENDER,
  )
  return app
}

describe('첫 진입과 더 보기', () => {
  // SPEC 케이스 1.
  it('range 없이 들어오면 7일로 바꿔 쓰고 50행·요약을 보인다 — 뒤로 가기 한 번이면 이전 화면이다', async () => {
    const { router } = await renderAppWithSession({ initialPath: '/anime' })

    await userEvent.click(
      within(
        screen.getByRole('navigation', { name: '어드민 전역 메뉴' }),
      ).getByRole('link', { name: '챗봇 기록' }),
    )

    await waitFor(
      () => expect(router.state.location.search).toEqual(DEFAULT_SEARCH),
      FIRST_RENDER,
    )
    expect(router.state.location.pathname).toBe('/chatbot')
    await waitFor(() => expect(turnRows()).toHaveLength(50), FIRST_RENDER)
    expect(
      screen.getByRole('button', {
        name: /기간 7일 · 10-19 22:01 ~ 10-26 22:00/,
      }),
    ).toBeInTheDocument()

    act(() => router.history.back())
    await waitFor(() => expect(router.state.location.pathname).toBe('/anime'))
  })

  // SPEC 케이스 2.
  it('더 보기를 누를 때마다 50개씩 붙이고, 마지막 묶음 뒤에는 단추가 없다', async () => {
    await renderList()
    expect(turnRows()).toHaveLength(50)

    await userEvent.click(screen.getByRole('button', { name: '더 보기' }))
    await waitFor(() => expect(turnRows()).toHaveLength(100))

    await userEvent.click(screen.getByRole('button', { name: '더 보기' }))
    await waitFor(() => expect(turnRows()).toHaveLength(120))
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  // SPEC 케이스 17.
  it('더 보기가 실패하면 받아 둔 50행을 두고 표 아래에 실패와 다시 시도를 보인다', async () => {
    await renderList()
    server.use(
      http.get('*/v1/chatbot/turns', ({ request }) =>
        new URL(request.url).searchParams.has('cursor')
          ? HttpResponse.json({ status: 500 }, { status: 500 })
          : undefined,
      ),
    )

    await userEvent.click(screen.getByRole('button', { name: '더 보기' }))

    expect(await screen.findByText('불러오지 못했습니다')).toBeInTheDocument()
    expect(turnRows()).toHaveLength(50)
    expect(
      screen.getByRole('button', { name: '턴 목록 더 보기 다시 시도' }),
    ).toBeInTheDocument()
  })

  // SPEC 케이스 16.
  it('503이면 챗봇 DB 문구와 다시 시도를 보이고, 다시 시도가 성공하면 목록이다', async () => {
    server.use(
      http.get(
        '*/v1/chatbot/turns',
        () =>
          HttpResponse.json(
            { type: 'chatbot-unavailable', title: 'x', status: 503 },
            { status: 503 },
          ),
        { once: true },
      ),
    )
    await renderAppWithSession({ initialPath: `/chatbot?${DEFAULT_QUERY}` })

    expect(
      await screen.findByText('챗봇 기록을 지금 불러올 수 없어요'),
    ).toBeInTheDocument()
    await userEvent.click(
      screen.getByRole('button', { name: '턴 목록 다시 시도' }),
    )

    await waitFor(() => expect(turnRows()).toHaveLength(50))
  })

  // SPEC 케이스 19.
  it('손상된 주소는 틀린 칸을 버리고 7일로 바꿔 쓴다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: '/chatbot?tab=x&animeId=-3&result=foo&range=custom&from=bad',
    })

    expect(router.state.location.search).toEqual(DEFAULT_SEARCH)
    expect(
      await screen.findByRole('tab', { name: '턴', selected: true }),
    ).toBeInTheDocument()
  })
})

describe('필터', () => {
  // SPEC 케이스 3.
  it('작품 칸에서 후보를 고르면 주소·요청에 작품 번호가 실리고, 새로 고침 뒤에도 이름이 보인다', async () => {
    const urls = recordRequests('/v1/chatbot/turns')
    const { router } = await renderList()

    await userEvent.type(screen.getByRole('combobox', { name: '작품' }), '리제')
    const options = await screen.findByRole('listbox', {}, { timeout: 2000 })
    expect(within(options).getAllByRole('option')[0]).toHaveTextContent(
      '리제로',
    )
    await userEvent.keyboard('{Enter}')

    await waitFor(() => expect(router.state.location.search.animeId).toBe(21))
    await waitFor(() =>
      expect(urls.at(-1)?.searchParams.get('animeId')).toBe('21'),
    )
    const filters = screen.getByRole('region', { name: '챗봇 기록 필터' })
    expect(within(filters).getByText('리제로')).toBeInTheDocument()

    // 새로 고침 — 주소의 번호만으로 이름을 다시 찾는다.
    const href = router.state.location.href
    document.body.innerHTML = ''
    await renderAppWithSession({ initialPath: href })
    const refreshed = screen.getByRole('region', { name: '챗봇 기록 필터' })
    expect(await within(refreshed).findByText('리제로')).toBeInTheDocument()
  })

  // SPEC 케이스 4.
  it('사용자 식별번호 전체를 넣으면 그 사용자의 턴만, 앞 8자리만 넣으면 요청 없이 빈 결과다', async () => {
    const urls = recordRequests('/v1/chatbot/turns')
    const { router } = await renderList()
    const input = screen.getByRole('textbox', { name: '사용자 식별번호' })

    await userEvent.type(input, `  ${CHATBOT_MOCK_MEMBER_A.id}  {Enter}`)

    await waitFor(() => expect(turnRows()).toHaveLength(3))
    expect(router.state.location.search.ownerId).toBe(CHATBOT_MOCK_MEMBER_A.id)
    for (const row of turnRows()) expect(row).toHaveTextContent('회원')

    const before = urls.length
    await userEvent.clear(input)
    await userEvent.type(input, '7c1e2a90')
    await userEvent.tab()

    expect(
      await screen.findByText(
        '이 기간·조건에 맞는 턴이 없어요. 기간을 넓혀 보세요.',
      ),
    ).toBeInTheDocument()
    expect(router.state.location.search.ownerId).toBe('7c1e2a90')
    expect(urls).toHaveLength(before)
  })

  // SPEC 케이스 5.
  it('처리 결과와 시작·끝 시각을 고르면 직접 지정으로 바뀌고 끝에 1분을 더해 싣는다', async () => {
    const { router } = await renderList()

    await userEvent.selectOptions(
      screen.getByRole('combobox', { name: '처리 결과' }),
      '근거 없음',
    )
    await userEvent.click(screen.getByRole('button', { name: /^기간/ }))
    fireEvent.change(screen.getByLabelText('시작 시각'), {
      target: { value: '2026-10-26T21:00' },
    })
    fireEvent.change(screen.getByLabelText('끝 시각'), {
      target: { value: '2026-10-26T21:45' },
    })

    await waitFor(() =>
      expect(router.state.location.search).toEqual({
        range: 'custom',
        from: '2026-10-26T21:00+09:00',
        to: '2026-10-26T21:46+09:00',
        result: 'absent',
      }),
    )
    expect(
      screen.getByRole('button', {
        name: /기간 직접 지정 · 10-26 21:00 ~ 10-26 21:45/,
      }),
    ).toBeInTheDocument()
  })

  // SPEC 케이스 6.
  it('시작이 끝보다 늦으면 알리고 주소를 바꾸지 않는다', async () => {
    const { router } = await renderList()
    await userEvent.click(screen.getByRole('button', { name: /^기간/ }))

    fireEvent.change(screen.getByLabelText('끝 시각'), {
      target: { value: '2026-10-26T21:45' },
    })
    await waitFor(() =>
      expect(router.state.location.search.range).toBe('custom'),
    )
    const search = router.state.location.search
    fireEvent.change(screen.getByLabelText('시작 시각'), {
      target: { value: '2026-10-26T21:50' },
    })

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '시작이 끝보다 늦어요',
    )
    expect(router.state.location.search).toEqual(search)
  })

  it('필터 지우기는 작품·사용자·처리 결과를 비우고 기간을 7일로 되돌린다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: `/chatbot?range=1h&from=2026-10-26T21:01%2B09:00&to=2026-10-26T22:01%2B09:00&animeId=21&result=absent&ownerId=${CHATBOT_MOCK_MEMBER_A.id}`,
    })
    expect(router.state.location.search.range).toBe('1h')

    await userEvent.click(screen.getByRole('button', { name: '필터 지우기' }))

    await waitFor(() =>
      expect(router.state.location.search).toEqual(DEFAULT_SEARCH),
    )
  })
})

describe('턴 자세히 보기', () => {
  // SPEC 케이스 8.
  it('행을 누르면 펼치고 다시 누르면 접으며, 다시 펼칠 때는 캐시를 쓴다 — 링크·글자 고르기는 펼침을 바꾸지 않는다', async () => {
    const urls = recordRequests('/v1/chatbot/turns/:turnId')
    await renderList()
    const question = within(turnTable()).getByText(
      chatbotMockTurn(9821)?.question ?? '',
    )
    const expand = screen.getByRole('button', { name: '#9821 자세히 보기' })

    await userEvent.click(question)
    expect(expand).toHaveAttribute('aria-expanded', 'true')
    expect(
      await screen.findByRole('region', { name: '#9821 자세히 보기' }),
    ).toBeInTheDocument()
    expect(urls).toHaveLength(1)

    await userEvent.click(question)
    expect(expand).toHaveAttribute('aria-expanded', 'false')
    await userEvent.click(question)
    expect(expand).toHaveAttribute('aria-expanded', 'true')
    expect(urls).toHaveLength(1)

    // 링크 누르기 — 새 탭 열기(⌘·Ctrl)라 화면은 그대로 남는다.
    const row = turnRows()[0]
    fireEvent.click(within(row).getByRole('link', { name: '대화 보기' }), {
      ctrlKey: true,
    })
    expect(expand).toHaveAttribute('aria-expanded', 'true')

    // 글자를 고른 채 놓기.
    const selection = vi
      .spyOn(window, 'getSelection')
      .mockReturnValue({ toString: () => '스바루' } as Selection)
    await userEvent.click(question)
    expect(expand).toHaveAttribute('aria-expanded', 'true')
    selection.mockRestore()
  })

  it('여러 행을 함께 펼치고, 필터가 바뀌면 모두 접는다', async () => {
    await renderList()
    await userEvent.click(
      screen.getByRole('button', { name: '#9821 자세히 보기' }),
    )
    await userEvent.click(
      screen.getByRole('button', { name: '#9820 자세히 보기' }),
    )
    expect(
      await screen.findByRole('region', { name: '#9820 자세히 보기' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('region', { name: '#9821 자세히 보기' }),
    ).toBeInTheDocument()

    await userEvent.selectOptions(
      screen.getByRole('combobox', { name: '처리 결과' }),
      '답함',
    )

    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: '#9821 자세히 보기' }),
      ).toHaveAttribute('aria-expanded', 'false'),
    )
  })

  // SPEC 케이스 9·10.
  it('토큰·비용·응답 시간을 표시 규칙대로 보이고, 추적 ID를 복사하고 Datadog 링크를 새 탭으로 준다', async () => {
    const user = userEvent.setup()
    await renderList()
    await user.click(screen.getByRole('button', { name: '#9821 자세히 보기' }))
    const detail = await screen.findByRole('region', {
      name: '#9821 자세히 보기',
    })

    for (const [label, value] of [
      ['입력', '2,280'],
      ['캐시된 입력', '3,840'],
      ['출력', '312'],
      ['추론', '640'],
      ['임베딩', '48'],
      ['합계', '7,120'],
      ['비용 (단가표 기준)', '$0.0141'],
      ['첫 문장까지', '1.8초'],
      ['답 완료까지', '6.4초'],
    ]) {
      const term = within(detail).getByText(label, { selector: 'dt, dt *' })
      expect(term.closest('div')).toHaveTextContent(value)
    }

    const traceId = 'be258cf369d037ae148be259cf369d04'
    await user.click(within(detail).getByRole('button', { name: '복사' }))
    expect(await navigator.clipboard.readText()).toBe(traceId)
    expect(
      within(detail).getByRole('button', { name: '복사됨' }),
    ).toBeInTheDocument()
    await waitFor(
      () =>
        expect(
          within(detail).getByRole('button', { name: '복사' }),
        ).toBeInTheDocument(),
      { timeout: 3000 },
    )

    const link = within(detail).getByRole('link', {
      name: 'Datadog 로그 열기 ↗',
    })
    expect(link).toHaveAttribute('target', '_blank')
    const createdAt = Date.parse('2026-10-26T21:44:00+09:00')
    expect(link.getAttribute('href')).toBe(
      `https://app.datadoghq.com/logs?query=%40traceId%3A${traceId}&from_ts=${createdAt - 300_000}&to_ts=${createdAt + 6400 + 600_000}&live=false`,
    )
  })

  it('복사에 실패하면 「복사하지 못했어요」다', async () => {
    const user = userEvent.setup()
    await renderList()
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(
      new Error('denied'),
    )
    await user.click(screen.getByRole('button', { name: '#9821 자세히 보기' }))
    const detail = await screen.findByRole('region', {
      name: '#9821 자세히 보기',
    })

    await user.click(within(detail).getByRole('button', { name: '복사' }))

    expect(
      await within(detail).findByRole('button', { name: '복사하지 못했어요' }),
    ).toBeInTheDocument()
  })

  // SPEC 케이스 11.
  it('예전 턴은 응답 시간·추적 ID가 「기록 없음」이고 복사·링크가 없다', async () => {
    server.use(
      http.get('*/v1/chatbot/turns/9821', () =>
        HttpResponse.json({
          ...chatbotMockTurn(9821),
          traceId: null,
          firstSentenceMs: null,
          durationMs: null,
        }),
      ),
    )
    await renderList()
    await userEvent.click(
      screen.getByRole('button', { name: '#9821 자세히 보기' }),
    )
    const detail = await screen.findByRole('region', {
      name: '#9821 자세히 보기',
    })

    expect(within(detail).getAllByText('기록 없음')).toHaveLength(3)
    expect(within(detail).queryByRole('button', { name: '복사' })).toBeNull()
    expect(within(detail).queryByRole('link')).toBeNull()
  })

  // SPEC 케이스 12.
  it('진행 중 턴은 칩이 「진행 중」이고 답 자리는 「(답 없음)」이다', async () => {
    await renderList()
    const streaming = turnRows().find((row) =>
      row.textContent?.includes('가필은 왜 성역을 지키는 거야?'),
    ) as HTMLElement
    expect(within(streaming).getByText('진행 중')).toBeInTheDocument()

    await userEvent.click(
      within(streaming).getByRole('button', { name: /자세히 보기/ }),
    )

    expect(await screen.findByText('(답 없음)')).toBeInTheDocument()
  })

  it('펼친 턴이 없어졌으면(404) 「이 턴을 찾을 수 없어요」다', async () => {
    server.use(
      http.get('*/v1/chatbot/turns/9821', () =>
        HttpResponse.json(
          { type: 'not-found', title: 'x', status: 404 },
          { status: 404 },
        ),
      ),
    )
    await renderList()

    await userEvent.click(
      screen.getByRole('button', { name: '#9821 자세히 보기' }),
    )

    expect(
      await screen.findByText('이 턴을 찾을 수 없어요'),
    ).toBeInTheDocument()
  })
})

describe('대화 탭', () => {
  // SPEC 케이스 13.
  it('처리 결과 칸을 숨기고 요청에 싣지 않으며, 턴 탭으로 돌아오면 처리 결과가 살아 있다', async () => {
    const urls = recordRequests('/v1/chatbot/conversations')
    const { router } = await renderList(`${DEFAULT_QUERY}&result=absent`)

    await userEvent.click(screen.getByRole('tab', { name: '대화' }))

    const table = await screen.findByRole('table', { name: '대화 목록' })
    expect(screen.queryByRole('combobox', { name: '처리 결과' })).toBeNull()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    expect(urls.every((url) => !url.searchParams.has('result'))).toBe(true)
    expect(router.state.location.search.result).toBe('absent')

    await userEvent.click(screen.getByRole('tab', { name: '턴' }))
    expect(screen.getByRole('combobox', { name: '처리 결과' })).toHaveValue(
      'absent',
    )

    await userEvent.click(screen.getByRole('tab', { name: '대화' }))
    const firstRow = within(
      await screen.findByRole('table', { name: '대화 목록' }),
    ).getAllByRole('row')[1]
    expect(table).toBeDefined()
    await userEvent.click(within(firstRow).getAllByRole('cell')[3])

    await waitFor(() =>
      expect(router.state.location.pathname).toMatch(
        /^\/chatbot\/conversations\//,
      ),
    )
  })

  it('대화 목록이 비면 대화 빈 결과 문구다', async () => {
    server.use(
      http.get('*/v1/chatbot/conversations', () =>
        HttpResponse.json({ items: [], nextCursor: null }),
      ),
    )
    await renderAppWithSession({
      initialPath: `/chatbot?tab=conversations&${DEFAULT_QUERY}`,
    })

    expect(
      await screen.findByText(
        '이 기간·조건에 맞는 대화가 없어요. 기간을 넓혀 보세요.',
      ),
    ).toBeInTheDocument()
  })
})
