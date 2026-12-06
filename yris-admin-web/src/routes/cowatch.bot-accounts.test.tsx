import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import { server } from '@/mocks/server'
import {
  cowatchBotAccountMockList,
  resetCowatchBotMocks,
  setMockBotServerReachable,
} from '@/mocks/cowatch-bot-handlers'
import { resetCowatchTitleMocks } from '@/mocks/cowatch-title-handlers'
import { renderApp, renderAppWithSession } from '@/test/test-utils'
import {
  bareFailure,
  botRow,
  problem,
  recordBotRequests,
} from './-cowatch-bots/test-support'

/**
 * 봇 계정 화면 (SPEC-FDH-336-admin-fe §4 케이스 1~5·7~30·57).
 *
 * 목 처음 상태(§3.8, 만든 시각 최신순): 하이큐봇·귀멸봇(쓰는 봇 없음) · 주술봇·체인소봇(꺼진 봇) ·
 * 프리렌봇(새 방 여는 중) · 진격봇(운영 중). 지우기는 늘 확인 창을 지난다.
 *
 * 만든 날은 브라우저 시간대로 그린다 — 목 시각을 `formatShortTimestamp`로 바꿔 비교한다(KST면 표의 글과 같다).
 */

const recorder = recordBotRequests()
const LIST = '/v1/cowatch-bot-accounts'
const ACCOUNT_PATH = (uid: string) => `/v1/cowatch-bot-accounts/${uid}`

const NAMES = ['하이큐봇', '귀멸봇', '주술봇', '체인소봇', '프리렌봇', '진격봇']

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  resetCowatchBotMocks()
})

afterEach(() => {
  vi.useRealTimers()
})

type User = ReturnType<typeof userEvent.setup>

async function renderPage() {
  const rendered = await renderAppWithSession({
    initialPath: '/cowatch/bot-accounts',
  })
  await screen.findByRole('heading', { level: 1, name: '봇 계정' })
  return { ...rendered, user: userEvent.setup() }
}

async function renderTable() {
  const rendered = await renderPage()
  await screen.findByRole('table', { name: '봇 계정 목록' })
  return rendered
}

function table() {
  return screen.getByRole('table', { name: '봇 계정 목록' })
}

/** 표 행 이름(머리 줄 제외) — 「닉네임 #코드」. */
function rowNames() {
  return within(table())
    .getAllByRole('row')
    .slice(1)
    .map((row) => row.getAttribute('aria-label'))
}

function row(nickname: string) {
  return within(table()).getByRole('row', {
    name: new RegExp(`^${nickname} #\\d{6}$`),
  })
}

function listGets() {
  return recorder.to(LIST).length
}

function menuLink(label: string) {
  const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
  return within(sidebar).getByRole('link', { name: new RegExp(`^${label}`) })
}

function nicknameField() {
  return within(screen.getByRole('dialog')).getByLabelText(
    '닉네임',
  ) as HTMLInputElement
}

async function openCreate(user: User) {
  await user.click(screen.getByRole('button', { name: '계정 만들기' }))
  return within(await screen.findByRole('dialog'))
}

function creates() {
  return recorder.to(LIST, 'POST')
}

function deletes() {
  return recorder.requests.filter((request) => request.method === 'DELETE')
}

async function clickDelete(user: User, nickname: string) {
  await user.click(
    within(row(nickname)).getByRole('button', { name: '지우기' }),
  )
  return within(await screen.findByRole('dialog'))
}

async function confirmDelete(user: User, nickname: string) {
  const dialog = await clickDelete(user, nickname)
  await user.click(dialog.getByRole('button', { name: '지우기' }))
}

describe('메뉴', () => {
  it('케이스 1 — 「같이보기」 묶음의 「봇 방」 다음 「봇 계정」, 누르면 h1 「봇 계정」', async () => {
    const { router } = await renderAppWithSession({ initialPath: '/anime' })
    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    const labels = within(sidebar)
      .getAllByRole('link')
      .map((link) => link.textContent)
    const botRoom = labels.indexOf('봇 방로비 공개방 상시 운영')
    expect(labels[botRoom + 1]).toBe('봇 계정시계 봇 시스템 계정')
    expect(menuLink('봇 계정')).toHaveAttribute('href', '/cowatch/bot-accounts')
    await userEvent.click(menuLink('봇 계정'))
    expect(router.state.location.pathname).toBe('/cowatch/bot-accounts')
    expect(
      await screen.findByRole('heading', { level: 1, name: '봇 계정' }),
    ).toBeInTheDocument()
  })

  it('케이스 2 — 봇 계정 주소는 「봇 계정」만, 봇 추가 주소는 「봇 방」만 활성', async () => {
    const first = await renderPage()
    expect(menuLink('봇 계정')).toHaveAttribute('aria-current', 'page')
    expect(menuLink('봇 방')).not.toHaveAttribute('aria-current')
    first.unmount()

    await renderAppWithSession({ initialPath: '/cowatch/bots/new' })
    await screen.findByRole('heading', { level: 1, name: '봇 추가' })
    expect(menuLink('봇 방')).toHaveAttribute('aria-current', 'page')
    expect(menuLink('봇 계정')).not.toHaveAttribute('aria-current')
  })
})

describe('계정 목록', () => {
  it('케이스 3 — 기본: GET 1회, 받은 순서, 칩·도구 카드·설명·안내 배너·표 아래 안내', async () => {
    await renderTable()
    expect(listGets()).toBe(1)
    expect(rowNames().map((name) => name?.split(' #')[0])).toEqual(NAMES)
    expect(screen.getByText('계정 6')).toBeInTheDocument()
    expect(screen.getByText('계정 6개 · 쓰는 봇 4')).toBeInTheDocument()
    expect(
      screen.getByText(
        '시계 봇이 쓰는 비회원 시스템 계정이에요. 닉네임만으로 만들고 식별 코드는 자동으로 붙어요. 회원 목록·재동의·Slack 알림에는 들어가지 않아요.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText('지우기는 돌고 있는 봇이 없을 때만'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '운영 중이거나 새 방을 여는 봇이 쓰는 계정은 지울 수 없어요. 봇을 먼저 중지하세요. 지운 계정은 목록과 계정 고르기에서 사라지고, 그 계정을 쓰던 꺼진 봇은 「실행」 때 「계정이 지워졌어요」로 거절돼요.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '「계정 만들기」는 닉네임 하나만 받아요. 1~50자이고 형식·금칙어 검사 없이 그대로 저장되며, 식별 코드는 회원과 같은 규칙으로 자동으로 붙어요. 같은 닉네임을 또 만들면 다른 코드로 둘 다 돼요. 봇이 쓰는 계정은 그 봇이 꺼져 있어도 봇 추가에서 고를 수 없고, 그 봇을 지우면 고를 수 있어요. 만들기·지우기는 운영팀 접속 기록에 남아요. 시스템 계정은 「운영 › 회원」 목록·검색·회원 수에 없어요.',
      ),
    ).toBeInTheDocument()
    // 받은 시각 줄·봇 서버 시작 시각은 없다.
    expect(screen.queryByText(/전 받음/)).toBeNull()
    expect(screen.queryByText(/^봇 서버 .* 시작$/)).toBeNull()
  })

  it('케이스 4 — 받은 순서 그대로, 다시 정렬하지 않는다', async () => {
    const base = cowatchBotAccountMockList()
    const byName = (name: string) =>
      base.items.find((item) => item.nickname === name)
    server.use(
      http.get('*/v1/cowatch-bot-accounts', () =>
        HttpResponse.json({
          botServer: base.botServer,
          items: [byName('진격봇'), byName('하이큐봇')],
        }),
      ),
    )
    await renderTable()
    expect(rowNames()).toEqual(['진격봇 #004213', '하이큐봇 #640118'])
  })

  it('케이스 5 — 진격봇 행: 닉네임·식별 코드·만든 날·쓰는 봇·「지우기」, 만든 어드민 없음', async () => {
    await renderTable()
    const cells = within(row('진격봇')).getAllByRole('cell')
    expect(cells.map((cell) => cell.textContent)).toEqual([
      '진격봇',
      '#004213',
      formatShortTimestamp('2026-10-15T01:00:00.000Z'),
      '운영 중 · 진격의 거인',
      '지우기',
    ])
    expect(within(table()).queryByText(/admin-example/)).toBeNull()
    expect(
      within(table())
        .getAllByRole('columnheader')
        .map((th) => th.textContent),
    ).toEqual(['닉네임', '식별 코드', '만든 날', '쓰는 봇', '지우기'])
  })

  it('케이스 7 — 빈 목록: 「계정 0」·도구 카드·빈 화면, 표·안내 배너 없음', async () => {
    server.use(
      http.get('*/v1/cowatch-bot-accounts', () =>
        HttpResponse.json({
          botServer: cowatchBotAccountMockList().botServer,
          items: [],
        }),
      ),
    )
    await renderPage()
    expect(await screen.findByText('아직 봇 계정이 없어요')).toBeInTheDocument()
    expect(
      screen.getByText(
        '「계정 만들기」에서 닉네임만 넣으면 돼요. 봇 하나에 계정 하나가 필요해요.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByText('계정 0')).toBeInTheDocument()
    expect(screen.getByText('계정 0개 · 쓰는 봇 0')).toBeInTheDocument()
    expect(screen.queryByRole('table')).toBeNull()
    expect(screen.queryByText('지우기는 돌고 있는 봇이 없을 때만')).toBeNull()
    expect(
      screen.getByRole('button', { name: '계정 만들기' }),
    ).toBeInTheDocument()
  })

  it('케이스 8 — 봇 서버 연결 실패: 행은 그대로, 쓰는 봇 「알 수 없음」, 연결 실패 줄, 「지우기」 켜짐', async () => {
    setMockBotServerReachable(false)
    await renderTable()
    expect(rowNames()).toHaveLength(6)
    for (const name of NAMES) {
      expect(within(row(name)).getAllByRole('cell')[3]).toHaveTextContent(
        '알 수 없음',
      )
      expect(
        within(row(name)).getByRole('button', { name: '지우기' }),
      ).toBeEnabled()
    }
    expect(
      screen.getByText(
        '봇 서버에 연결할 수 없어 쓰는 봇을 알 수 없어요. 지우기는 봇 서버에 연결된 뒤에 할 수 있어요.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText('계정 6개 · 쓰는 봇 알 수 없음'),
    ).toBeInTheDocument()
  })

  it.each([
    ['503 upstream-unavailable', () => problem(503, 'upstream-unavailable')],
    ['500 슬러그 없음', () => bareFailure(500)],
    ['네트워크 오류', () => HttpResponse.error()],
  ])(
    '케이스 9 — 첫 조회 실패(%s): 영역 오류·「다시 시도」, 머리 그대로, 누르면 GET 1회 더',
    async (_label, reply) => {
      server.use(http.get('*/v1/cowatch-bot-accounts', reply))
      const { user } = await renderPage()
      expect(
        await screen.findByText('봇 계정을 불러오지 못했어요'),
      ).toBeInTheDocument()
      expect(
        screen.getByText(/^시계 봇이 쓰는 비회원 시스템 계정이에요\./),
      ).toBeInTheDocument()
      expect(screen.queryByRole('table')).toBeNull()
      const before = listGets()
      await user.click(screen.getByRole('button', { name: /다시 시도/ }))
      await waitFor(() => expect(listGets()).toBe(before + 1))
    },
  )

  it.each([
    [
      '한 행에 `createdBy` 키가 더 옴',
      () => {
        const list = cowatchBotAccountMockList()
        return {
          ...list,
          items: list.items.map((item, index) =>
            index === 0 ? { ...item, createdBy: 'admin-example' } : item,
          ),
        }
      },
    ],
    [
      '`bot.status` 「PAUSED」',
      () => {
        const list = cowatchBotAccountMockList()
        return {
          ...list,
          items: list.items.map((item) =>
            item.bot === null
              ? item
              : { ...item, bot: { ...item.bot, status: 'PAUSED' } },
          ),
        }
      },
    ],
  ])(
    '케이스 10 — 검증 실패(%s): 영역 오류, 어느 행도 안 보인다',
    async (_label, body) => {
      server.use(
        http.get('*/v1/cowatch-bot-accounts', () => HttpResponse.json(body())),
      )
      await renderPage()
      expect(
        await screen.findByText('봇 계정을 불러오지 못했어요'),
      ).toBeInTheDocument()
      expect(screen.queryByRole('table')).toBeNull()
      expect(screen.queryByText('하이큐봇')).toBeNull()
    },
  )

  it('케이스 11 — 「새로고침」이면 GET 1회 더, 60초 동안 저절로 받지 않는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const { user } = await renderTable()
    expect(listGets()).toBe(1)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(60_000)
    })
    expect(listGets()).toBe(1)
    await user.click(screen.getByRole('button', { name: '새로고침' }))
    await waitFor(() => expect(listGets()).toBe(2))
  })

  it('케이스 12 — 다시 받기 실패면 마지막 값과 배너, 다음 성공 때 배너가 사라진다', async () => {
    const { user } = await renderTable()
    server.use(
      http.get(
        '*/v1/cowatch-bot-accounts',
        () => problem(503, 'upstream-unavailable'),
        { once: true },
      ),
    )
    await user.click(screen.getByRole('button', { name: '새로고침' }))
    expect(
      await screen.findByText(
        '최신 상태를 받지 못했어요. 마지막으로 받은 값이에요.',
      ),
    ).toBeInTheDocument()
    expect(rowNames()).toHaveLength(6)
    await user.click(screen.getByRole('button', { name: '새로고침' }))
    await waitFor(() =>
      expect(
        screen.queryByText(
          '최신 상태를 받지 못했어요. 마지막으로 받은 값이에요.',
        ),
      ).toBeNull(),
    )
    expect(rowNames()).toHaveLength(6)
  })

  it('케이스 13 — 「봇 방」에 갔다가 10초 안에 돌아와도 다시 받는다(GET 2회)', async () => {
    const { user } = await renderTable()
    await user.click(menuLink('봇 방'))
    await screen.findByRole('heading', { level: 1, name: '봇 방' })
    await user.click(menuLink('봇 계정'))
    await screen.findByRole('heading', { level: 1, name: '봇 계정' })
    await waitFor(() => expect(listGets()).toBe(2))
  })
})

describe('계정 만들기', () => {
  it('케이스 14 — 창: 제목·빈 「닉네임」·「0 / 50」·도움말, 「만들기」 꺼짐', async () => {
    const { user } = await renderTable()
    const dialog = await openCreate(user)
    expect(dialog.getByText('봇 계정 만들기')).toBeInTheDocument()
    expect(nicknameField()).toHaveValue('')
    expect(dialog.getByText('0 / 50')).toBeInTheDocument()
    expect(
      dialog.getByText(
        '1~50자예요. 형식·금칙어 검사 없이 그대로 저장되고 식별 코드는 자동으로 붙어요. 생년월일·이메일·사진은 없어요.',
      ),
    ).toBeInTheDocument()
    expect(dialog.getByRole('button', { name: '만들기' })).toBeDisabled()
    expect(dialog.getByRole('button', { name: '취소' })).toBeEnabled()
  })

  it('케이스 15 — 성공: POST 1회, 창 닫힘, GET 1회 더, 새 행이 맨 위·원래 진격봇 행도 그대로', async () => {
    const { user } = await renderTable()
    const dialog = await openCreate(user)
    await user.type(nicknameField(), '진격봇')
    await user.click(dialog.getByRole('button', { name: '만들기' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(creates()).toHaveLength(1)
    expect(creates()[0].body).toStrictEqual({ nickname: '진격봇' })
    await waitFor(() => expect(listGets()).toBe(2))
    await waitFor(() => expect(rowNames()).toHaveLength(7))
    const [first] = rowNames()
    expect(first).toMatch(/^진격봇 #\d{6}$/)
    expect(first).not.toBe('진격봇 #004213')
    const newRow = within(table()).getByRole('row', { name: first ?? '' })
    expect(within(newRow).getAllByRole('cell')[3]).toHaveTextContent(
      '쓰는 봇 없음',
    )
    expect(
      within(table()).getByRole('row', { name: '진격봇 #004213' }),
    ).toBeInTheDocument()
  })

  it.each([['진격봇 왕자'], ['  진격봇  '], [' ']])(
    '케이스 16 — %j도 「만들기」가 켜지고 본문 `nickname`은 입력값 그대로',
    async (value) => {
      const { user } = await renderTable()
      const dialog = await openCreate(user)
      await user.type(nicknameField(), value)
      expect(nicknameField()).toHaveValue(value)
      const submit = dialog.getByRole('button', { name: '만들기' })
      expect(submit).toBeEnabled()
      await user.click(submit)
      await waitFor(() => expect(creates()).toHaveLength(1))
      expect(creates()[0].body).toStrictEqual({ nickname: value })
    },
  )

  it.each([
    ['50자', '50 / 50', '가'.repeat(50), true],
    ['51자', '51 / 50', '가'.repeat(51), false],
    ['이모지 50개', '50 / 50', '😀'.repeat(50), true],
    ['빈칸', '0 / 50', '', false],
  ])(
    '케이스 17 — 글자 수 %s → 「%s」',
    async (label, counter, value, enabled) => {
      const { user } = await renderTable()
      const dialog = await openCreate(user)
      if (value !== '') {
        await user.click(nicknameField())
        await user.paste(value)
      }
      expect(dialog.getByText(counter)).toBeInTheDocument()
      const submit = dialog.getByRole('button', { name: '만들기' })
      if (enabled) expect(submit).toBeEnabled()
      else expect(submit).toBeDisabled()
      const error = dialog.queryByText('닉네임은 50자까지예요.')
      if (label === '51자') expect(error).toBeInTheDocument()
      else expect(error).toBeNull()
    },
  )

  it('케이스 18 — 400: 창 안 배너, 입력 그대로, 창 열림, GET 1회 더', async () => {
    server.use(
      http.post('*/v1/cowatch-bot-accounts', () =>
        problem(400, 'invalid-request'),
      ),
    )
    const { user } = await renderTable()
    const dialog = await openCreate(user)
    await user.type(nicknameField(), '진격봇')
    await user.click(dialog.getByRole('button', { name: '만들기' }))
    expect(
      await dialog.findByText('입력값을 확인해 주세요'),
    ).toBeInTheDocument()
    expect(dialog.getByText('닉네임은 1~50자예요.')).toBeInTheDocument()
    expect(nicknameField()).toHaveValue('진격봇')
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    await waitFor(() => expect(listGets()).toBe(2))
  })

  it('케이스 19 — 503: 「지금 만들 수 없어요」, 입력 그대로, GET 1회 더', async () => {
    server.use(
      http.post('*/v1/cowatch-bot-accounts', () =>
        problem(503, 'upstream-unavailable'),
      ),
    )
    const { user } = await renderTable()
    const dialog = await openCreate(user)
    await user.type(nicknameField(), '진격봇')
    await user.click(dialog.getByRole('button', { name: '만들기' }))
    expect(await dialog.findByText('지금 만들 수 없어요')).toBeInTheDocument()
    expect(dialog.getByText('잠시 뒤 다시 시도해 주세요.')).toBeInTheDocument()
    expect(nicknameField()).toHaveValue('진격봇')
    await waitFor(() => expect(listGets()).toBe(2))
  })

  it.each([
    ['네트워크 오류', () => HttpResponse.error()],
    ['500 슬러그 없음', () => bareFailure(500)],
    ['200인데 키 다름', () => HttpResponse.json({ ok: true })],
  ])(
    '케이스 20 — 결과 모름(%s): 목록 확인 안내, GET 1회 더',
    async (_label, reply) => {
      server.use(http.post('*/v1/cowatch-bot-accounts', reply))
      const { user } = await renderTable()
      const dialog = await openCreate(user)
      await user.type(nicknameField(), '진격봇')
      await user.click(dialog.getByRole('button', { name: '만들기' }))
      expect(
        await dialog.findByText('만들기 결과를 확인하지 못했어요'),
      ).toBeInTheDocument()
      expect(
        dialog.getByText('목록에 이 계정이 생겼는지 먼저 확인해 주세요.'),
      ).toBeInTheDocument()
      await waitFor(() => expect(listGets()).toBe(2))
    },
  )

  it('케이스 21 — 요청 중에는 칸·버튼이 잠기고 Esc로 닫히지 않으며 POST 1회', async () => {
    server.use(
      http.post('*/v1/cowatch-bot-accounts', async () => {
        await delay('infinite')
        return HttpResponse.json({})
      }),
    )
    const { user } = await renderTable()
    const dialog = await openCreate(user)
    await user.type(nicknameField(), '진격봇')
    await user.click(dialog.getByRole('button', { name: '만들기' }))
    await waitFor(() => expect(nicknameField()).toBeDisabled())
    expect(dialog.getByRole('button', { name: '만들기' })).toBeDisabled()
    expect(dialog.getByRole('button', { name: '취소' })).toBeDisabled()
    await user.keyboard('{Escape}')
    await user.click(dialog.getByRole('button', { name: '만들기' }))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    expect(creates()).toHaveLength(1)
  })

  it('케이스 22 — 값을 넣고 「취소」하면 요청 0, 다시 연 창은 빈칸', async () => {
    const { user } = await renderTable()
    const dialog = await openCreate(user)
    await user.type(nicknameField(), '진격봇')
    await user.click(dialog.getByRole('button', { name: '취소' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    await openCreate(user)
    expect(nicknameField()).toHaveValue('')
    expect(
      recorder.requests.filter((request) => request.method !== 'GET'),
    ).toHaveLength(0)
  })
})

describe('계정 지우기', () => {
  it('케이스 23 — 성공: 위험 확인 창 → DELETE 1회 → GET 1회 더 → 행 없음', async () => {
    const { user } = await renderTable()
    const dialog = await clickDelete(user, '귀멸봇')
    expect(dialog.getByText('귀멸봇을 지울까요?')).toBeInTheDocument()
    expect(
      dialog.getByText(
        '귀멸봇 #221007 계정이 목록과 계정 고르기에서 사라져요. 이 계정을 쓰던 꺼진 봇은 「실행」 때 「계정이 지워졌어요」로 거절돼요.',
      ),
    ).toBeInTheDocument()
    const confirmButton = dialog.getByRole('button', { name: '지우기' })
    expect(confirmButton).toHaveAttribute('data-variant', 'destructive')
    await user.click(confirmButton)
    await waitFor(() => expect(deletes()).toHaveLength(1))
    expect(deletes()[0].url.pathname).toBe(
      ACCOUNT_PATH('0199a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a25'),
    )
    await waitFor(() => expect(listGets()).toBe(2))
    await waitFor(() =>
      expect(rowNames().some((name) => name?.startsWith('귀멸봇'))).toBe(false),
    )
    // 성공 배너는 없다.
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('케이스 24 — 확인 창 「취소」면 요청 0, 행 그대로', async () => {
    const { user } = await renderTable()
    const dialog = await clickDelete(user, '귀멸봇')
    await user.click(dialog.getByRole('button', { name: '취소' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(deletes()).toHaveLength(0)
    expect(row('귀멸봇')).toBeInTheDocument()
  })

  it('케이스 25 — 꺼진 봇이 쓰는 계정: DELETE 200, 행 없음, 봇 목록의 그 봇은 「닉네임 없음」', async () => {
    const { user } = await renderTable()
    await confirmDelete(user, '체인소봇')
    await waitFor(() => expect(deletes()).toHaveLength(1))
    await waitFor(() =>
      expect(rowNames().some((name) => name?.startsWith('체인소봇'))).toBe(
        false,
      ),
    )
    await user.click(menuLink('봇 방'))
    await screen.findByRole('table', { name: '봇 목록' })
    expect(botRow('닉네임 없음')).toHaveTextContent('체인소 맨')
  })

  it.each([
    ['진격봇', '진격봇 #004213', '쓰는 봇: 운영 중 · 진격의 거인'],
    ['프리렌봇', '프리렌봇 #118207', '쓰는 봇: 새 방 여는 중 · 장송의 프리렌'],
  ])(
    '케이스 26 — 돌고 있는 봇의 계정(%s): 409 뒤 6C, GET 1회 더, 행 그대로',
    async (nickname, label, line) => {
      const { user } = await renderTable()
      await confirmDelete(user, nickname)
      const blocked = within(
        await screen.findByRole('dialog', { name: '계정을 지울 수 없어요' }),
      )
      expect(blocked.getByText(label)).toBeInTheDocument()
      expect(
        blocked.getByText(
          '돌고 있는 봇이 이 계정을 쓰고 있어요. 봇을 먼저 중지하세요. 중지한 뒤에는 지울 수 있고, 그 봇은 「실행」 때 「계정이 지워졌어요」로 거절돼요.',
        ),
      ).toBeInTheDocument()
      expect(blocked.getByText(line)).toBeInTheDocument()
      expect(blocked.getAllByRole('button')).toHaveLength(1)
      expect(blocked.getByRole('button', { name: '확인' })).toBeInTheDocument()
      await waitFor(() => expect(listGets()).toBe(2))
      await user.click(blocked.getByRole('button', { name: '확인' }))
      await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
      expect(row(nickname)).toBeInTheDocument()
    },
  )

  it('케이스 27 — 낡은 목록(쓰는 봇 없음)인데 409면 작은 줄 없는 6C', async () => {
    server.use(
      http.delete('*/v1/cowatch-bot-accounts/:uid', () =>
        problem(409, 'cowatch-bot-account-running'),
      ),
    )
    const { user } = await renderTable()
    await confirmDelete(user, '하이큐봇')
    const blocked = within(
      await screen.findByRole('dialog', { name: '계정을 지울 수 없어요' }),
    )
    expect(blocked.getByText('하이큐봇 #640118')).toBeInTheDocument()
    expect(blocked.queryByText(/^쓰는 봇:/)).toBeNull()
  })

  it('케이스 28 — 연결 실패 화면에서 지우기: 503 배너, 행 그대로, GET 1회 더', async () => {
    setMockBotServerReachable(false)
    const { user } = await renderTable()
    await confirmDelete(user, '귀멸봇')
    expect(
      await screen.findByText(
        '봇 서버에 연결할 수 없어 지우지 못했어요. 잠시 뒤 다시 시도해 주세요.',
      ),
    ).toBeInTheDocument()
    expect(row('귀멸봇')).toBeInTheDocument()
    await waitFor(() => expect(listGets()).toBe(2))
  })

  it.each([
    [
      '503 upstream-unavailable',
      () => problem(503, 'upstream-unavailable'),
      '지금 처리할 수 없어요. 잠시 뒤 다시 시도해 주세요.',
    ],
    [
      '404 cowatch-bot-account-not-found',
      () => problem(404, 'cowatch-bot-account-not-found'),
      '이미 지워졌거나 없는 계정이에요.',
    ],
    [
      '400 invalid-request',
      () => problem(400, 'invalid-request'),
      '입력값을 확인해 주세요.',
    ],
    [
      '네트워크 오류',
      () => HttpResponse.error(),
      '처리 결과를 확인하지 못했어요. 다시 받은 목록을 확인해 주세요.',
    ],
  ])(
    '케이스 29 — 그 밖 실패(%s): 화면 배너, GET 1회 더',
    async (_label, reply, text) => {
      server.use(http.delete('*/v1/cowatch-bot-accounts/:uid', reply))
      const { user } = await renderTable()
      await confirmDelete(user, '귀멸봇')
      expect(await screen.findByText(text)).toBeInTheDocument()
      await waitFor(() => expect(listGets()).toBe(2))
    },
  )

  it('케이스 30 — 요청 중에는 그 행 「지우기」만 잠기고 DELETE 1회', async () => {
    server.use(
      http.delete('*/v1/cowatch-bot-accounts/:uid', async () => {
        await delay('infinite')
        return HttpResponse.json({})
      }),
    )
    const { user } = await renderTable()
    await confirmDelete(user, '귀멸봇')
    await waitFor(() =>
      expect(
        within(row('귀멸봇')).getByRole('button', { name: '지우기' }),
      ).toBeDisabled(),
    )
    for (const name of NAMES.filter((name) => name !== '귀멸봇')) {
      expect(
        within(row(name)).getByRole('button', { name: '지우기' }),
      ).toBeEnabled()
    }
    await user.click(
      within(row('귀멸봇')).getByRole('button', { name: '지우기' }),
    )
    expect(deletes()).toHaveLength(1)
  })
})

describe('인증', () => {
  it('케이스 57 — 비로그인 /cowatch/bot-accounts는 /login으로, 계정 API 요청 0', async () => {
    const { router } = await renderApp({ initialPath: '/cowatch/bot-accounts' })
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
    expect(recorder.requests).toHaveLength(0)
  })

  it('케이스 57 — 지우기 401이면 세션 종료로 /login', async () => {
    server.use(
      http.delete('*/v1/cowatch-bot-accounts/:uid', () =>
        problem(401, 'unauthenticated'),
      ),
    )
    const { user, router } = await renderTable()
    await confirmDelete(user, '귀멸봇')
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'))
  })
})
