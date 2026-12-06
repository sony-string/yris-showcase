import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { policyMock, resetPolicyMocks } from '@/mocks/policy-handlers'
import { renderApp, renderAppWithSession } from '@/test/test-utils'

/**
 * 약관·처리방침 목록 (SPEC-FDH-289-admin-fe §4 케이스 3~11·42·43).
 *
 * 목은 admin-be 규칙대로 돈다(`mocks/policy-handlers.ts`) — 경쟁은 `policyMock`으로 «다른 어드민이
 * 한 일»을 목 상태에 넣어 두고, 화면이 받은 실제 오류 응답으로 본다.
 */

interface Recorded {
  method: string
  path: string
}

const requests: Recorded[] = []

server.events.on('request:start', ({ request }) => {
  const { pathname } = new URL(request.url)
  if (!pathname.startsWith('/v1/policies')) return
  requests.push({ method: request.method, path: pathname })
})

beforeEach(() => {
  requests.length = 0
  resetPolicyMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

function card(name: '개인정보처리방침' | '이용약관') {
  return screen.getByRole('region', { name })
}

/** 표의 몸통 행 — 머리 행을 뺀다. */
function bodyRows(region: HTMLElement) {
  return within(region).getAllByRole('row').slice(1)
}

function cellTexts(row: HTMLElement) {
  return within(row)
    .getAllByRole('cell')
    .map((cell) => cell.textContent)
}

async function renderList() {
  const rendered = await renderAppWithSession({ initialPath: '/policies' })
  await screen.findByRole('region', { name: '개인정보처리방침' })
  return rendered
}

describe('목록', () => {
  it('케이스 3 · 두 카드를 서버 순서대로, 작성 중이 있으면 이어서 쓰기·없으면 새 버전을 보인다', async () => {
    await renderList()

    expect(
      screen.getByRole('heading', { level: 1, name: '약관·처리방침' }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '시행된 버전은 고칠 수 없어요. 고치려면 새 버전을 만들어 시행하세요.',
      ),
    ).toBeInTheDocument()

    const regions = screen
      .getAllByRole('region')
      .map((region) => region.getAttribute('aria-label'))
    expect(regions).toEqual(['개인정보처리방침', '이용약관'])

    const privacy = within(card('개인정보처리방침'))
    expect(
      privacy.getByRole('link', { name: '작성 중 v2 이어서 쓰기' }),
    ).toBeInTheDocument()
    expect(privacy.getByText('시행 중 v1 · 2026. 9. 1.')).toBeInTheDocument()

    const terms = within(card('이용약관'))
    expect(terms.getByRole('button', { name: '새 버전' })).toBeInTheDocument()
    expect(terms.getByText('시행 중 v1 · 2026. 9. 1.')).toBeInTheDocument()
  })

  it('케이스 4 · 표 칸을 버전·상태·시행 시각·시행한 사람·마지막 저장·열기로 서버 순서대로 그린다', async () => {
    await renderList()

    const region = card('개인정보처리방침')
    expect(
      within(region)
        .getAllByRole('columnheader')
        .map((header) => header.textContent),
    ).toEqual([
      '버전',
      '상태',
      '시행 시각',
      '시행한 사람',
      '마지막 저장',
      '열기',
    ])

    const [draftRow, activeRow] = bodyRows(region)
    expect(cellTexts(draftRow)).toEqual([
      'v2',
      '작성 중',
      '—',
      '—',
      'admin-example · 10월 7일 22:40',
      '열기',
    ])
    expect(cellTexts(activeRow)).toEqual([
      'v1',
      '시행 중',
      '2026. 9. 1. 10:00',
      '—',
      '—',
      '열기',
    ])
    for (const row of [draftRow, activeRow]) {
      expect(
        within(row).getByRole('link', { name: '열기' }),
      ).toBeInTheDocument()
    }
  })

  it('케이스 5 · SQL로 넣은 버전은 시행한 사람·마지막 저장이 「—」이고 카드 꼬리에 그 뜻을 적는다', async () => {
    await renderList()

    const region = card('이용약관')
    const [sqlRow] = bodyRows(region)
    const cells = cellTexts(sqlRow)
    expect(cells[3]).toBe('—')
    expect(cells[4]).toBe('—')
    expect(
      within(region).getByText(
        '「—」 시행한 사람·마지막 저장이 비어 있는 버전은 SQL로 등록된 버전이에요 — 시행한 사람과 기록이 없어요.',
      ),
    ).toBeInTheDocument()
  })

  it('케이스 6 · 버전이 없는 정책은 시행 중 없음·버전 없음 문구와 새 버전 버튼이다', async () => {
    policyMock.clear('terms')
    await renderList()

    const terms = within(card('이용약관'))
    expect(terms.getByText('시행 중인 버전이 없어요')).toBeInTheDocument()
    expect(terms.getByText('아직 버전이 없어요')).toBeInTheDocument()
    expect(terms.getByRole('button', { name: '새 버전' })).toBeInTheDocument()
    expect(terms.queryByRole('table')).not.toBeInTheDocument()
  })

  it('케이스 7 · 같은 번호가 작성 중·시행 중 두 행으로 와도 둘 다 그리고 키 경고가 없다', async () => {
    const errors = vi.spyOn(console, 'error')
    const draft = policyMock.openDraftBodies('privacy-policy')
    if (draft === undefined) throw new Error('픽스처에 작성 중이 없다')
    // 시행 core 커밋 뒤 작성본 닫기가 실패한 잔해 — 같은 본문으로 v2가 core에 있다.
    policyMock.insertSqlVersion('privacy-policy', {
      version: 2,
      publishedAt: new Date(2026, 9, 7, 23, 0).toISOString(),
      bodyKo: draft.bodyKo ?? '',
      bodyEn: draft.bodyEn ?? '',
    })
    await renderList()

    const region = card('개인정보처리방침')
    expect(
      bodyRows(region).map((row) => cellTexts(row).slice(0, 2).join(' ')),
    ).toEqual(['v2 작성 중', 'v2 시행 중', 'v1 지난 버전'])
    expect(
      within(region).getByRole('link', { name: '작성 중 v2 이어서 쓰기' }),
    ).toBeInTheDocument()
    expect(
      errors.mock.calls.some((call) => String(call[0]).includes('key')),
    ).toBe(false)
  })

  it('케이스 8 · 목록 조회가 실패하면 화면 안에 일시 장애와 다시 시도를 보인다', async () => {
    server.use(
      http.get('*/v1/policies', () =>
        HttpResponse.json(
          { type: 'internal-error', title: 'x', status: 500 },
          { status: 500 },
        ),
      ),
    )
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/policies' })

    expect(
      await screen.findByText('일시 장애예요. 잠시 후 다시 시도하세요.'),
    ).toBeInTheDocument()
    // 머리는 그대로 서 있다 — 영역 실패가 화면 전체를 덮지 않는다.
    expect(
      screen.getByRole('heading', { level: 1, name: '약관·처리방침' }),
    ).toBeInTheDocument()

    server.resetHandlers()
    await user.click(
      screen.getByRole('button', { name: '약관·처리방침 목록 다시 시도' }),
    )
    expect(
      await screen.findByRole('region', { name: '개인정보처리방침' }),
    ).toBeInTheDocument()
  })
})

describe('새 버전·이동', () => {
  it('케이스 9 · 새 버전을 누르면 POST 한 번 뒤 응답 번호의 버전 화면으로 간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()

    await user.click(
      within(card('이용약관')).getByRole('button', { name: '새 버전' }),
    )

    expect(
      await screen.findByRole('heading', { level: 1, name: '이용약관 v2' }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/policies/terms/2')
    expect(
      requests.filter(
        (request) =>
          request.method === 'POST' &&
          request.path === '/v1/policies/terms/versions',
      ),
    ).toHaveLength(1)
    // 응답을 캐시에 앉혀 두었으니 버전을 다시 받지 않는다.
    expect(
      requests.filter(
        (request) =>
          request.method === 'GET' &&
          request.path === '/v1/policies/terms/versions/2',
      ),
    ).toHaveLength(0)
  })

  it('케이스 10 · 다른 어드민이 먼저 만들었으면 목록을 다시 받고 배너와 함께 이어서 쓰기로 바꾼다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    // 화면은 모른 채로 있다가 409를 받는다.
    policyMock.createDraft('terms')
    const listCallsBefore = requests.filter(
      (request) => request.path === '/v1/policies',
    ).length

    await user.click(
      within(card('이용약관')).getByRole('button', { name: '새 버전' }),
    )

    expect(
      await screen.findByText(
        '다른 어드민이 먼저 새 버전을 만들었어요. 이어서 쓰기로 바꿨어요.',
      ),
    ).toBeInTheDocument()
    expect(
      await within(card('이용약관')).findByRole('link', {
        name: '작성 중 v2 이어서 쓰기',
      }),
    ).toBeInTheDocument()
    expect(
      requests.filter((request) => request.path === '/v1/policies').length,
    ).toBeGreaterThan(listCallsBefore)
    expect(router.state.location.pathname).toBe('/policies')
  })

  it('케이스 11 · 행의 열기는 그 번호의 버전 화면으로 간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()

    const [, activeRow] = bodyRows(card('개인정보처리방침'))
    await user.click(within(activeRow).getByRole('link', { name: '열기' }))

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: '개인정보처리방침 v1',
      }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/policies/privacy-policy/1')
  })

  it('케이스 11 · 이어서 쓰기는 작성 중 번호의 버전 화면으로 간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()

    await user.click(
      within(card('개인정보처리방침')).getByRole('link', {
        name: '작성 중 v2 이어서 쓰기',
      }),
    )

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: '개인정보처리방침 v2',
      }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/policies/privacy-policy/2')
  })
})

describe('주소·인증', () => {
  it('케이스 42 · 서버가 404면 목록으로 교체 이동하고 「버전을 찾을 수 없어요.」를 한 번 보인다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: '/policies/privacy-policy/99',
    })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/policies'),
    )
    expect(
      await screen.findByText('버전을 찾을 수 없어요.'),
    ).toBeInTheDocument()
    // 교체 이동이라 없는 버전이 이력에 남지 않는다 — 뒤로 가기가 같은 404를 되풀이하지 않는다.
    expect(router.history.canGoBack()).toBe(false)
  })

  it('케이스 42 · 목록에서 연 버전이 그사이 지워졌어도 목록으로 돌아와 배너를 보인다', async () => {
    const user = userEvent.setup()
    const { router } = await renderList()
    // 목록을 받은 뒤 다른 어드민이 v2를 지웠다 — 화면의 행은 낡았다.
    policyMock.deleteDraft('privacy-policy')

    const [draftRow] = bodyRows(card('개인정보처리방침'))
    await user.click(within(draftRow).getByRole('link', { name: '열기' }))

    expect(
      await screen.findByText('버전을 찾을 수 없어요.'),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/policies')
  })

  it('케이스 42 · 배너를 보인 뒤 표식을 지워 새로고침에는 배너가 남지 않는다', async () => {
    const { router, unmount } = await renderAppWithSession({
      initialPath: '/policies/privacy-policy/99',
    })
    expect(
      await screen.findByText('버전을 찾을 수 없어요.'),
    ).toBeInTheDocument()

    // 새로고침이 되살리는 것은 지금 항목의 history state 다 — 거기서 표식이 빠졌다. 보고 있는 배너는 그대로다.
    await waitFor(() =>
      expect(
        router.history.location.state.policyVersionNotFound,
      ).toBeUndefined(),
    )
    expect(screen.getByText('버전을 찾을 수 없어요.')).toBeInTheDocument()

    // 새로고침 = 그 주소·그 state 로 라우터를 새로 세움(test-utils 규약).
    unmount()
    await renderList()
    expect(screen.queryByText('버전을 찾을 수 없어요.')).not.toBeInTheDocument()
  })

  it('케이스 43 · 세션이 없으면 루트 가드가 /login 으로 보낸다', async () => {
    const { router } = await renderApp({ initialPath: '/policies' })

    expect(router.state.location.pathname).toBe('/login')
    expect(
      requests.filter((request) => request.path === '/v1/policies'),
    ).toHaveLength(0)
  })
})
