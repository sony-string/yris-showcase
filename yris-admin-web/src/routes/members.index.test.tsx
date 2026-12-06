import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { MOCK_ARIS_UID, resetMemberMocks } from '@/mocks/member-handlers'
import { useMemberSearchStore } from '@/stores/member-search-store'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 회원 목록·검색 (SPEC-FDH-294-admin-fe §4 케이스 3~20·59·61).
 *
 * 검색 조건이 주소에 없으므로(LD-7) 거의 모든 케이스가 **나간 요청의 본문**을 본다 — 화면만 보면
 * 「칸에는 검색어가 있는데 조회는 전체였다」가 드러나지 않는다. 요청 수는 MSW `request:start`로
 * 센다(선례 `policies.$slug.$version.test.tsx`).
 *
 * 목 기본값: 활성 45명(가입일 최신순) · 탈퇴 1명(`아리아`, 목록·검색에서 빠진다).
 */

interface Recorded {
  method: string
  path: string
  body?: unknown
}

const requests: Recorded[] = []

server.events.on('request:start', async ({ request }) => {
  const { pathname } = new URL(request.url)
  if (!pathname.startsWith('/v1/members')) return
  const entry: Recorded = { method: request.method, path: pathname }
  requests.push(entry)
  if (request.method === 'POST') entry.body = await request.clone().json()
})

beforeEach(() => {
  requests.length = 0
  resetMemberMocks()
})

afterEach(() => {
  // 검색 스토어는 모듈 싱글턴이다 — 테스트마다 기본 조건에서 시작한다(testing.md).
  useMemberSearchStore.getState().reset()
})

const DEFAULT_BODY = { by: 'nickname', q: '', page: 1, size: 20 }

function searchBodies() {
  return requests
    .filter(
      (request) =>
        request.method === 'POST' && request.path === '/v1/members/search',
    )
    .map((request) => request.body)
}

function detailGets() {
  return requests.filter(
    (request) =>
      request.method === 'GET' && request.path.startsWith('/v1/members/'),
  )
}

/** 본문 읽기가 비동기라 마지막 본문이 기대값이 될 때까지 기다린다. */
async function expectLastBody(expected: unknown) {
  await waitFor(() => expect(searchBodies().at(-1)).toEqual(expected))
}

async function renderList(path = '/members') {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', { level: 1, name: '회원' })
  return rendered
}

function table() {
  return screen.getByRole('table', { name: '회원 목록' })
}

async function findTable() {
  return screen.findByRole('table', { name: '회원 목록' })
}

function rowNames() {
  return within(table())
    .getAllByRole('row')
    .slice(1)
    .map((row) => within(row).getAllByRole('cell')[0].textContent)
}

function queryInput() {
  return screen.getByRole('textbox', { name: '검색어' }) as HTMLInputElement
}

function bySelect() {
  return screen.getByRole('combobox', {
    name: '검색 기준',
  }) as HTMLSelectElement
}

async function search(
  user: ReturnType<typeof userEvent.setup>,
  byLabel: string,
  text: string,
) {
  await user.selectOptions(bySelect(), byLabel)
  await user.clear(queryInput())
  if (text !== '') await user.type(queryInput(), text)
  await user.click(screen.getByRole('button', { name: '검색' }))
}

/** 아무 일 없이 흘려보낼 짧은 틈 — 「요청이 더 나가지 않음」을 볼 때 쓴다. */
async function settle() {
  await new Promise((resolve) => setTimeout(resolve, 50))
}

describe('목록', () => {
  it('케이스 3 · 기본 조건으로 1회 받아 응답 순서대로 20행 · 「45명」 · 범위 줄 · 쪽 셋', async () => {
    await renderList()
    await findTable()

    await expectLastBody(DEFAULT_BODY)
    expect(searchBodies()).toHaveLength(1)
    expect(rowNames()).toHaveLength(20)
    expect(rowNames().slice(0, 6)).toEqual([
      '아리스',
      '아리스Aris',
      '하늘다람쥐',
      'Bob',
      '모모',
      '길동01012345678',
    ])
    expect(screen.getByText('45명')).toBeInTheDocument()
    expect(screen.getByText('1–20 / 전체 45명')).toBeInTheDocument()
    // 실서버 시각은 소수 초가 없거나 3자리·6자리다 — 셋 다 날짜로 읽는다.
    expect(
      within(table())
        .getAllByRole('row')
        .slice(1, 4)
        .map((row) => within(row).getAllByRole('cell')[2].textContent),
    ).toEqual(['2026-10-01', '2026-09-28', '2026-09-27'])
    const pager = screen.getByRole('navigation', { name: '회원 목록 페이지' })
    for (const name of ['1페이지', '2페이지', '3페이지']) {
      expect(within(pager).getByRole('button', { name })).toBeInTheDocument()
    }
    expect(
      within(pager).queryByRole('button', { name: '4페이지' }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByText('가입일 최신순이에요. 탈퇴한 회원은 보이지 않아요.'),
    ).toBeInTheDocument()
  })

  it('케이스 4 · 행은 닉네임(링크 아님)·#코드·가입일·「열기」, 이메일 칸 없음', async () => {
    await renderList()
    await findTable()

    expect(
      within(table())
        .getAllByRole('columnheader')
        .map((head) => head.textContent),
    ).toEqual(['닉네임', '식별 코드', '가입일', '동작'])

    const row = within(table()).getAllByRole('row')[1]
    const cells = within(row).getAllByRole('cell')
    expect(cells.map((cell) => cell.textContent)).toEqual([
      '아리스',
      '#184233',
      '2026-10-01',
      '열기',
    ])
    expect(within(cells[0]).queryByRole('link')).not.toBeInTheDocument()
    expect(
      within(row).getByRole('link', { name: '아리스 #184233 열기' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('yris.user@gmail.com')).not.toBeInTheDocument()
  })

  it('케이스 5 · 「열기」는 그 행의 상세로 가고, 닉네임 글자로는 이동하지 않는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await findTable()

    await user.click(within(table()).getByText('아리스'))
    expect(router.state.location.pathname).toBe('/members')

    await user.click(screen.getByRole('link', { name: '아리스 #184233 열기' }))

    expect(
      await screen.findByRole('heading', { level: 1, name: '아리스 #184233' }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/members/${MOCK_ARIS_UID}`)
  })

  it('케이스 6 · 쪽을 바꾸면 본문 page만 바뀌고, 받는 동안 1쪽 행을 둔다 · 주소 그대로', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await findTable()

    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => {
      release = resolve
    })
    // 문을 지난 뒤 `undefined`를 돌려주면 다음 핸들러(목)가 답한다.
    server.use(
      http.post('*/v1/members/search', async () => {
        await gate
        return undefined
      }),
    )

    await user.click(screen.getByRole('button', { name: '2페이지' }))
    await expectLastBody({ ...DEFAULT_BODY, page: 2 })
    expect(rowNames()[0]).toBe('아리스')

    release()
    await waitFor(() => expect(rowNames()[0]).toBe('봄비'))
    expect(screen.getByText('21–40 / 전체 45명')).toBeInTheDocument()
    expect(router.state.location.href).toBe('/members')
  })

  it('케이스 7 · 스토어 page가 마지막 쪽 뒤면 마지막 쪽으로 되돌린다', async () => {
    useMemberSearchStore.getState().setPage(9)
    const { router } = await renderList()

    await waitFor(() => expect(searchBodies()).toHaveLength(2))
    expect(searchBodies()).toEqual([
      { ...DEFAULT_BODY, page: 9 },
      { ...DEFAULT_BODY, page: 3 },
    ])
    await waitFor(() => expect(rowNames()).toHaveLength(5))
    expect(screen.getByText('41–45 / 전체 45명')).toBeInTheDocument()
    expect(router.state.location.href).toBe('/members')
  })

  it('케이스 8 · 활성 회원 0명이면 「가입한 회원이 없어요」만 보인다', async () => {
    server.use(
      http.post('*/v1/members/search', () =>
        HttpResponse.json({ items: [], page: 1, size: 20, totalCount: 0 }),
      ),
    )
    await renderList()

    expect(await screen.findByText('가입한 회원이 없어요')).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '검색 초기화' }),
    ).not.toBeInTheDocument()
    expect(screen.getByText('0명')).toBeInTheDocument()
  })
})

describe('검색', () => {
  it('케이스 9 · 닉네임 「아리」는 둘, 「aris」는 아리스Aris만', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()

    await search(user, '닉네임', '아리')
    await expectLastBody({ by: 'nickname', q: '아리', page: 1, size: 20 })
    await waitFor(() => expect(rowNames()).toEqual(['아리스', '아리스Aris']))
    expect(screen.getByText('검색 결과 2명')).toBeInTheDocument()

    await search(user, '닉네임', 'aris')
    await expectLastBody({ by: 'nickname', q: 'aris', page: 1, size: 20 })
    await waitFor(() => expect(rowNames()).toEqual(['아리스Aris']))
  })

  it('케이스 10 · 이메일은 입력 그대로 보내고 전체가 같아야 찾는다', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()

    await search(user, '이메일', 'YRIS.user@gmail.com')
    await expectLastBody({
      by: 'email',
      q: 'YRIS.user@gmail.com',
      page: 1,
      size: 20,
    })
    await waitFor(() => expect(rowNames()).toEqual(['아리스']))

    await search(user, '이메일', 'yris.user')
    await expectLastBody({ by: 'email', q: 'yris.user', page: 1, size: 20 })
    expect(await screen.findByText('찾는 회원이 없어요')).toBeInTheDocument()
  })

  it('케이스 11 · 회원 식별번호는 전체 UUID만 찾고, 일부는 화면 오류 없이 0건이다', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()

    await search(user, '회원 식별번호', MOCK_ARIS_UID)
    await expectLastBody({ by: 'uid', q: MOCK_ARIS_UID, page: 1, size: 20 })
    await waitFor(() => expect(rowNames()).toEqual(['아리스']))

    await search(user, '회원 식별번호', '01999a4e')
    await expectLastBody({ by: 'uid', q: '01999a4e', page: 1, size: 20 })
    expect(await screen.findByText('찾는 회원이 없어요')).toBeInTheDocument()
    // 화면이 형식을 검사하지 않는다 — 형식 안내도, 조회 실패도 없다.
    expect(
      screen.queryByText(/불러오지 못했어요|일시 장애|형식/),
    ).not.toBeInTheDocument()
  })

  it('케이스 12 · 0건 화면의 「검색 초기화」는 기본 조건 목록과 빈 칸으로 되돌린다', async () => {
    const user = userEvent.setup()
    useMemberSearchStore.getState().submit('nickname', '없는이름')
    await renderList()

    expect(await screen.findByText('찾는 회원이 없어요')).toBeInTheDocument()
    expect(screen.getByText('검색 결과 0명')).toBeInTheDocument()
    expect(queryInput().value).toBe('없는이름')

    await user.click(screen.getByRole('button', { name: '검색 초기화' }))

    await expectLastBody(DEFAULT_BODY)
    expect(queryInput().value).toBe('')
    expect(await screen.findByText('45명')).toBeInTheDocument()
  })

  it('케이스 13 · 앞뒤 공백을 빼고 1쪽으로 간다 · 공백만이면 기본 조건 1쪽', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()
    await user.click(screen.getByRole('button', { name: '3페이지' }))
    await expectLastBody({ ...DEFAULT_BODY, page: 3 })

    await search(user, '닉네임', '  아리  ')
    await expectLastBody({ by: 'nickname', q: '아리', page: 1, size: 20 })
    await waitFor(() => expect(rowNames()).toEqual(['아리스', '아리스Aris']))

    await search(user, '닉네임', '   ')
    await waitFor(() => expect(screen.getByText('45명')).toBeInTheDocument())
    expect(rowNames()[0]).toBe('아리스')
    expect(screen.getByText('1–20 / 전체 45명')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '1페이지' })).toHaveAttribute(
      'aria-current',
      'page',
    )
  })

  it('케이스 14 · 기준 선택만 바꾸면 조회하지 않는다', async () => {
    const user = userEvent.setup()
    useMemberSearchStore.getState().submit('nickname', '아리')
    await renderList()
    await waitFor(() => expect(rowNames()).toEqual(['아리스', '아리스Aris']))
    const before = searchBodies().length

    await user.selectOptions(bySelect(), '이메일')
    await settle()

    expect(searchBodies()).toHaveLength(before)
    expect(rowNames()).toEqual(['아리스', '아리스Aris'])
  })

  it('케이스 15 · 「검색어 지우기」는 칸을 비우고 기본 조건으로 되돌린다 · 기본 조건이면 「✕」가 없다', async () => {
    const user = userEvent.setup()
    useMemberSearchStore.getState().submit('nickname', '아리')
    await renderList()
    await waitFor(() => expect(rowNames()).toHaveLength(2))

    const clear = screen.getByRole('button', { name: '검색어 지우기' })
    expect(clear).toHaveTextContent('✕')
    await user.click(clear)

    expect(queryInput().value).toBe('')
    await expectLastBody(DEFAULT_BODY)
    expect(await screen.findByText('45명')).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '검색어 지우기' }),
    ).not.toBeInTheDocument()
  })

  it('케이스 15 · 기본 조건으로 들어오면 처음부터 「✕」가 없다', async () => {
    await renderList()
    await findTable()

    expect(
      screen.queryByRole('button', { name: '검색어 지우기' }),
    ).not.toBeInTheDocument()
  })

  it('케이스 16 · 칸 안내가 기준을 따라 바뀌고 도움말은 늘 그대로다 · 요청 없음', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()
    const before = searchBodies().length

    expect(queryInput()).toHaveAttribute('placeholder', '닉네임 일부')
    await user.selectOptions(bySelect(), '이메일')
    expect(queryInput()).toHaveAttribute('placeholder', '이메일 주소 전체')
    await user.selectOptions(bySelect(), '회원 식별번호')
    expect(queryInput()).toHaveAttribute('placeholder', '회원 식별번호 전체')
    await user.selectOptions(bySelect(), '닉네임')
    expect(queryInput()).toHaveAttribute('placeholder', '닉네임 일부')

    expect(
      screen.getByText(
        '닉네임은 일부만 넣어도 찾아요 · 이메일과 회원 식별번호는 전체가 같아야 찾아요',
      ),
    ).toBeInTheDocument()
    await settle()
    expect(searchBodies()).toHaveLength(before)
  })

  it('케이스 17 · 검색어와 쪽은 주소·history state에 없다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await findTable()

    await search(user, '이메일', 'yris.user@gmail.com')
    await waitFor(() => expect(rowNames()).toEqual(['아리스']))
    expect(router.state.location.href).toBe('/members')
    expect(JSON.stringify(window.history.state)).not.toContain('yris.user')
    expect(JSON.stringify(router.state.location.state)).not.toContain(
      'yris.user',
    )

    await user.click(screen.getByRole('button', { name: '검색어 지우기' }))
    await findTable()
    await waitFor(() => expect(rowNames()).toHaveLength(20))
    await user.click(screen.getByRole('button', { name: '2페이지' }))
    await waitFor(() => expect(rowNames()[0]).toBe('봄비'))
    expect(router.state.location.href).toBe('/members')
    expect(JSON.stringify(window.history.state)).not.toContain('"page"')
    expect(JSON.stringify(router.state.location.state)).not.toContain('"page"')
  })

  it('케이스 18 · 목록 400 invalid-request면 기본 조건으로 되돌리고 배너를 보인다 · 떠났다 오면 배너 없음', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()

    await user.selectOptions(bySelect(), '이메일')
    // 321자 — 서버 상한(320) 밖이라 목이 400 invalid-request를 준다.
    await user.click(queryInput())
    await user.paste('a'.repeat(321))
    await user.click(screen.getByRole('button', { name: '검색' }))

    expect(
      await screen.findByText(
        '검색 조건을 적용할 수 없어 전체 목록으로 되돌렸어요.',
      ),
    ).toBeInTheDocument()
    await waitFor(() => expect(screen.getByText('45명')).toBeInTheDocument())
    expect(queryInput().value).toBe('')
    expect(bySelect().value).toBe('nickname')
    expect(useMemberSearchStore.getState()).toMatchObject({
      by: 'nickname',
      q: '',
      page: 1,
    })

    await user.click(screen.getByRole('link', { name: '아리스 #184233 열기' }))
    await screen.findByRole('heading', { level: 1, name: '아리스 #184233' })
    await user.click(screen.getByRole('link', { name: '회원', current: false }))
    await findTable()
    expect(
      screen.queryByText(
        '검색 조건을 적용할 수 없어 전체 목록으로 되돌렸어요.',
      ),
    ).not.toBeInTheDocument()
  })

  it('케이스 19 · 목록 503은 일시 장애 문구 · 그 밖은 일반 실패 — 검색 줄은 남고 「다시 시도」로 다시 받는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post(
        '*/v1/members/search',
        () =>
          HttpResponse.json(
            {
              type: 'upstream-unavailable',
              title: 'upstream-unavailable',
              status: 503,
              detail: 'database unavailable: CannotCreateTransactionException',
            },
            { status: 503 },
          ),
        { once: true },
      ),
    )
    await renderList()

    expect(
      await screen.findByText('일시 장애예요. 잠시 후 다시 시도하세요.'),
    ).toBeInTheDocument()
    expect(screen.getByRole('search')).toBeInTheDocument()
    expect(searchBodies()).toHaveLength(1)

    await user.click(
      screen.getByRole('button', { name: '회원 목록 다시 시도' }),
    )
    await findTable()
    expect(searchBodies()).toHaveLength(2)

    // 슬러그 없는 500 — 일반 실패 문구.
    server.use(
      http.post(
        '*/v1/members/search',
        () =>
          HttpResponse.json(
            {
              timestamp: '2026-10-16T01:00:00.000+00:00',
              status: 500,
              error: 'Internal Server Error',
              path: '/v1/members/search',
            },
            { status: 500 },
          ),
        { once: true },
      ),
    )
    await search(user, '닉네임', '아리')
    expect(
      await screen.findByText('회원 목록을 불러오지 못했어요.'),
    ).toBeInTheDocument()
    expect(screen.getByRole('search')).toBeInTheDocument()
    await user.click(
      screen.getByRole('button', { name: '회원 목록 다시 시도' }),
    )
    await waitFor(() => expect(rowNames()).toEqual(['아리스', '아리스Aris']))
  })

  it('케이스 20 · 한 행에 모르는 키(email)가 오면 영역 오류 — 다른 행도 보이지 않는다', async () => {
    server.use(
      http.post('*/v1/members/search', () =>
        HttpResponse.json({
          items: [
            {
              uid: MOCK_ARIS_UID,
              nickname: '아리스',
              nicknameCode: '184233',
              joinedAt: '2026-10-01T03:00:00Z',
              email: 'yris.user@gmail.com',
            },
            {
              uid: '01990000-0000-7000-8000-000000000002',
              nickname: '아리스Aris',
              nicknameCode: '000123',
              joinedAt: '2026-09-28T03:00:00Z',
            },
          ],
          page: 1,
          size: 20,
          totalCount: 2,
        }),
      ),
    )
    await renderList()

    expect(
      await screen.findByText('회원 목록을 불러오지 못했어요.'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '회원 목록 다시 시도' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('yris.user@gmail.com')).not.toBeInTheDocument()
    expect(screen.queryByText('아리스Aris')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('table', { name: '회원 목록' }),
    ).not.toBeInTheDocument()
  })
})

describe('검색 상태 보관', () => {
  it('케이스 59 · 상세에서 뒤로 가기·빵부스러기로 돌아오면 같은 조건·쪽을 다시 요청 없이 보인다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await findTable()

    await user.click(screen.getByRole('button', { name: '3페이지' }))
    await waitFor(() => expect(rowNames()).toHaveLength(5))
    const thirdPage = rowNames()
    const before = searchBodies().length

    const firstOpen = within(table()).getAllByRole('link')[0]
    await user.click(firstOpen)
    await screen.findByRole('heading', { level: 1, name: / #\d{6}$/ })
    router.history.back()

    await waitFor(() => expect(rowNames()).toEqual(thirdPage))
    expect(screen.getByRole('button', { name: '3페이지' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(searchBodies()).toHaveLength(before)
    expect(router.state.location.href).toBe('/members')

    await search(user, '이메일', 'yris.user@gmail.com')
    await waitFor(() => expect(rowNames()).toEqual(['아리스']))
    const afterSearch = searchBodies().length

    await user.click(screen.getByRole('link', { name: '아리스 #184233 열기' }))
    await screen.findByRole('heading', { level: 1, name: '아리스 #184233' })
    // 사이드바 「회원」은 현재 메뉴(aria-current)라 빵부스러기 쪽만 남는다.
    await user.click(screen.getByRole('link', { name: '회원', current: false }))

    await findTable()
    expect(bySelect().value).toBe('email')
    expect(queryInput().value).toBe('yris.user@gmail.com')
    expect(rowNames()).toEqual(['아리스'])
    expect(searchBodies()).toHaveLength(afterSearch)
    expect(router.state.location.href).toBe('/members')
    expect(detailGets()).toHaveLength(2)
  })

  it('케이스 61 · 세션이 끝나면 검색 조건이 기본으로 돌아간다', async () => {
    const user = userEvent.setup()
    const first = await renderList()
    await findTable()
    await search(user, '닉네임', '아리')
    await waitFor(() => expect(rowNames()).toHaveLength(2))

    server.use(
      http.post('*/v1/members/search', () =>
        HttpResponse.json(
          { type: 'unauthenticated', title: 'unauthenticated', status: 401 },
          { status: 401 },
        ),
      ),
    )
    await search(user, '닉네임', 'aris')
    await waitFor(() =>
      expect(first.router.state.location.pathname).toBe('/login'),
    )
    // 세션 종료는 로그인 화면으로 옮긴 뒤 검색 조건을 비우고 끝난다 — 그 끝까지 기다린다.
    await waitFor(() =>
      expect(useMemberSearchStore.getState()).toMatchObject({
        by: 'nickname',
        q: '',
        page: 1,
      }),
    )
    first.unmount()
    server.resetHandlers()
    requests.length = 0

    await renderList()
    await findTable()
    expect(queryInput().value).toBe('')
    expect(bySelect().value).toBe('nickname')
    await expectLastBody(DEFAULT_BODY)
    expect(screen.getByText('45명')).toBeInTheDocument()
  })
})
