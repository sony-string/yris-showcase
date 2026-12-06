import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import {
  MOCK_ARIS_UID,
  MOCK_GILDONG_UID,
  resetMemberMocks,
  withdrawMockMember,
} from '@/mocks/member-handlers'
import {
  MOCK_SHADOW_UID,
  rejudgeMockNickname,
  resetNicknameReviewMocks,
} from '@/mocks/nickname-review-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 닉네임 검토 화면 — 거르기 · 표 · 점수 색 · 쪽 나누기 · 「문제없음 확인」 · 회원 상세로 가기
 * (SPEC-FDH-327-admin-web 케이스 26~28 · 31~47).
 *
 * 거르기와 쪽은 주소에 있으므로 **주소와 나간 요청의 질의**를 함께 본다 — 화면만 보면 「버튼은
 * 확인됨인데 조회는 미확인이었다」가 드러나지 않는다. 요청은 MSW `request:start`로 센다(회원 목록 선례).
 *
 * 목 기본값: 판정 13건 — 미확인 10 · 확인됨 3. 판정 당시 기준값은 셋 다 0.70이고 `길동01012345678`만
 * 사칭 0.20이다. 닉네임은 회원 목의 지금 값을 읽는다.
 */

interface Recorded {
  method: string
  path: string
  query: Record<string, string>
  body?: unknown
}

const requests: Recorded[] = []

server.events.on('request:start', async ({ request }) => {
  const url = new URL(request.url)
  if (!url.pathname.startsWith('/v1/nickname-reviews')) return
  const entry: Recorded = {
    method: request.method,
    path: url.pathname,
    query: Object.fromEntries(url.searchParams),
  }
  requests.push(entry)
  if (request.method === 'POST') entry.body = await request.clone().json()
})

beforeEach(() => {
  requests.length = 0
  // 닉네임은 회원 목에서 읽는다 — 둘을 함께 처음 상태로 되돌린다.
  resetMemberMocks()
  resetNicknameReviewMocks()
})

const UNREVIEWED_ORDER = [
  'Phantom',
  '아리스Aris',
  '나쁜말닉네임',
  '길동01012345678',
  'CloudNine',
  // 최고 점수가 0.31로 같다 — 판정이 최근인 쪽(10-17)이 앞이다.
  '초코우유',
  '감자튀김',
  'nightowl',
  'Bob',
  '모모',
]

function listGets() {
  return requests.filter(
    (request) =>
      request.method === 'GET' && request.path === '/v1/nickname-reviews',
  )
}

function confirmPosts() {
  return requests.filter((request) => request.method === 'POST')
}

/** 마지막 목록 요청의 질의가 기대값이 될 때까지 기다린다. */
async function expectLastQuery(expected: Record<string, string>) {
  await waitFor(() => expect(listGets().at(-1)?.query).toEqual(expected))
}

const DEFAULT_QUERY = { status: 'UNREVIEWED', page: '1', size: '20' }

async function renderList(path = '/nickname-reviews') {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', { level: 1, name: '닉네임 검토' })
  return rendered
}

function table() {
  return screen.getByRole('table', { name: '닉네임 검토 목록' })
}

async function findTable() {
  return screen.findByRole('table', { name: '닉네임 검토 목록' })
}

function bodyRows() {
  return within(table()).getAllByRole('row').slice(1)
}

/** 행마다 닉네임 링크 글자에서 닉네임만 — 「Phantom #301956」 → 「Phantom」. */
function rowNicknames() {
  return bodyRows().map((row) =>
    within(row)
      .getByRole('link')
      .textContent?.replace(/ #\d+$/, ''),
  )
}

function rowOf(nickname: string) {
  const row = bodyRows().find(
    (candidate) =>
      within(candidate)
        .getByRole('link')
        .textContent?.replace(/ #\d+$/, '') === nickname,
  )
  if (!row) throw new Error(`표에 없는 행: ${nickname}`)
  return row
}

function cellsOf(nickname: string) {
  return within(rowOf(nickname)).getAllByRole('cell')
}

/** 점수 칸 하나 — 보이는 글자와 단계(`data-tier`). 단계 이름(sr-only)은 글자에서 뺀다. */
function scoreOf(cell: HTMLElement) {
  const chip = cell.querySelector('[data-tier]')
  if (!chip) throw new Error('점수 칩이 없다')
  return {
    text: chip.childNodes[0].textContent,
    tier: chip.getAttribute('data-tier'),
  }
}

function filter(name: '미확인' | '확인됨' | '전체') {
  return within(
    screen.getByRole('radiogroup', { name: '검토 상태' }),
  ).getByRole('radio', { name })
}

function confirmButton(nicknameWithCode: string) {
  return screen.getByRole('button', {
    name: `${nicknameWithCode} 문제없음 확인`,
  })
}

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: `${type} detail` },
    { status },
  )
}

/** 서버 칸 그대로의 행 하나 — 쪽 나누기·스키마 케이스가 직접 응답을 세울 때 쓴다. */
function syntheticRow(index: number) {
  const score = Math.max(0.01, 0.6 - index / 1000)
  return {
    uid: `01990000-0000-7000-8000-9${String(index).padStart(11, '0')}`,
    nickname: `회원${index}`,
    nicknameCode: String(index).padStart(6, '0'),
    judgedNickname: `회원${index}`,
    inappropriate: score,
    political: 0.01,
    impersonation: 0.02,
    maxScore: score,
    thresholds: { inappropriate: 0.7, political: 0.7, impersonation: 0.7 },
    judgedAt: '2026-10-10T03:00:00Z',
    status: 'UNREVIEWED',
    reviewedAt: null,
    reviewedBy: null,
    reviewedVia: null,
  }
}

/** 미확인 120건짜리 목록 — 쪽 번호대로 `size`건씩 준다. */
function serveManyRows(total = 120) {
  server.use(
    http.get('*/v1/nickname-reviews', ({ request }) => {
      const params = new URL(request.url).searchParams
      const page = Number(params.get('page'))
      const size = Number(params.get('size'))
      const from = (page - 1) * size
      const items = Array.from(
        { length: Math.max(0, Math.min(size, total - from)) },
        (_, offset) => syntheticRow(from + offset + 1),
      )
      return HttpResponse.json({ items, page, size, totalCount: total })
    }),
  )
}

describe('목록', () => {
  it('케이스 26 — 들어오면 미확인 · 1쪽 · 20건으로 한 번 받아 받은 순서대로 그린다', async () => {
    const { router } = await renderList()
    await findTable()

    await expectLastQuery(DEFAULT_QUERY)
    expect(listGets()).toHaveLength(1)
    expect(rowNicknames()).toEqual(UNREVIEWED_ORDER)
    expect(screen.getByText('10건')).toBeInTheDocument()
    expect(screen.getByText('1–10 / 전체 10건')).toBeInTheDocument()
    expect(filter('미확인')).toBeChecked()
    expect(router.state.location.href).toBe('/nickname-reviews')

    expect(
      within(table())
        .getAllByRole('columnheader')
        .map((head) => head.textContent),
    ).toEqual([
      '닉네임',
      '부적절',
      '정치',
      '사칭',
      '최고 점수↓',
      '판정 시각',
      '상태',
      '동작',
    ])
    // 정렬 기준은 최고 점수 하나다 — 화살표는 눈으로, 읽어 주는 쪽은 `aria-sort`로.
    expect(
      within(table()).getByRole('columnheader', { name: '최고 점수' }),
    ).toHaveAttribute('aria-sort', 'descending')
    expect(
      within(table())
        .getAllByRole('columnheader')
        .filter((head) => head.hasAttribute('aria-sort')),
    ).toHaveLength(1)
  })

  it('케이스 28 — 칸마다 그 질문의 판정 당시 기준값 대비로 칠하고, 최고 점수 칸은 최고 점수를 낸 질문의 기준값으로 칠한다', async () => {
    await renderList()
    await findTable()

    // Phantom: 부적절 0.0712 · 정치 0.0138 · 사칭 0.6587(최고). 기준값 셋 다 0.70.
    expect(cellsOf('Phantom').slice(1, 5).map(scoreOf)).toEqual([
      { text: '0.07', tier: 'low' },
      { text: '0.01', tier: 'low' },
      { text: '0.66', tier: 'high' },
      { text: '0.66', tier: 'high' },
    ])
    // 나쁜말닉네임: 부적절 0.4931 — 0.35 이상 0.56 미만이라 주의.
    expect(scoreOf(cellsOf('나쁜말닉네임')[1])).toEqual({
      text: '0.49',
      tier: 'caution',
    })
    expect(scoreOf(cellsOf('나쁜말닉네임')[4])).toEqual({
      text: '0.49',
      tier: 'caution',
    })
    // 길동01012345678: 사칭 기준값만 0.20 — 사칭 0.18은 높음(18 ≥ 16), 최고 0.41(부적절)은 부적절
    // 기준값 0.70 대비라 주의다. 높음 칸이 있어도 줄 순서는 최고 점수 순 그대로다.
    expect(cellsOf('길동01012345678').slice(1, 5).map(scoreOf)).toEqual([
      { text: '0.41', tier: 'caution' },
      { text: '0.00', tier: 'low' },
      { text: '0.18', tier: 'high' },
      { text: '0.41', tier: 'caution' },
    ])
    // 초코우유 0.31 — 절반 아래는 칠하지 않는다.
    expect(scoreOf(cellsOf('초코우유')[4])).toEqual({
      text: '0.31',
      tier: 'low',
    })
    // 색만으로 말하지 않는다 — 단계 이름을 읽어 준다.
    expect(cellsOf('Phantom')[4]).toHaveTextContent('0.66 높음')
    expect(cellsOf('나쁜말닉네임')[1]).toHaveTextContent('0.49 주의')
    expect(cellsOf('초코우유')[4]).toHaveTextContent(
      /^0\.31, 판정 당시 부적절 기준값 0\.70$/,
    )
  })

  it('케이스 31 — 점수 칸마다 판정 당시 기준값을 툴팁과 읽기 글자로 보인다', async () => {
    await renderList()
    await findTable()

    const [, inappropriate, , impersonation, max] = cellsOf('길동01012345678')
    const chip = (cell: HTMLElement) => cell.querySelector('[data-tier]')
    expect(chip(impersonation)).toHaveAttribute(
      'title',
      '판정 당시 기준값 0.20',
    )
    expect(impersonation).toHaveTextContent(
      /^0\.18 높음, 판정 당시 기준값 0\.20$/,
    )
    expect(chip(inappropriate)).toHaveAttribute(
      'title',
      '판정 당시 기준값 0.70',
    )
    expect(inappropriate).toHaveTextContent(
      /^0\.41 주의, 판정 당시 기준값 0\.70$/,
    )
    expect(chip(max)).toHaveAttribute('title', '판정 당시 부적절 기준값 0.70')
    expect(max).toHaveTextContent(/^0\.41 주의, 판정 당시 부적절 기준값 0\.70$/)
    // 낮음은 단계 이름 없이 툴팁만 잇는다.
    expect(cellsOf('Phantom')[2]).toHaveTextContent(
      /^0\.01, 판정 당시 기준값 0\.70$/,
    )
  })

  it('케이스 31 — 최고 점수와 같은 질문이 없으면 최고 점수 칸은 칠하지 않고 툴팁도 없다', async () => {
    server.use(
      http.get('*/v1/nickname-reviews', () =>
        HttpResponse.json({
          items: [{ ...syntheticRow(1), maxScore: 0.66 }],
          page: 1,
          size: 20,
          totalCount: 1,
        }),
      ),
    )
    await renderList()
    await findTable()

    const max = cellsOf('회원1')[4]
    expect(scoreOf(max)).toEqual({ text: '0.66', tier: 'low' })
    expect(max.querySelector('[data-tier]')).not.toHaveAttribute('title')
    expect(max).toHaveTextContent(/^0\.66$/)
  })

  it('케이스 32 — 행이 있으면 비율 범례를 보이고, 숫자 기준값 문구는 없다', async () => {
    await renderList()
    await findTable()

    expect(
      screen.getByText('색은 판정 당시 그 질문 기준값 대비예요'),
    ).toBeInTheDocument()
    expect(screen.getByText('주의 50% 이상')).toBeInTheDocument()
    expect(screen.getByText('높음 80% 이상')).toBeInTheDocument()
    expect(screen.queryByText(/저장 때 막혀요/)).not.toBeInTheDocument()
    expect(screen.queryByText('주의 0.35 이상')).not.toBeInTheDocument()
  })

  it('케이스 33 — 판정 시각은 「YYYY-MM-DD HH:mm」이고, 미확인 행은 상태가 「미확인」이며 「문제없음 확인」이 선다', async () => {
    await renderList()
    await findTable()

    const shadow = cellsOf('Phantom')
    expect(shadow[5]).toHaveTextContent('2026-10-18 21:14')
    expect(shadow[6]).toHaveTextContent(/^미확인$/)
    expect(
      within(shadow[7]).getByRole('button', {
        name: 'Phantom #301956 문제없음 확인',
      }),
    ).toHaveTextContent('문제없음 확인')
    expect(
      screen.getAllByRole('button', { name: / 문제없음 확인$/ }),
    ).toHaveLength(10)
  })
})

describe('거르기', () => {
  it('케이스 34 — 「확인됨」을 누르면 주소에 남고, 확인된 행을 누가 · 언제 · 어떻게와 함께 보이며 버튼은 없다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await findTable()

    await user.click(filter('확인됨'))

    await expectLastQuery({ ...DEFAULT_QUERY, status: 'REVIEWED' })
    expect(router.state.location.search).toEqual({ status: 'REVIEWED' })
    expect(filter('확인됨')).toBeChecked()
    await waitFor(() =>
      expect(rowNicknames()).toEqual(['아리스', 'Lumi', 'pixelcat']),
    )
    expect(screen.getByText('3건')).toBeInTheDocument()

    const aris = cellsOf('아리스')[6]
    expect(within(aris).getByText('확인됨')).toBeInTheDocument()
    expect(
      within(aris).getByText('admin-example · 2026-10-08 16:40 · 닉네임 변경'),
    ).toBeInTheDocument()
    expect(
      within(cellsOf('Lumi')[6]).getByText(
        'admin-example2 · 2026-10-16 11:20 · 확인',
      ),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: / 문제없음 확인$/ }),
    ).not.toBeInTheDocument()
  })

  it('케이스 35 — 「전체」는 13건을 받고, 「미확인」으로 돌아오면 주소에서 거르기가 빠진다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await findTable()

    await user.click(filter('전체'))
    await expectLastQuery({ ...DEFAULT_QUERY, status: 'ALL' })
    expect(router.state.location.search).toEqual({ status: 'ALL' })
    await waitFor(() => expect(bodyRows()).toHaveLength(13))
    // 확인된 아리스(0.62)가 미확인 아리스Aris(0.52)보다 앞이다 — 거르기와 상관없이 점수 순이다.
    expect(rowNicknames().slice(0, 3)).toEqual([
      'Phantom',
      '아리스',
      '아리스Aris',
    ])
    expect(
      screen.getAllByRole('button', { name: / 문제없음 확인$/ }),
    ).toHaveLength(10)

    await user.click(filter('미확인'))
    await waitFor(() =>
      expect(router.state.location.href).toBe('/nickname-reviews'),
    )
    await waitFor(() => expect(rowNicknames()).toEqual(UNREVIEWED_ORDER))
  })

  it('케이스 27 — 주소로 바로 들어오면 그 거르기로 받고, 어휘 밖 값은 기본으로 접어 invalid-query가 나지 않는다', async () => {
    const first = await renderList('/nickname-reviews?status=REVIEWED')
    await findTable()
    await expectLastQuery({ ...DEFAULT_QUERY, status: 'REVIEWED' })
    expect(filter('확인됨')).toBeChecked()
    first.unmount()

    requests.length = 0
    await renderList('/nickname-reviews?status=bad&page=0')
    await findTable()
    await expectLastQuery(DEFAULT_QUERY)
    // 나간 조회는 모두 기본 질의다 — 서버가 invalid-query로 막을 값이 실리지 않았다.
    expect(listGets().map((request) => request.query)).toEqual(
      listGets().map(() => DEFAULT_QUERY),
    )
    expect(filter('미확인')).toBeChecked()
    expect(rowNicknames()).toEqual(UNREVIEWED_ORDER)
  })

  it('케이스 36·35 — 20줄씩이고, 쪽을 넘기면 주소에 page가 남으며, 거르기를 바꾸면 첫 쪽으로 돌아간다', async () => {
    const user = userEvent.setup()
    serveManyRows()
    const { router } = await renderList()
    await findTable()
    expect(screen.getByText('1–20 / 전체 120건')).toBeInTheDocument()
    expect(bodyRows()).toHaveLength(20)

    await user.click(screen.getByRole('button', { name: '2페이지' }))

    await expectLastQuery({ ...DEFAULT_QUERY, page: '2' })
    expect(router.state.location.search).toEqual({ page: 2 })
    await waitFor(() =>
      expect(screen.getByText('21–40 / 전체 120건')).toBeInTheDocument(),
    )
    expect(rowNicknames()[0]).toBe('회원21')

    await user.click(filter('전체'))
    await expectLastQuery({ ...DEFAULT_QUERY, status: 'ALL' })
    expect(router.state.location.search).toEqual({ status: 'ALL' })
  })

  it('케이스 37 — 120건에 ?page=9로 들어오면 6쪽으로 옮기고 히스토리를 늘리지 않는다', async () => {
    serveManyRows()
    const { router } = await renderList('/nickname-reviews?page=9')
    const before = router.history.length

    await waitFor(() =>
      expect(router.state.location.search).toEqual({ page: 6 }),
    )
    await waitFor(() =>
      expect(screen.getByText('101–120 / 전체 120건')).toBeInTheDocument(),
    )
    expect(listGets().map((request) => request.query.page)).toEqual(['9', '6'])
    expect(before).toBe(1)
    expect(router.history.length).toBe(before)
  })

  it('케이스 37 — 쪽이 하나뿐이면 주소에서 page를 지우며 되돌린다', async () => {
    const { router } = await renderList('/nickname-reviews?page=3')

    await waitFor(() => expect(listGets()).toHaveLength(2))
    expect(listGets().map((request) => request.query.page)).toEqual(['3', '1'])
    await waitFor(() => expect(bodyRows()).toHaveLength(10))
    expect(router.state.location.href).toBe('/nickname-reviews')
  })
})

describe('문제없음 확인', () => {
  it('케이스 38 — 누르면 판정 닉네임을 실어 확인하고, 목록을 다시 받아 그 행이 빠지며 성공 안내를 보인다', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()
    const before = listGets().length

    await user.click(confirmButton('Phantom #301956'))

    expect(
      await screen.findByText('문제없음으로 확인했어요'),
    ).toBeInTheDocument()
    expect(screen.getByText('Phantom #301956')).toBeInTheDocument()
    expect(confirmPosts()).toHaveLength(1)
    expect(confirmPosts()[0]).toMatchObject({
      path: `/v1/nickname-reviews/${MOCK_SHADOW_UID}/confirm`,
      body: { judgedNickname: 'Phantom' },
    })
    expect(listGets().length).toBeGreaterThan(before)
    // 안내가 선 때에는 그 행이 이미 빠져 있다.
    expect(rowNicknames()).toEqual(UNREVIEWED_ORDER.slice(1))
    expect(screen.getByText('9건')).toBeInTheDocument()

    await user.click(filter('확인됨'))
    await waitFor(() => expect(rowNicknames()).toContain('Phantom'))
    expect(
      within(cellsOf('Phantom')[6]).getByText(
        /^admin-example · \d{4}-\d{2}-\d{2} \d{2}:\d{2} · 확인$/,
      ),
    ).toBeInTheDocument()
    // 거르기를 바꾸면 지난 안내는 걷힌다.
    expect(
      screen.queryByText('문제없음으로 확인했어요'),
    ).not.toBeInTheDocument()
  })

  it('케이스 39 — 확인 요청이 도는 동안 그 행 버튼은 돌고 다른 행 버튼은 쉰다', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()

    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => {
      release = resolve
    })
    // 문을 지난 뒤 `undefined`를 돌려주면 다음 핸들러(목)가 답한다.
    server.use(
      http.post('*/v1/nickname-reviews/:uid/confirm', async () => {
        await gate
        return undefined
      }),
    )

    await user.click(confirmButton('Phantom #301956'))

    await waitFor(() =>
      expect(confirmButton('Phantom #301956')).toHaveAttribute(
        'aria-busy',
        'true',
      ),
    )
    expect(confirmButton('나쁜말닉네임 #048563')).toBeDisabled()

    release()
    await screen.findByText('문제없음으로 확인했어요')
    expect(confirmButton('나쁜말닉네임 #048563')).toBeEnabled()
  })

  it('케이스 40 — 409 nickname-review-stale이면 「그 사이 닉네임이 바뀌었어요. 목록을 새로 불러왔어요.」와 함께 새 판정을 보인다', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()
    // 화면을 연 뒤 회원이 닉네임을 바꿔 다시 판정됐다.
    rejudgeMockNickname(MOCK_SHADOW_UID, 'PhantomKing', [0.02, 0.01, 0.61])
    const before = listGets().length

    await user.click(confirmButton('Phantom #301956'))

    expect(
      await screen.findByText(
        '그 사이 닉네임이 바뀌었어요. 목록을 새로 불러왔어요.',
      ),
    ).toBeInTheDocument()
    expect(confirmPosts()[0].body).toEqual({ judgedNickname: 'Phantom' })
    expect(listGets().length).toBeGreaterThan(before)
    expect(rowNicknames()).not.toContain('Phantom')
    expect(rowNicknames()[0]).toBe('PhantomKing')
    expect(scoreOf(cellsOf('PhantomKing')[4])).toEqual({
      text: '0.61',
      tier: 'high',
    })
    expect(
      screen.queryByText('문제없음으로 확인했어요'),
    ).not.toBeInTheDocument()
  })

  it('케이스 41 — 404 nickname-review-not-found면 「이미 검토할 수 없는 항목이에요.」를 보이고 목록을 새로 받는다', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()
    // 화면을 연 뒤 회원이 탈퇴했다 — 그 판정은 더 검토할 수 없다.
    withdrawMockMember(MOCK_SHADOW_UID)
    const before = listGets().length

    await user.click(confirmButton('Phantom #301956'))

    expect(
      await screen.findByText('이미 검토할 수 없는 항목이에요.'),
    ).toBeInTheDocument()
    expect(listGets().length).toBeGreaterThan(before)
    expect(rowNicknames()).toEqual(UNREVIEWED_ORDER.slice(1))
  })

  it('케이스 42 — 일시 장애(503)면 다시 받지 않고 행이 남아 다시 누를 수 있다', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()
    server.use(
      http.post(
        '*/v1/nickname-reviews/:uid/confirm',
        () => problem(503, 'upstream-unavailable'),
        { once: true },
      ),
    )
    const before = listGets().length

    await user.click(confirmButton('Phantom #301956'))

    expect(
      await screen.findByText(
        '일시 장애로 확인하지 못했어요. 잠시 후 다시 시도하세요.',
      ),
    ).toBeInTheDocument()
    expect(listGets()).toHaveLength(before)
    expect(confirmButton('Phantom #301956')).toBeEnabled()

    // 다시 누르면 이번에는 목이 답한다.
    await user.click(confirmButton('Phantom #301956'))
    expect(
      await screen.findByText('문제없음으로 확인했어요'),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(
        '일시 장애로 확인하지 못했어요. 잠시 후 다시 시도하세요.',
      ),
    ).not.toBeInTheDocument()
  })

  it('케이스 43 — 결과를 모르는 실패(슬러그 없는 500)면 목록을 새로 받아 지금 상태를 보인다', async () => {
    const user = userEvent.setup()
    await renderList()
    await findTable()
    server.use(
      http.post(
        '*/v1/nickname-reviews/:uid/confirm',
        () =>
          HttpResponse.json(
            {
              timestamp: '2026-10-19T01:00:00.000+00:00',
              status: 500,
              error: 'Internal Server Error',
              path: '/v1/nickname-reviews/x/confirm',
            },
            { status: 500 },
          ),
        { once: true },
      ),
    )
    const before = listGets().length

    await user.click(confirmButton('Phantom #301956'))

    expect(
      await screen.findByText(
        '확인 결과를 받지 못했어요. 목록을 새로 불러왔어요.',
      ),
    ).toBeInTheDocument()
    expect(listGets().length).toBeGreaterThan(before)
    // 서버가 확인하지 않았다 — 행이 남아 다시 누를 수 있다.
    expect(confirmButton('Phantom #301956')).toBeEnabled()
  })
})

describe('회원 상세로', () => {
  it('케이스 44 — 닉네임을 누르면 그 회원 상세로 가고, 뒤로 가기는 같은 거르기로 돌아온다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList('/nickname-reviews?status=REVIEWED')
    await findTable()
    await waitFor(() => expect(rowNicknames()).toContain('아리스'))

    await user.click(
      within(table()).getByRole('link', { name: '아리스 #184233' }),
    )

    expect(
      await screen.findByRole('heading', { level: 1, name: '아리스 #184233' }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/members/${MOCK_ARIS_UID}`)

    router.history.back()
    await findTable()
    expect(router.state.location.search).toEqual({ status: 'REVIEWED' })
    expect(filter('확인됨')).toBeChecked()
  })

  it('케이스 44 — 판정 뒤 어드민이 닉네임을 바꾼 행은 지금 닉네임 아래에 「판정 당시: …」를 보인다', async () => {
    await renderList('/nickname-reviews?status=REVIEWED')
    await findTable()
    await waitFor(() => expect(rowNicknames()).toContain('아리스'))

    expect(cellsOf('아리스')[0]).toHaveTextContent(
      '아리스 #184233판정 당시: 아리스01098765432',
    )
    // 같으면 둘째 줄이 없다.
    expect(cellsOf('Lumi')[0]).toHaveTextContent(/^Lumi #318604$/)
  })

  it('케이스 44 — 회원 상세에서 닉네임을 바꾸고 돌아오면 그 행은 미확인에서 빠지고 확인됨에 「닉네임 변경」으로 보인다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    await findTable()

    await user.click(
      within(table()).getByRole('link', { name: '길동01012345678 #507311' }),
    )
    await screen.findByRole('heading', {
      level: 1,
      name: '길동01012345678 #507311',
    })
    expect(router.state.location.pathname).toBe(`/members/${MOCK_GILDONG_UID}`)

    const panel = screen.getByRole('region', { name: '닉네임 바꾸기' })
    await user.click(
      within(panel).getByRole('button', { name: '닉네임 바꾸기' }),
    )
    await user.type(
      screen.getByRole('textbox', { name: '새 닉네임' }),
      '홍길동',
    )
    await user.type(
      screen.getByRole('textbox', { name: '사유' }),
      '전화번호 포함',
    )
    await user.click(screen.getByRole('button', { name: '저장' }))
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', {
        name: '바꾸기',
      }),
    )
    await screen.findByRole('heading', { level: 1, name: '홍길동 #052781' })

    router.history.back()
    await findTable()
    // 들어올 때마다 다시 받는다 — 상세에 다녀온 사이의 변화가 보인다.
    await waitFor(() =>
      expect(rowNicknames()).toEqual(
        UNREVIEWED_ORDER.filter((name) => name !== '길동01012345678'),
      ),
    )

    await user.click(filter('확인됨'))
    await waitFor(() => expect(rowNicknames()).toContain('홍길동'))
    const [nicknameCell, , , , , , statusCell] = cellsOf('홍길동')
    expect(nicknameCell).toHaveTextContent(
      '홍길동 #052781판정 당시: 길동01012345678',
    )
    expect(
      within(statusCell).getByText(
        /^admin-example · \d{4}-\d{2}-\d{2} \d{2}:\d{2} · 닉네임 변경$/,
      ),
    ).toBeInTheDocument()
    expect(
      within(rowOf('홍길동')).queryByRole('button'),
    ).not.toBeInTheDocument()
  })
})

describe('빈 목록 · 오류', () => {
  it('케이스 45 — 미확인이 0건이면 「검토할 닉네임이 없어요.」만 보이고 범례가 없다', async () => {
    server.use(
      http.get('*/v1/nickname-reviews', () =>
        HttpResponse.json({ items: [], page: 1, size: 20, totalCount: 0 }),
      ),
    )
    await renderList()

    expect(
      await screen.findByText('검토할 닉네임이 없어요.'),
    ).toBeInTheDocument()
    expect(screen.getByText('0건')).toBeInTheDocument()
    expect(
      screen.queryByRole('table', { name: '닉네임 검토 목록' }),
    ).not.toBeInTheDocument()
    // 범례는 행이 있을 때만 선다.
    expect(
      screen.queryByText('색은 판정 당시 그 질문 기준값 대비예요'),
    ).not.toBeInTheDocument()
    expect(screen.queryByText('주의 50% 이상')).not.toBeInTheDocument()
  })

  it('케이스 45 — 확인됨이 0건이면 「확인한 닉네임이 없어요.」이고 범례가 없다', async () => {
    server.use(
      http.get('*/v1/nickname-reviews', () =>
        HttpResponse.json({ items: [], page: 1, size: 20, totalCount: 0 }),
      ),
    )
    await renderList('/nickname-reviews?status=REVIEWED')

    expect(
      await screen.findByText('확인한 닉네임이 없어요.'),
    ).toBeInTheDocument()
    expect(screen.queryByText('주의 50% 이상')).not.toBeInTheDocument()
  })

  it('케이스 46 — 목록 503은 일시 장애 문구 · 그 밖은 일반 실패 — 거르기는 남고 「다시 시도」로 다시 받는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.get(
        '*/v1/nickname-reviews',
        () => problem(503, 'upstream-unavailable'),
        { once: true },
      ),
    )
    await renderList()

    expect(
      await screen.findByText('일시 장애예요. 잠시 후 다시 시도하세요.'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('radiogroup', { name: '검토 상태' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('10건')).not.toBeInTheDocument()

    await user.click(
      screen.getByRole('button', { name: '닉네임 검토 목록 다시 시도' }),
    )
    await findTable()
    expect(rowNicknames()).toEqual(UNREVIEWED_ORDER)

    server.use(
      http.get(
        '*/v1/nickname-reviews',
        () => new HttpResponse(null, { status: 500 }),
        { once: true },
      ),
    )
    await user.click(filter('확인됨'))
    expect(
      await screen.findByText('닉네임 검토 목록을 불러오지 못했어요.'),
    ).toBeInTheDocument()
  })

  it('한 행에 모르는 키가 오면 영역 오류 — 다른 행도 보이지 않는다', async () => {
    server.use(
      http.get('*/v1/nickname-reviews', () =>
        HttpResponse.json({
          items: [
            { ...syntheticRow(1), email: 'leak@example.com' },
            syntheticRow(2),
          ],
          page: 1,
          size: 20,
          totalCount: 2,
        }),
      ),
    )
    await renderList()

    expect(
      await screen.findByText('닉네임 검토 목록을 불러오지 못했어요.'),
    ).toBeInTheDocument()
    expect(screen.queryByText('leak@example.com')).not.toBeInTheDocument()
    expect(screen.queryByText(/회원2/)).not.toBeInTheDocument()
    expect(
      screen.queryByRole('table', { name: '닉네임 검토 목록' }),
    ).not.toBeInTheDocument()
  })

  it.each([
    {
      label: '행에 옛 `threshold` 한 칸',
      broken: () => {
        const row: Record<string, unknown> = { ...syntheticRow(1) }
        delete row.thresholds
        return { ...row, threshold: 0.7 }
      },
    },
    {
      label: '`thresholds` 키 하나 빠짐',
      broken: () => ({
        ...syntheticRow(1),
        thresholds: { inappropriate: 0.7, political: 0.7 },
      }),
    },
  ])(
    '케이스 47 — $label이면 영역 오류이고 다른 행도 보이지 않는다',
    async ({ broken }) => {
      server.use(
        http.get('*/v1/nickname-reviews', () =>
          HttpResponse.json({
            items: [syntheticRow(2), broken()],
            page: 1,
            size: 20,
            totalCount: 2,
          }),
        ),
      )
      await renderList()

      expect(
        await screen.findByText('닉네임 검토 목록을 불러오지 못했어요.'),
      ).toBeInTheDocument()
      expect(screen.queryByText(/회원2/)).not.toBeInTheDocument()
      expect(
        screen.queryByRole('table', { name: '닉네임 검토 목록' }),
      ).not.toBeInTheDocument()
      expect(
        screen.getByRole('button', { name: '닉네임 검토 목록 다시 시도' }),
      ).toBeInTheDocument()
    },
  )
})
