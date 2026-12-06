import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient } from '@tanstack/react-query'
import { http } from 'msw'
import type { HttpHandler } from 'msw'
import { server } from '@/mocks/server'
import {
  MOCK_BOT_IDS,
  resetCowatchBotMocks,
} from '@/mocks/cowatch-bot-handlers'
import { resetCowatchTitleMocks } from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'
import { botRow, problem, recordBotRequests } from './test-support'

/**
 * 봇 시스템 계정 흐름 가로지르기 (SPEC-FDH-336-admin-fe §4 케이스 51·55·56).
 *
 * - 51: 계정·봇 명령 여섯이 성공·503 어느 쪽으로 끝나도 계정 목록 키를 무효로 한다.
 * - 55: §7 삭제·고침 표의 「기호」가 `src`·`e2e` 어디에도 없다. 이 파일도 검사 대상이라 기호를 조각으로
 *   나눠 적는다(그대로 적으면 이 파일이 걸린다).
 * - 56: 봇 추가·실행 어디에서도 옛 로그인 값 경로를 부르지 않고 본문에 `refreshToken` 키가 없다.
 */

const recorder = recordBotRequests()
const ACCOUNT_KEY = { queryKey: ['cowatch-bot-accounts'] }

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  resetCowatchBotMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

type User = ReturnType<typeof userEvent.setup>

async function render(path: string, heading: string) {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', { level: 1, name: heading })
  return { ...rendered, user: userEvent.setup() }
}

function dialog() {
  return within(screen.getByRole('dialog'))
}

/** 봇 추가 ① 귀멸봇 → ② 진격의 거인·제목 → 「실행」. */
async function addBot(user: User) {
  await user.click(
    await screen.findByText('귀멸봇 #221007', { selector: 'label' }),
  )
  await user.click(screen.getByRole('button', { name: '다음' }))
  const list = await screen.findByRole('list', { name: '공개 작품' })
  await user.click(
    await within(list).findByRole('button', { name: '진격의 거인 선택' }),
  )
  await waitFor(() =>
    expect(screen.getByLabelText('시작 회차')).not.toBeDisabled(),
  )
  await user.type(screen.getByLabelText('방 제목'), '진격의 거인 정주행')
  await user.click(screen.getByRole('button', { name: '실행' }))
}

const COMMANDS: Array<{
  name: string
  /** 503으로 끝내는 덮어쓰기 — 200은 목 그대로. */
  failure: () => HttpHandler
  /** 503 덮어쓰기가 실제로 응답됐을 때만 화면에 뜨는 실패 글 — 핸들러 경로가 어긋나면 케이스가 실패한다. */
  failureText: string
  run: () => Promise<void>
}> = [
  {
    name: '계정 만들기',
    failure: () =>
      http.post('*/v1/cowatch-bot-accounts', () =>
        problem(503, 'upstream-unavailable'),
      ),
    failureText: '지금 만들 수 없어요',
    run: async () => {
      const rendered = await render('/cowatch/bot-accounts', '봇 계정')
      await screen.findByRole('table', { name: '봇 계정 목록' })
      await rendered.user.click(
        screen.getByRole('button', { name: '계정 만들기' }),
      )
      await rendered.user.type(dialog().getByLabelText('닉네임'), '스파이봇')
      await rendered.user.click(
        dialog().getByRole('button', { name: '만들기' }),
      )
    },
  },
  {
    name: '계정 지우기',
    failure: () =>
      http.delete('*/v1/cowatch-bot-accounts/:uid', () =>
        problem(503, 'bot-server-unavailable'),
      ),
    failureText:
      '봇 서버에 연결할 수 없어 지우지 못했어요. 잠시 뒤 다시 시도해 주세요.',
    run: async () => {
      const rendered = await render('/cowatch/bot-accounts', '봇 계정')
      const table = await screen.findByRole('table', { name: '봇 계정 목록' })
      await rendered.user.click(
        within(
          within(table).getByRole('row', { name: '귀멸봇 #221007' }),
        ).getByRole('button', { name: '지우기' }),
      )
      await screen.findByRole('dialog')
      await rendered.user.click(
        dialog().getByRole('button', { name: '지우기' }),
      )
    },
  },
  {
    name: '봇 추가',
    failure: () =>
      http.post('*/v1/cowatch-bots', () =>
        problem(503, 'bot-server-unavailable'),
      ),
    failureText:
      '봇이 만들어졌는지 알 수 없어요. 목록에 이 봇이 생겼는지 먼저 확인하고, 없으면 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
    run: async () => {
      const rendered = await render('/cowatch/bots/new', '봇 추가')
      await addBot(rendered.user)
    },
  },
  {
    name: '실행',
    failure: () =>
      http.post('*/v1/cowatch-bots/:botId/run', () =>
        problem(503, 'upstream-unavailable'),
      ),
    failureText:
      '계정 정보나 토큰을 받지 못해 실행하지 않았어요. 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
    run: async () => {
      const rendered = await render('/cowatch/bots', '봇 방')
      await screen.findByRole('table', { name: '봇 목록' })
      await rendered.user.click(
        within(botRow('체인소봇')).getByRole('button', { name: '실행' }),
      )
      await screen.findByRole('dialog')
      await rendered.user.click(dialog().getByRole('button', { name: '실행' }))
    },
  },
  {
    name: '중지',
    failure: () =>
      http.post('*/v1/cowatch-bots/:botId/stop', () =>
        problem(503, 'bot-server-unavailable'),
      ),
    failureText:
      '봇 서버에 연결할 수 없어 중지하지 못했어요. 잠시 뒤 다시 시도해 주세요.',
    run: async () => {
      const rendered = await render('/cowatch/bots', '봇 방')
      await screen.findByRole('table', { name: '봇 목록' })
      await rendered.user.click(
        within(botRow('진격봇')).getByRole('button', { name: '중지' }),
      )
      await screen.findByRole('dialog')
      await rendered.user.click(dialog().getByRole('button', { name: '중지' }))
    },
  },
  {
    name: '봇 지우기',
    failure: () =>
      http.delete('*/v1/cowatch-bots/:botId', () =>
        problem(503, 'bot-server-unavailable'),
      ),
    failureText:
      '봇 서버에 연결할 수 없어 지우지 못했어요. 잠시 뒤 다시 시도해 주세요.',
    run: async () => {
      const rendered = await render(
        `/cowatch/bots/${MOCK_BOT_IDS.chainsaw}`,
        '체인소봇',
      )
      await rendered.user.click(
        screen.getByRole('button', { name: '봇 지우기' }),
      )
      await screen.findByRole('dialog')
      await rendered.user.click(
        dialog().getByRole('button', { name: '지우기' }),
      )
    },
  },
]

describe('케이스 51 — 명령 뒤 계정 목록 무효', () => {
  it.each(
    COMMANDS.flatMap((command) => [
      [command.name, '200', command] as const,
      [command.name, '503', command] as const,
    ]),
  )(
    "%s %s → `['cowatch-bot-accounts']` 무효",
    async (_name, result, command) => {
      if (result === '503') server.use(command.failure())
      const invalidate = vi.spyOn(QueryClient.prototype, 'invalidateQueries')
      await command.run()
      await waitFor(() => expect(invalidate).toHaveBeenCalledWith(ACCOUNT_KEY))
      if (result === '503') {
        expect(await screen.findByText(command.failureText)).toBeInTheDocument()
      } else {
        expect(screen.queryByText(command.failureText)).toBeNull()
      }
    },
  )
})

/**
 * §7 삭제·고침 표의 「기호」 열. 조각으로 나눠 적는다 — 이 파일 자신이 검사 대상이다.
 * (`display.ts`의 기록 `LOGIN_REJECTED` `loginState` 글은 봇 서버 기록이라 남는다 — 표의 기호가 아니다.)
 */
const REMOVED_SYMBOLS = [
  ['Login', 'ConnectPanel'],
  ['login', '-token'],
  ['normalize', 'LoginToken'],
  ['mask', 'LoginToken'],
  ['check', 'BotLogin'],
  ['cowatchBot', 'LoginSchema'],
  ['cowatch-bots/', 'logins'],
  ['refresh', 'TokenUsed'],
  ['ATTACK_', 'ACCOUNT_UID'],
  ['classify', 'CheckFailure'],
  ['is', 'TokenUsed'],
  ['LOGIN_', 'NOTICES'],
  ['yris', '_rt'],
  ['handle', 'Check'],
  ['goTo', 'EmptyLogin'],
].map((parts) => parts.join(''))

const SOURCES = import.meta.glob<string>(
  ['/src/**/*.{ts,tsx}', '/e2e/**/*.ts'],
  { query: '?raw', import: 'default', eager: true },
)

describe('케이스 55 — 삭제한 기호가 src·e2e에 없다', () => {
  it('검사 대상 파일이 비어 있지 않다', () => {
    const files = Object.keys(SOURCES)
    expect(files.some((file) => file.startsWith('/e2e/'))).toBe(true)
    expect(files).toContain('/src/routes/cowatch.bots.new.tsx')
  })

  it.each(REMOVED_SYMBOLS)('「%s」 0건', (symbol) => {
    const hits = Object.entries(SOURCES)
      .filter(([, text]) => text.includes(symbol))
      .map(([file]) => file)
    expect(hits).toEqual([])
  })
})

describe('케이스 56 — 옛 로그인 값 경로·본문 칸 없음', () => {
  const LOGINS_SUFFIX = ['/log', 'ins'].join('')

  function expectNoLoginValue() {
    expect(
      recorder.requests.filter((request) =>
        request.url.pathname.endsWith(LOGINS_SUFFIX),
      ),
    ).toHaveLength(0)
    for (const request of recorder.requests) {
      if (request.body !== undefined && request.body !== null) {
        expect(Object.keys(request.body as object)).not.toContain(
          'refreshToken',
        )
      }
    }
  }

  it('봇 추가 여정 전체(① 고름 → ② → 「실행」 → 상세)', async () => {
    const { user, router } = await render('/cowatch/bots/new', '봇 추가')
    await addBot(user)
    await waitFor(() =>
      expect(router.state.location.pathname).toMatch(/^\/cowatch\/bots\/e7/),
    )
    expect(recorder.to('/v1/cowatch-bots', 'POST')).toHaveLength(1)
    expectNoLoginValue()
  })

  it('실행 창 「실행」', async () => {
    const { user } = await render('/cowatch/bots', '봇 방')
    await screen.findByRole('table', { name: '봇 목록' })
    await user.click(
      within(botRow('체인소봇')).getByRole('button', { name: '실행' }),
    )
    await screen.findByRole('dialog')
    await user.click(dialog().getByRole('button', { name: '실행' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(recorder.to(`/${MOCK_BOT_IDS.chainsaw}/run`, 'POST')).toHaveLength(1)
    expectNoLoginValue()
  })
})
